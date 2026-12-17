create or replace function public.axion_restore_entitlement_by_email(
  p_email text,
  p_token_hash text
)
returns table(success boolean, plan text, expires_at timestamptz)
language plpgsql
security definer
set search_path = pg_catalog, axion_private
as $function$
declare
  v_token axion_private.email_verification_tokens%rowtype;
begin
  if p_email is null
     or length(trim(p_email)) > 254
     or p_token_hash is null
     or p_token_hash !~ '^[0-9a-f]{64}$' then
    return query select false, null::text, null::timestamptz;
    return;
  end if;

  select t.*
    into v_token
    from axion_private.email_verification_tokens as t
   where t.token_hash = p_token_hash
     and t.email = lower(trim(p_email))
     and t.consumed_at is null
     and t.expires_at > now()
   for update;

  if not found then
    return query select false, null::text, null::timestamptz;
    return;
  end if;

  update axion_private.email_verification_tokens as t
     set consumed_at = now()
   where t.token_hash = p_token_hash;

  return query
  select true, e.plan, e.expires_at
    from axion_private.entitlements as e
    join axion_private.purchases as p
      on p.id = e.purchase_id
   where lower(p.customer_email) = lower(trim(p_email))
     and p.status = 'paid'
     and p.refunded_at is null
     and e.revoked_at is null
     and (e.expires_at is null or e.expires_at > now())
   order by e.created_at desc
   limit 1;

  if not found then
    return query select false, null::text, null::timestamptz;
  end if;
end;
$function$;

revoke all on function public.axion_restore_entitlement_by_email(text, text)
  from public, anon, authenticated;
grant execute on function public.axion_restore_entitlement_by_email(text, text)
  to service_role;
