alter table axion_private.purchases
  add column if not exists customer_email text,
  add column if not exists paystack_subscription_code text,
  add column if not exists paystack_customer_code text,
  add column if not exists subscription_status text,
  add column if not exists current_period_end timestamptz,
  add column if not exists cancelled_at timestamptz;

alter table axion_private.purchases
  drop constraint if exists purchases_plan_check;
alter table axion_private.purchases
  add constraint purchases_plan_check
  check (plan = any (array['monthly'::text, 'yearly'::text, 'lifetime'::text]));

alter table axion_private.entitlements
  drop constraint if exists entitlements_plan_check;
alter table axion_private.entitlements
  add constraint entitlements_plan_check
  check (plan = any (array['monthly'::text, 'yearly'::text, 'lifetime'::text]));

alter table axion_private.entitlements
  drop constraint if exists entitlement_expiry_matches_plan;
alter table axion_private.entitlements
  add constraint entitlement_expiry_matches_plan
  check (
    ((plan = 'lifetime') and expires_at is null)
    or ((plan in ('monthly','yearly')) and expires_at is not null)
  );

create table if not exists axion_private.refund_requests (
  id uuid primary key default gen_random_uuid(),
  email text not null check (length(email) between 3 and 254),
  paystack_reference text,
  reason text not null check (length(reason) between 10 and 2000),
  status text not null default 'pending'
    check (status in ('pending','approved','rejected','processed')),
  admin_notes text,
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  processed_at timestamptz
);

create index if not exists refund_requests_created_at_idx
  on axion_private.refund_requests (created_at desc);
create index if not exists refund_requests_email_idx
  on axion_private.refund_requests (lower(email));
create index if not exists refund_requests_reference_idx
  on axion_private.refund_requests (paystack_reference)
  where paystack_reference is not null;

alter table axion_private.refund_requests enable row level security;

create or replace function public.axion_create_pending_purchase(
  p_reference text,
  p_plan text,
  p_amount_kobo integer,
  p_recovery_hash text
) returns void
language plpgsql
security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
begin
  if p_plan not in ('monthly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='monthly' and p_amount_kobo<>71000)
     or (p_plan='lifetime' and p_amount_kobo<>305000) then
    raise exception 'Invalid amount';
  end if;
  insert into axion_private.purchases(
    paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash
  ) values (
    p_reference,p_plan,p_amount_kobo,'NGN','pending',p_recovery_hash
  );
end;
$function$;

create or replace function public.axion_create_pending_purchase(
  p_reference text,
  p_plan text,
  p_amount_kobo integer,
  p_recovery_hash text,
  p_axion_id text
) returns void
language plpgsql
security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
begin
  if p_plan not in ('monthly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='monthly' and p_amount_kobo<>71000)
     or (p_plan='lifetime' and p_amount_kobo<>305000) then
    raise exception 'Invalid amount';
  end if;
  if p_axion_id !~ '^AXN-[A-F0-9]{4}-[A-F0-9]{4}-[A-F0-9]{4}$' then
    raise exception 'Invalid AXION ID';
  end if;
  insert into axion_private.purchases(
    paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash,axion_id
  ) values (
    p_reference,p_plan,p_amount_kobo,'NGN','pending',p_recovery_hash,p_axion_id
  );
end;
$function$;

create or replace function public.axion_create_entitlement(p_reference text)
returns boolean
language plpgsql
security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare p axion_private.purchases%rowtype;
begin
  select * into p from axion_private.purchases
   where paystack_reference=p_reference and status='paid' for update;
  if not found or p.recovery_code_hash is null then return false; end if;
  insert into axion_private.entitlements(
    purchase_id,recovery_code_hash,plan,starts_at,expires_at
  ) values (
    p.id,p.recovery_code_hash,p.plan,now(),
    case
      when p.plan='monthly' then now() + interval '1 month'
      when p.plan='yearly' then now() + interval '12 months'
      else null
    end
  )
  on conflict (purchase_id) do update
    set expires_at = case
      when axion_private.entitlements.plan='monthly'
        then greatest(coalesce(axion_private.entitlements.expires_at, now()), now()) + interval '1 month'
      when axion_private.entitlements.plan='yearly'
        then greatest(coalesce(axion_private.entitlements.expires_at, now()), now()) + interval '12 months'
      else null
    end;
  return true;
end;
$function$;

create or replace function public.axion_submit_refund_request(
  p_email text,
  p_reference text,
  p_reason text
) returns uuid
language plpgsql
security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare request_id uuid;
begin
  if p_email is null or length(trim(p_email)) < 3 or length(trim(p_email)) > 254
     or trim(p_email) !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$' then
    raise exception 'Invalid email';
  end if;
  if p_reason is null or length(trim(p_reason)) < 10 or length(trim(p_reason)) > 2000 then
    raise exception 'Please provide a reason between 10 and 2000 characters';
  end if;
  insert into axion_private.refund_requests(email,paystack_reference,reason)
  values (lower(trim(p_email)),nullif(trim(p_reference),''),trim(p_reason))
  returning id into request_id;
  return request_id;
end;
$function$;

revoke all on function public.axion_submit_refund_request(text,text,text) from public, anon, authenticated;
grant execute on function public.axion_submit_refund_request(text,text,text) to service_role;
