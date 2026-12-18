-- One-time-only checkout plan. Preserve historical monthly/lifetime rows for old records.
alter table axion_private.payments drop constraint if exists payments_plan_check;
alter table axion_private.payments add constraint payments_plan_check
  check (plan in ('one_time','monthly','lifetime'));

create or replace function public.axion_create_adfree_payment(
  p_reference text, p_amount bigint, p_currency text, p_email text, p_plan text
) returns boolean
language plpgsql security definer set search_path=''
as $function$
begin
  if p_reference !~ '^axion_[a-f0-9]{32}$' or p_amount <= 0
     or p_currency not in ('NGN','USD') or p_plan not in ('one_time','monthly','lifetime')
     or lower(btrim(p_email)) !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$'
     or length(p_email) > 254 then raise exception 'Invalid payment details'; end if;
  insert into axion_private.payments(payment_reference,amount,currency,email,plan)
  values(p_reference,p_amount,p_currency,lower(btrim(p_email)),p_plan);
  return true;
end; $function$;

create or replace function public.axion_create_adfree_payment(
  p_reference text, p_amount bigint, p_currency text, p_email text, p_plan text, p_discord_user_id text
) returns boolean
language plpgsql security definer set search_path=''
as $function$
begin
 if p_discord_user_id is null or p_discord_user_id !~ '^[0-9]{15,22}$'
    or p_reference is null or p_reference !~ '^axion_[a-f0-9]{32}$'
    or p_amount is null or p_amount<=0 or p_currency not in ('NGN','USD')
    or p_plan not in ('one_time','monthly','lifetime')
    or p_email is null or lower(btrim(p_email)) !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$'
    or length(p_email)>254 then raise exception 'Invalid payment details'; end if;
 perform pg_advisory_xact_lock(hashtextextended(p_discord_user_id,0));
 update axion_private.payments set status='failed',updated_at=now()
  where discord_user_id=p_discord_user_id and status='pending' and created_at<now()-interval '45 minutes';
 if exists(select 1 from axion_private.discord_entitlements d join axion_private.payments p using(payment_reference)
   where d.discord_user_id=p_discord_user_id and d.ad_free_active and d.revoked_at is null
   and p.status='paid' and p.refunded_at is null and (d.expires_at is null or d.expires_at>now()))
 or exists(select 1 from axion_private.entitlements e join axion_private.purchases p on p.id=e.purchase_id
   where e.discord_user_id=p_discord_user_id and e.ad_free_active and e.revoked_at is null
   and p.status='paid' and p.refunded_at is null and (e.expires_at is null or e.expires_at>now())) then
   raise exception 'This Discord account already has an active ad-free entitlement';
 end if;
 if exists(select 1 from axion_private.payments where discord_user_id=p_discord_user_id and status in ('pending','paid') and refunded_at is null) then
   raise exception 'A purchase is already pending or active for this Discord account';
 end if;
 insert into axion_private.payments(payment_reference,amount,currency,email,plan,discord_user_id)
 values(p_reference,p_amount,p_currency,lower(btrim(p_email)),p_plan,p_discord_user_id);
 return true;
end; $function$;
