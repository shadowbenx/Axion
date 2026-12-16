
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
    (plan = 'lifetime' and expires_at is null)
    or (plan in ('monthly','yearly') and expires_at is not null)
  );

create or replace function public.axion_create_pending_purchase(
  p_reference text, p_plan text, p_amount_kobo integer, p_recovery_hash text
) returns void
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
begin
  if p_plan not in ('monthly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='monthly' and p_amount_kobo<>10000)
     or (p_plan='lifetime' and p_amount_kobo<>305000) then
    raise exception 'Invalid amount';
  end if;
  if p_reference !~ '^axion_[a-f0-9]{32}$'
     or p_recovery_hash !~ '^[0-9a-f]{64}$' then
    raise exception 'Invalid purchase data';
  end if;
  insert into axion_private.purchases(
    paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash
  ) values (p_reference,p_plan,p_amount_kobo,'NGN','pending',p_recovery_hash);
end;
$function$;

create or replace function public.axion_create_pending_purchase(
  p_reference text, p_plan text, p_amount_kobo integer, p_recovery_hash text, p_axion_id text
) returns void
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
begin
  if p_plan not in ('monthly','lifetime') then
    raise exception 'Invalid plan';
  end if;
  if (p_plan='monthly' and p_amount_kobo<>10000)
     or (p_plan='lifetime' and p_amount_kobo<>305000) then
    raise exception 'Invalid amount';
  end if;
  if p_reference !~ '^axion_[a-f0-9]{32}$'
     or p_recovery_hash !~ '^[0-9a-f]{64}$'
     or p_axion_id !~ '^AXN-[A-F0-9]{4}-[A-F0-9]{4}-[A-F0-9]{4}$' then
    raise exception 'Invalid purchase data';
  end if;
  insert into axion_private.purchases(
    paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash,axion_id
  ) values (p_reference,p_plan,p_amount_kobo,'NGN','pending',p_recovery_hash,p_axion_id);
end;
$function$;

create or replace function public.axion_create_entitlement(p_reference text)
returns boolean
language plpgsql security definer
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
  on conflict (purchase_id) do nothing;
  return true;
end;
$function$;

create or replace function public.axion_record_payment_event(
  p_provider_event_id text, p_reference text, p_event_type text
) returns void
language plpgsql security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
begin
  if p_provider_event_id is null or length(p_provider_event_id) > 200
     or p_reference is null or length(p_reference) > 100
     or p_event_type is null or length(p_event_type) > 100 then
    raise exception 'Invalid payment event';
  end if;
  insert into axion_private.payment_events(provider_event_id,paystack_reference,event_type)
  values (p_provider_event_id,p_reference,p_event_type)
  on conflict (provider_event_id) do nothing;
end;
$function$;

revoke all on function public.axion_record_payment_event(text,text,text) from public, anon, authenticated;
grant execute on function public.axion_record_payment_event(text,text,text) to service_role;
