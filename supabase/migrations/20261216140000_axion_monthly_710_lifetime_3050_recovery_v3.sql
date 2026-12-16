-- AXION payment contract v3
-- Monthly is manually renewed at NGN 710; lifetime is NGN 3,050.
-- Recovery codes are generated server-side and stored only as peppered hashes.

create or replace function public.axion_create_pending_purchase_v3(
  p_reference text, p_plan text, p_amount_kobo integer, p_email text,
  p_price_region text, p_token_hash text, p_recovery_hash text
) returns boolean
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare v_token axion_private.email_verification_tokens%rowtype;
begin
  if p_reference !~ '^axion_[a-f0-9]{32}$'
     or p_plan not in ('monthly','lifetime')
     or p_email is null or length(trim(p_email)) > 254
     or trim(p_email) !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$'
     or p_price_region <> 'ng'
     or p_token_hash !~ '^[0-9a-f]{64}$'
     or p_recovery_hash !~ '^[0-9a-f]{64}$' then
    raise exception 'Invalid purchase data';
  end if;
  if (p_plan='monthly' and p_amount_kobo<>71000)
     or (p_plan='lifetime' and p_amount_kobo<>305000) then
    raise exception 'Invalid amount';
  end if;
  select * into v_token from axion_private.email_verification_tokens
  where token_hash=p_token_hash and email=lower(trim(p_email))
    and consumed_at is null and expires_at>now()
  for update;
  if not found then raise exception 'Email verification expired. Verify your email again.'; end if;
  if exists (
    select 1 from axion_private.purchases
    where lower(customer_email)=lower(trim(p_email))
      and plan='lifetime' and status='paid' and refunded_at is null
  ) then raise exception 'This email already has an active lifetime purchase'; end if;
  update axion_private.email_verification_tokens set consumed_at=now()
  where token_hash=p_token_hash;
  insert into axion_private.purchases(
    paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash,
    customer_email,price_region
  ) values (
    p_reference,p_plan,p_amount_kobo,'NGN','pending',p_recovery_hash,
    lower(trim(p_email)),'ng'
  );
  return true;
end;
$function$;

create or replace function public.axion_get_purchase_v3(p_reference text)
returns table(plan text,amount_kobo integer,currency text,status text,customer_email text,price_region text)
language sql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
  select p.plan,p.amount_kobo,p.currency,p.status,p.customer_email,p.price_region
  from axion_private.purchases p where p.paystack_reference=p_reference limit 1;
$function$;

create or replace function public.axion_mark_purchase_paid_v3(p_reference text)
returns boolean
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare v_email text; v_changed integer;
begin
  select customer_email into v_email from axion_private.purchases
  where paystack_reference=p_reference and refunded_at is null for update;
  if not found or v_email is null then return false; end if;
  if exists (
    select 1 from axion_private.purchases
    where lower(customer_email)=lower(v_email) and plan='lifetime'
      and status='paid' and refunded_at is null and paystack_reference<>p_reference
  ) then return false; end if;
  update axion_private.purchases
  set status='paid',verified_at=coalesce(verified_at,now())
  where paystack_reference=p_reference and status in ('pending','paid')
    and refunded_at is null;
  get diagnostics v_changed = row_count;
  return v_changed > 0;
end;
$function$;

create or replace function public.axion_create_entitlement_v3(p_reference text)
returns boolean
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare p axion_private.purchases%rowtype;
begin
  select * into p from axion_private.purchases
  where paystack_reference=p_reference and status='paid' and refunded_at is null
  for update;
  if not found or p.recovery_code_hash is null or p.customer_email is null
     or p.plan not in ('monthly','lifetime') then return false; end if;
  insert into axion_private.entitlements(
    purchase_id,recovery_code_hash,plan,starts_at,expires_at,customer_email
  ) values (
    p.id,p.recovery_code_hash,p.plan,coalesce(p.verified_at,now()),
    case when p.plan='monthly' then coalesce(p.verified_at,now()) + interval '1 month' else null end,
    lower(p.customer_email)
  ) on conflict (purchase_id) do nothing;
  return true;
end;
$function$;

create or replace function public.axion_verify_purchase_recovery(p_reference text,p_recovery_hash text)
returns boolean
language sql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
  select exists (
    select 1 from axion_private.purchases p
    where p.paystack_reference=p_reference and p.recovery_code_hash=p_recovery_hash
      and p.status in ('pending','paid') and p.refunded_at is null
  );
$function$;

create or replace function public.axion_restore_entitlement_by_recovery_code(p_recovery_hash text)
returns table(success boolean,plan text,expires_at timestamptz,customer_email text)
language sql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
  select true,e.plan,e.expires_at,lower(p.customer_email)
  from axion_private.entitlements e
  join axion_private.purchases p on p.id=e.purchase_id
  where e.recovery_code_hash=p_recovery_hash and e.revoked_at is null
    and (e.expires_at is null or e.expires_at>now())
    and p.status='paid' and p.refunded_at is null
  order by e.created_at desc limit 1;
$function$;

revoke all on function public.axion_create_pending_purchase_v3(text,text,integer,text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_get_purchase_v3(text) from public,anon,authenticated;
revoke all on function public.axion_mark_purchase_paid_v3(text) from public,anon,authenticated;
revoke all on function public.axion_create_entitlement_v3(text) from public,anon,authenticated;
revoke all on function public.axion_verify_purchase_recovery(text,text) from public,anon,authenticated;
revoke all on function public.axion_restore_entitlement_by_recovery_code(text) from public,anon,authenticated;

grant execute on function public.axion_create_pending_purchase_v3(text,text,integer,text,text,text,text) to service_role;
grant execute on function public.axion_get_purchase_v3(text) to service_role;
grant execute on function public.axion_mark_purchase_paid_v3(text) to service_role;
grant execute on function public.axion_create_entitlement_v3(text) to service_role;
grant execute on function public.axion_verify_purchase_recovery(text,text) to service_role;
grant execute on function public.axion_restore_entitlement_by_recovery_code(text) to service_role;
