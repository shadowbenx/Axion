drop function if exists public.axion_check_entitlement_access_token(text);

create function public.axion_check_entitlement_access_token(p_token_hash text)
returns table(active boolean, plan text, expires_at timestamptz)
language sql
security definer
set search_path = pg_catalog, axion_private
as $function$
  select true, e.plan, e.expires_at
  from axion_private.entitlement_access_tokens t
  join axion_private.purchases p
    on lower(p.customer_email) = lower(t.email)
  join axion_private.entitlements e
    on e.purchase_id = p.id
  where t.token_hash = p_token_hash
    and t.revoked_at is null
    and e.revoked_at is null
    and p.status = 'paid'
    and p.refunded_at is null
    and (e.expires_at is null or e.expires_at > now())
  order by e.created_at desc
  limit 1;
$function$;

revoke all on function public.axion_check_entitlement_access_token(text) from public, anon, authenticated;
grant execute on function public.axion_check_entitlement_access_token(text) to service_role;
