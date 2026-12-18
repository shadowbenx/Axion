-- Discord OAuth-bound purchases and compatibility for the four legacy entitlements.
-- No existing purchase or entitlement row is deleted or rewritten.
alter table axion_private.payments add column if not exists discord_user_id text, add column if not exists expires_at timestamptz;
alter table axion_private.entitlements add column if not exists discord_user_id text, add column if not exists ad_free_active boolean not null default false;
create unique index if not exists entitlements_discord_user_id_uidx on axion_private.entitlements(discord_user_id) where discord_user_id is not null;
create index if not exists payments_discord_user_id_idx on axion_private.payments(discord_user_id);
create unique index if not exists payments_one_open_or_paid_per_discord_uidx on axion_private.payments(discord_user_id)
 where discord_user_id is not null and status in ('pending','paid') and refunded_at is null;

create or replace function public.axion_create_adfree_payment(p_reference text,p_amount bigint,p_currency text,p_email text,p_plan text,p_discord_user_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
begin
 if p_reference !~ '^axion_[a-f0-9]{32}$' or p_amount<=0 or p_currency not in ('NGN','USD')
 or p_plan not in ('monthly','lifetime') or lower(btrim(p_email)) !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$'
 or length(p_email)>254 or p_discord_user_id !~ '^[0-9]{15,22}$' then raise exception 'Invalid payment details'; end if;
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
end; $$;

create or replace function public.axion_redeem_adfree_code(p_reference text,p_email text,p_code_hash text,p_discord_user_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
declare v_code axion_private.verification_codes%rowtype; v_payment axion_private.payments%rowtype;
begin
 if p_discord_user_id !~ '^[0-9]{15,22}$' then return false; end if;
 perform pg_advisory_xact_lock(hashtextextended(p_discord_user_id,0));
 select * into v_payment from axion_private.payments where payment_reference=p_reference and email=lower(btrim(p_email))
  and discord_user_id=p_discord_user_id and status='paid' and refunded_at is null for update;
 if not found then return false; end if;
 if exists(select 1 from axion_private.discord_entitlements where discord_user_id=p_discord_user_id and ad_free_active
   and revoked_at is null and (expires_at is null or expires_at>now()))
 or exists(select 1 from axion_private.entitlements where discord_user_id=p_discord_user_id and ad_free_active
   and revoked_at is null and (expires_at is null or expires_at>now())) then return false; end if;
 select * into v_code from axion_private.verification_codes where payment_reference=p_reference and email=lower(btrim(p_email))
  and code_hash=p_code_hash and used=false and expires_at>now() for update;
 if not found then return false; end if;
 update axion_private.verification_codes set used=true,used_at=now() where payment_reference=p_reference and used=false;
 if not found then return false; end if;
 insert into axion_private.discord_entitlements(discord_user_id,ad_free_active,payment_reference,plan,expires_at,granted_at,revoked_at,revoke_reason)
 values(p_discord_user_id,true,p_reference,v_payment.plan,case when v_payment.plan='monthly' then now()+interval '1 month' else null end,now(),null,null);
 return true;
end; $$;

create or replace function public.axion_link_legacy_entitlement(p_recovery_hash text,p_discord_user_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
declare v_entitlement_id uuid;
begin
 if p_discord_user_id !~ '^[0-9]{15,22}$' or p_recovery_hash !~ '^[0-9a-f]{64}$' then return false; end if;
 perform pg_advisory_xact_lock(hashtextextended(p_discord_user_id,0));
 if exists(select 1 from axion_private.discord_entitlements where discord_user_id=p_discord_user_id and ad_free_active
   and revoked_at is null and (expires_at is null or expires_at>now()))
 or exists(select 1 from axion_private.entitlements where discord_user_id=p_discord_user_id and ad_free_active
   and revoked_at is null and (expires_at is null or expires_at>now())) then return false; end if;
 select e.id into v_entitlement_id from axion_private.entitlements e join axion_private.purchases p on p.id=e.purchase_id
  where e.recovery_code_hash=p_recovery_hash and e.revoked_at is null and (e.expires_at is null or e.expires_at>now())
  and p.status='paid' and p.refunded_at is null for update of e,p limit 1;
 if v_entitlement_id is null then return false; end if;
 update axion_private.entitlements set discord_user_id=p_discord_user_id,ad_free_active=true
  where id=v_entitlement_id and discord_user_id is null;
 return found;
end; $$;

create or replace function public.axion_adfree_entitlement_status(p_discord_user_id text)
returns table(ad_free_active boolean,payment_reference text,expires_at timestamptz)
language sql security definer set search_path=''
as $$
 select true,null::text,e.expires_at from axion_private.entitlements e join axion_private.purchases p on p.id=e.purchase_id
  where e.discord_user_id=p_discord_user_id and e.ad_free_active and e.revoked_at is null
  and p.status='paid' and p.refunded_at is null and (e.expires_at is null or e.expires_at>now())
 union all
 select true,d.payment_reference,d.expires_at from axion_private.discord_entitlements d join axion_private.payments p using(payment_reference)
  where d.discord_user_id=p_discord_user_id and d.ad_free_active and d.revoked_at is null
  and p.status='paid' and p.refunded_at is null and (d.expires_at is null or d.expires_at>now())
 limit 1;
$$;

revoke all on function public.axion_create_adfree_payment(text,bigint,text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_redeem_adfree_code(text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_link_legacy_entitlement(text,text) from public,anon,authenticated;
revoke all on function public.axion_adfree_entitlement_status(text) from public,anon,authenticated;
grant execute on function public.axion_create_adfree_payment(text,bigint,text,text,text,text) to service_role;
grant execute on function public.axion_redeem_adfree_code(text,text,text,text) to service_role;
grant execute on function public.axion_link_legacy_entitlement(text,text) to service_role;
grant execute on function public.axion_adfree_entitlement_status(text) to service_role;
