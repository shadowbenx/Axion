-- AXION Discord-bound ad-free purchase entitlements.
create schema if not exists axion_private;

create table if not exists axion_private.payments (
 payment_reference text primary key,
 amount bigint not null check(amount>0),
 currency text not null check(currency in ('NGN','USD')),
 email text not null check(email=lower(btrim(email)) and length(email) between 3 and 254),
 plan text not null check(plan in ('monthly','lifetime')),
 status text not null default 'pending' check(status in ('pending','paid','refunded','failed')),
 paystack_transaction_id text,
 paid_at timestamptz,
 refunded_at timestamptz,
 created_at timestamptz not null default now(),
 updated_at timestamptz not null default now()
);
create table if not exists axion_private.verification_codes (
 payment_reference text primary key references axion_private.payments(payment_reference),
 email text not null,
 code_hash text not null check(code_hash ~ '^[0-9a-f]{64}$'),
 expires_at timestamptz not null,
 used boolean not null default false,
 created_at timestamptz not null default now(),
 used_at timestamptz,
 email_sent_at timestamptz,
 email_claimed_at timestamptz
);
alter table axion_private.entitlements
 add column if not exists discord_user_id text,
 add column if not exists ad_free_active boolean not null default false,
 add column if not exists payment_reference text references axion_private.payments(payment_reference),
 add column if not exists revoke_reason text;
create table if not exists axion_private.paystack_webhook_events (
 event_key text primary key,
 payment_reference text not null,
 event_type text not null,
 received_at timestamptz not null default now()
);
create unique index if not exists entitlements_discord_user_id_uidx
 on axion_private.entitlements(discord_user_id) where discord_user_id is not null;
create index if not exists verification_codes_expiry_idx on axion_private.verification_codes(expires_at);
create index if not exists payments_email_idx on axion_private.payments(email);
create index if not exists entitlements_payment_reference_idx on axion_private.entitlements(payment_reference);
alter table axion_private.payments enable row level security;
alter table axion_private.verification_codes enable row level security;
alter table axion_private.entitlements enable row level security;
alter table axion_private.paystack_webhook_events enable row level security;
revoke all on all tables in schema axion_private from public,anon,authenticated;
grant usage on schema axion_private to service_role;
grant all on all tables in schema axion_private to service_role;

create or replace function public.axion_create_adfree_payment(p_reference text,p_amount bigint,p_currency text,p_email text,p_plan text)
returns boolean language plpgsql security definer set search_path=''
as $$
begin
 if p_reference !~ '^axion_[a-f0-9]{32}$' or p_amount<=0 or p_currency not in ('NGN','USD')
 or p_plan not in ('monthly','lifetime') or lower(btrim(p_email)) !~ '^[^[:space:]@]+@[^[:space:]@]+[.][^[:space:]@]+$'
 or length(p_email)>254 then raise exception 'Invalid payment details'; end if;
 insert into axion_private.payments(payment_reference,amount,currency,email,plan)
 values(p_reference,p_amount,p_currency,lower(btrim(p_email)),p_plan);
 return true;
end; $$;

