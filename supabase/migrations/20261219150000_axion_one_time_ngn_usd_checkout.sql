-- Align the in-app one-time checkout with its displayed NGN/USD prices.
-- Amounts are stored in the smallest currency unit and independently checked by Paystack.
create or replace function public.axion_create_pending_purchase_v4(
  p_reference text,
  p_plan text,
  p_amount_kobo integer,
  p_email text,
  p_price_region text
) returns boolean
language plpgsql
security definer
set search_path to 'pg_catalog', 'axion_private'
as $function$
declare
  v_email text := lower(trim(p_email));
  v_currency text;
  v_expected_amount integer;
begin
  if p_reference is null or p_reference !~ '^axion_[a-f0-9]{32}$'
     or p_plan <> 'lifetime'
     or v_email is null
     or length(v_email) > 254
     or v_email !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$'
     or p_price_region not in ('ng', 'intl') then
    raise exception 'Invalid purchase data';
  end if;

  if p_price_region = 'ng' then
    v_currency := 'NGN';
    v_expected_amount := 10000; -- ₦100.00 in kobo
  else
    v_currency := 'USD';
    v_expected_amount := 210; -- $2.10 in cents
  end if;

  if p_amount_kobo <> v_expected_amount then
    raise exception 'Invalid amount for selected payment region';
  end if;

  if exists (
    select 1 from axion_private.purchases
    where lower(customer_email) = v_email
      and plan = 'lifetime'
      and status in ('pending', 'paid')
      and refunded_at is null
      and (status <> 'pending' or created_at > now() - interval '45 minutes')
  ) then
    raise exception 'This email already has a pending or active lifetime purchase';
  end if;

  update axion_private.purchases
     set status = 'failed'
   where lower(customer_email) = v_email
     and plan = 'lifetime'
     and status = 'pending'
     and created_at <= now() - interval '45 minutes';

  insert into axion_private.purchases(
    paystack_reference,
    plan,
    amount_kobo,
    currency,
    status,
    recovery_code_hash,
    customer_email,
    price_region
  ) values (
    p_reference,
    p_plan,
    p_amount_kobo,
    v_currency,
    'pending',
    null,
    v_email,
    p_price_region
  );

  return true;
end;
$function$;

revoke all on function public.axion_create_pending_purchase_v4(text,text,integer,text,text)
  from public, anon, authenticated;
grant execute on function public.axion_create_pending_purchase_v4(text,text,integer,text,text)
  to service_role;
