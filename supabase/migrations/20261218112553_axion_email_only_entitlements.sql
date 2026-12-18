-- Email-only AXION payment ownership and one-device entitlement sessions.
-- Existing legacy purchases/entitlements are preserved in place.
create unique index if not exists payments_one_open_or_paid_per_email_uidx
on axion_private.payments(lower(email))
where status in ('pending','paid') and refunded_at is null;

create or replace function public.axion_create_adfree_payment(
 p_reference text,p_amount bigint,p_currency text,p_email text,p_plan text
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_email text:=lower(btrim(p_email));
begin
 if p_reference is null or p_reference !~ '^axion_[a-f0-9]{32}$' or p_amount is null or p_amount<=0
 or p_currency not in ('NGN','USD') or p_plan<>'one_time' or v_email is null
 or v_email !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$' or length(v_email)>254
 then raise exception 'Invalid payment details'; end if;
 perform pg_advisory_xact_lock(hashtextextended(v_email,0));
 update axion_private.payments set status='failed',updated_at=now()
 where lower(email)=v_email and status='pending' and created_at<now()-interval '45 minutes';
 if exists(select 1 from axion_private.payments where lower(email)=v_email and status in ('pending','paid') and refunded_at is null)
 then raise exception 'This email already has a pending or active ad-free purchase'; end if;
 insert into axion_private.payments(payment_reference,amount,currency,email,plan)
 values(p_reference,p_amount,p_currency,v_email,p_plan);
 return true;
end; $$;

create or replace function public.axion_redeem_adfree_email_code(
 p_reference text,p_email text,p_code_hash text,p_access_token_hash text
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_payment axion_private.payments%rowtype; v_code axion_private.verification_codes%rowtype; v_email text:=lower(btrim(p_email));
begin
 if p_access_token_hash is null or p_access_token_hash !~ '^[0-9a-f]{64}$' then return false; end if;
 perform pg_advisory_xact_lock(hashtextextended(v_email,0));
 select * into v_payment from axion_private.payments where payment_reference=p_reference and lower(email)=v_email
 and status='paid' and refunded_at is null for update;
 if not found then return false; end if;
 select * into v_code from axion_private.verification_codes where payment_reference=p_reference and lower(email)=v_email
 and code_hash=p_code_hash and used=false and expires_at>now() for update;
 if not found then return false; end if;
 update axion_private.verification_codes set used=true,used_at=now() where payment_reference=p_reference and used=false;
 if not found then return false; end if;
 update axion_private.entitlement_access_tokens set revoked_at=now() where lower(email)=v_email and revoked_at is null;
 insert into axion_private.entitlement_access_tokens(token_hash,email) values(p_access_token_hash,v_email);
 return true;
end; $$;

create or replace function public.axion_email_entitlement_status(p_access_token_hash text)
returns table(ad_free_active boolean,email text,payment_reference text)
language plpgsql security definer set search_path=''
as $$
declare v_email text;
begin
 select t.email into v_email from axion_private.entitlement_access_tokens t
 where t.token_hash=p_access_token_hash and t.revoked_at is null;
 if v_email is null then return; end if;
 return query
 select true,v_email,p.payment_reference from axion_private.payments p
 where lower(p.email)=lower(v_email) and p.status='paid' and p.refunded_at is null
 union all
 select true,v_email,null::text from axion_private.entitlements e
 join axion_private.purchases p on p.id=e.purchase_id
 where lower(coalesce(e.customer_email,p.customer_email))=lower(v_email) and e.ad_free_active
 and e.revoked_at is null and p.status='paid' and p.refunded_at is null
 and (e.expires_at is null or e.expires_at>now()) limit 1;
end; $$;

create or replace function public.axion_link_legacy_email_entitlement(
 p_recovery_hash text,p_email text,p_access_token_hash text
) returns boolean language plpgsql security definer set search_path=''
as $$
declare v_entitlement_id uuid; v_email text:=lower(btrim(p_email));
begin
 if p_recovery_hash is null or p_recovery_hash !~ '^[0-9a-f]{64}$'
 or p_access_token_hash is null or p_access_token_hash !~ '^[0-9a-f]{64}$'
 or v_email is null or v_email !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$' or length(v_email)>254
 then return false; end if;
 perform pg_advisory_xact_lock(hashtextextended(v_email,0));
 if exists(select 1 from axion_private.payments where lower(email)=v_email and status='paid' and refunded_at is null) then return false; end if;
 select e.id into v_entitlement_id from axion_private.entitlements e
 join axion_private.purchases p on p.id=e.purchase_id
 where e.recovery_code_hash=p_recovery_hash and e.revoked_at is null and (e.expires_at is null or e.expires_at>now())
 and p.status='paid' and p.refunded_at is null and (e.customer_email is null or lower(e.customer_email)=v_email)
 for update of e,p limit 1;
 if v_entitlement_id is null then return false; end if;
 update axion_private.entitlements set customer_email=v_email,ad_free_active=true where id=v_entitlement_id;
 update axion_private.entitlement_access_tokens set revoked_at=now() where lower(email)=v_email and revoked_at is null;
 insert into axion_private.entitlement_access_tokens(token_hash,email) values(p_access_token_hash,v_email);
 return true;
end; $$;

revoke all on function public.axion_create_adfree_payment(text,bigint,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_redeem_adfree_email_code(text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_email_entitlement_status(text) from public,anon,authenticated;
revoke all on function public.axion_link_legacy_email_entitlement(text,text,text) from public,anon,authenticated;
grant execute on function public.axion_create_adfree_payment(text,bigint,text,text,text) to service_role;
grant execute on function public.axion_redeem_adfree_email_code(text,text,text,text) to service_role;
grant execute on function public.axion_email_entitlement_status(text) to service_role;
grant execute on function public.axion_link_legacy_email_entitlement(text,text,text) to service_role;