create or replace function public.axion_process_adfree_payment(p_reference text,p_amount bigint,p_currency text,p_email text,p_code_hash text,p_expires_at timestamptz,p_event_key text,p_transaction_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
declare v_payment axion_private.payments%rowtype;
begin
 select * into v_payment from axion_private.payments where payment_reference=p_reference for update;
 if not found or v_payment.amount<>p_amount or v_payment.currency<>p_currency or v_payment.email<>lower(btrim(p_email))
 or v_payment.status='refunded' or p_code_hash !~ '^[0-9a-f]{64}$' then return false; end if;
 insert into axion_private.paystack_webhook_events(event_key,payment_reference,event_type)
 values(p_event_key,p_reference,'charge.success') on conflict(event_key) do nothing;
 update axion_private.payments set status='paid',paid_at=coalesce(paid_at,now()),
 paystack_transaction_id=coalesce(paystack_transaction_id,p_transaction_id),updated_at=now()
 where payment_reference=p_reference;
 update axion_private.verification_codes set code_hash=p_code_hash,expires_at=p_expires_at,email_claimed_at=now()
 where payment_reference=p_reference and email_sent_at is null
 and (email_claimed_at is null or email_claimed_at<now()-interval '5 minutes');
 if found then return true; end if;
 if exists(select 1 from axion_private.verification_codes where payment_reference=p_reference) then return false; end if;
 insert into axion_private.verification_codes(payment_reference,email,code_hash,expires_at,used,email_claimed_at)
 values(p_reference,lower(btrim(p_email)),p_code_hash,p_expires_at,false,now());
 return true;
end; $$;

create or replace function public.axion_mark_adfree_email_sent(p_reference text)
returns boolean language plpgsql security definer set search_path=''
as $$ begin update axion_private.verification_codes set email_sent_at=now(),email_claimed_at=null
where payment_reference=p_reference and email_sent_at is null; return found; end; $$;
create or replace function public.axion_release_adfree_email_claim(p_reference text)
returns boolean language plpgsql security definer set search_path=''
as $$ begin update axion_private.verification_codes set email_claimed_at=null
where payment_reference=p_reference and email_sent_at is null; return found; end; $$;

create or replace function public.axion_redeem_adfree_code(p_reference text,p_email text,p_code_hash text,p_discord_user_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
declare v_code axion_private.verification_codes%rowtype;
begin
 if p_discord_user_id !~ '^[0-9]{15,22}$' then return false; end if;
 select vc.* into v_code from axion_private.verification_codes vc
 join axion_private.payments p using(payment_reference)
 where vc.payment_reference=p_reference and vc.email=lower(btrim(p_email)) and vc.code_hash=p_code_hash
 and vc.used=false and vc.expires_at>now() and p.status='paid' and p.refunded_at is null
 for update of vc,p;
 if not found then return false; end if;
 update axion_private.verification_codes set used=true,used_at=now()
 where payment_reference=p_reference and used=false;
 if not found then return false; end if;
 insert into axion_private.entitlements(discord_user_id,ad_free_active,payment_reference,granted_at,revoked_at,revoke_reason)
 values(p_discord_user_id,true,p_reference,now(),null,null)
 on conflict(discord_user_id) where discord_user_id is not null do update
 set ad_free_active=true,payment_reference=excluded.payment_reference,granted_at=now(),revoked_at=null,revoke_reason=null;
 return true;
end; $$;

create or replace function public.axion_adfree_entitlement_status(p_discord_user_id text)
returns table(ad_free_active boolean,payment_reference text,expires_at timestamptz)
language sql security definer set search_path=''
as $$ select (e.ad_free_active and p.status='paid' and p.refunded_at is null),e.payment_reference,null::timestamptz
from axion_private.entitlements e join axion_private.payments p using(payment_reference)
where e.discord_user_id=p_discord_user_id limit 1; $$;

create or replace function public.axion_revoke_adfree(p_reference text default null,p_email text default null,p_discord_user_id text default null,p_reason text default null)
returns integer language plpgsql security definer set search_path=''
as $$
declare v_count integer:=0;
begin
 if num_nonnulls(p_reference,p_email,p_discord_user_id)<>1 then raise exception 'Supply exactly one revocation identifier'; end if;
 if p_discord_user_id is not null then
  update axion_private.payments set status='refunded',refunded_at=now(),updated_at=now()
  where payment_reference in(select payment_reference from axion_private.entitlements where discord_user_id=p_discord_user_id and payment_reference is not null);
  update axion_private.entitlements set ad_free_active=false,revoked_at=now(),revoke_reason=left(p_reason,500)
  where discord_user_id=p_discord_user_id;
  get diagnostics v_count=row_count;
 else
  update axion_private.payments set status='refunded',refunded_at=now(),updated_at=now()
  where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and email=lower(btrim(p_email)));
  get diagnostics v_count=row_count;
  update axion_private.entitlements set ad_free_active=false,revoked_at=now(),revoke_reason=left(p_reason,500)
  where payment_reference in(select payment_reference from axion_private.payments
   where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and email=lower(btrim(p_email))));
 end if;
 return v_count;
end; $$;

revoke all on function public.axion_create_adfree_payment(text,bigint,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_process_adfree_payment(text,bigint,text,text,text,timestamptz,text,text) from public,anon,authenticated;
revoke all on function public.axion_mark_adfree_email_sent(text) from public,anon,authenticated;
revoke all on function public.axion_release_adfree_email_claim(text) from public,anon,authenticated;
revoke all on function public.axion_redeem_adfree_code(text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_adfree_entitlement_status(text) from public,anon,authenticated;
revoke all on function public.axion_revoke_adfree(text,text,text,text) from public,anon,authenticated;
grant execute on function public.axion_create_adfree_payment(text,bigint,text,text,text) to service_role;
grant execute on function public.axion_process_adfree_payment(text,bigint,text,text,text,timestamptz,text,text) to service_role;
grant execute on function public.axion_mark_adfree_email_sent(text) to service_role;
grant execute on function public.axion_release_adfree_email_claim(text) to service_role;
grant execute on function public.axion_redeem_adfree_code(text,text,text,text) to service_role;
grant execute on function public.axion_adfree_entitlement_status(text) to service_role;
grant execute on function public.axion_revoke_adfree(text,text,text,text) to service_role;
