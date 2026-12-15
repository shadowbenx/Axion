alter table axion_private.purchases
  drop constraint if exists purchases_plan_check;
alter table axion_private.purchases
  add constraint purchases_plan_check
  check (plan = any (array['yearly'::text, 'lifetime'::text]));

alter table axion_private.entitlements
  drop constraint if exists entitlements_plan_check;
alter table axion_private.entitlements
  add constraint entitlements_plan_check
  check (plan = any (array['yearly'::text, 'lifetime'::text]));

alter table axion_private.entitlements
  drop constraint if exists entitlement_expiry_matches_plan;
alter table axion_private.entitlements
  add constraint entitlement_expiry_matches_plan
  check (
    (plan = 'lifetime' and expires_at is null)
    or (plan = 'yearly' and expires_at is not null)
  );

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
  if p_plan not in ('yearly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='yearly' and p_amount_kobo<>72705)
     or (p_plan='lifetime' and p_amount_kobo<>1704501) then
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
  if p_plan not in ('yearly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='yearly' and p_amount_kobo<>72705)
     or (p_plan='lifetime' and p_amount_kobo<>1704501) then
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
