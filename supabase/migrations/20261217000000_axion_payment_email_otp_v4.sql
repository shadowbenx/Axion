create or replace function public.axion_create_pending_purchase_v4(p_reference text,p_plan text,p_amount_kobo integer,p_email text,p_price_region text)
returns boolean language plpgsql security definer set search_path to 'pg_catalog','axion_private' as $function$
begin
 if p_reference !~ '^axion_[a-f0-9]{32}$' or p_plan not in ('monthly','lifetime') or p_email is null or length(trim(p_email))>254 or lower(trim(p_email)) !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$' or p_price_region<>'ng' then raise exception 'Invalid purchase data'; end if;
 if (p_plan='monthly' and p_amount_kobo<>71000) or (p_plan='lifetime' and p_amount_kobo<>305000) then raise exception 'Invalid amount'; end if;
 if exists(select 1 from axion_private.purchases where lower(customer_email)=lower(trim(p_email)) and plan='lifetime' and status='paid' and refunded_at is null) then raise exception 'This email already has an active lifetime purchase'; end if;
 insert into axion_private.purchases(paystack_reference,plan,amount_kobo,currency,status,recovery_code_hash,customer_email,price_region) values(p_reference,p_plan,p_amount_kobo,'NGN','pending',null,lower(trim(p_email)),'ng');
 return true;
end; $function$;

create or replace function public.axion_consume_payment_verification_token(p_reference text,p_token_hash text)
returns boolean language plpgsql security definer set search_path to 'pg_catalog','axion_private' as $function$
declare v_email text; v_token axion_private.email_verification_tokens%rowtype;
begin
 if p_reference is null or p_reference !~ '^axion_[a-f0-9]{32}$' or p_token_hash is null or p_token_hash !~ '^[0-9a-f]{64}$' then return false; end if;
 select lower(customer_email) into v_email from axion_private.purchases where paystack_reference=p_reference for update;
 if v_email is null then return false; end if;
 select * into v_token from axion_private.email_verification_tokens where token_hash=p_token_hash and email=v_email and consumed_at is null and expires_at>now() for update;
 if not found then return false; end if;
 update axion_private.email_verification_tokens set consumed_at=now() where token_hash=p_token_hash;
 return true;
end; $function$;

create or replace function public.axion_create_entitlement_v4(p_reference text)
returns boolean language plpgsql security definer set search_path to 'pg_catalog','axion_private' as $function$
declare p axion_private.purchases%rowtype;
begin
 select * into p from axion_private.purchases where paystack_reference=p_reference and status='paid' and refunded_at is null for update;
 if not found or p.customer_email is null or p.plan not in ('monthly','lifetime') then return false; end if;
 insert into axion_private.entitlements(purchase_id,recovery_code_hash,plan,starts_at,expires_at,customer_email)
 values(p.id,null,p.plan,coalesce(p.verified_at,now()),case when p.plan='monthly' then coalesce(p.verified_at,now())+interval '1 month' else null end,lower(p.customer_email))
 on conflict(purchase_id) do nothing;
 return true;
end; $function$;

revoke all on function public.axion_create_pending_purchase_v4(text,text,integer,text,text) from public,anon,authenticated;
revoke all on function public.axion_consume_payment_verification_token(text,text) from public,anon,authenticated;
revoke all on function public.axion_create_entitlement_v4(text) from public,anon,authenticated;
grant execute on function public.axion_create_pending_purchase_v4(text,text,integer,text,text) to service_role;
grant execute on function public.axion_consume_payment_verification_token(text,text) to service_role;
grant execute on function public.axion_create_entitlement_v4(text) to service_role;
