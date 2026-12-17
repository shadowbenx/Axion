-- Separate Discord-owned entitlements from legacy email recovery entitlements.
drop index if exists axion_private.entitlements_discord_user_id_uidx;
alter table axion_private.entitlements
 drop column if exists discord_user_id,
 drop column if exists ad_free_active,
 drop column if exists payment_reference,
 drop column if exists revoke_reason;

create table if not exists axion_private.discord_entitlements (
 discord_user_id text primary key check(discord_user_id ~ '^[0-9]{15,22}$'),
 ad_free_active boolean not null default false,
 payment_reference text not null references axion_private.payments(payment_reference),
 plan text not null check(plan in ('monthly','lifetime')),
 expires_at timestamptz,
 granted_at timestamptz not null default now(),
 revoked_at timestamptz,
 revoke_reason text
);
create index if not exists discord_entitlements_payment_idx on axion_private.discord_entitlements(payment_reference);
alter table axion_private.discord_entitlements enable row level security;
revoke all on axion_private.discord_entitlements from public,anon,authenticated;
grant all on axion_private.discord_entitlements to service_role;

create or replace function public.axion_redeem_adfree_code(p_reference text,p_email text,p_code_hash text,p_discord_user_id text)
returns boolean language plpgsql security definer set search_path=''
as $$
declare v_code axion_private.verification_codes%rowtype; v_plan text;
begin
 if p_discord_user_id !~ '^[0-9]{15,22}$' then return false; end if;
 select p.plan into v_plan from axion_private.payments p where p.payment_reference=p_reference
 and p.email=lower(btrim(p_email)) and p.status='paid' and p.refunded_at is null for update;
 if not found then return false; end if;
 select * into v_code from axion_private.verification_codes vc where vc.payment_reference=p_reference
 and vc.email=lower(btrim(p_email)) and vc.code_hash=p_code_hash and vc.used=false and vc.expires_at>now() for update;
 if not found then return false; end if;
 update axion_private.verification_codes set used=true,used_at=now() where payment_reference=p_reference and used=false;
 if not found then return false; end if;
 insert into axion_private.discord_entitlements(discord_user_id,ad_free_active,payment_reference,plan,expires_at,granted_at,revoked_at,revoke_reason)
 values(p_discord_user_id,true,p_reference,v_plan,case when v_plan='monthly' then now()+interval '1 month' else null end,now(),null,null)
 on conflict(discord_user_id) do update set ad_free_active=true,payment_reference=excluded.payment_reference,
 plan=excluded.plan,expires_at=excluded.expires_at,granted_at=now(),revoked_at=null,revoke_reason=null;
 return true;
end; $$;

create or replace function public.axion_adfree_entitlement_status(p_discord_user_id text)
returns table(ad_free_active boolean,payment_reference text,expires_at timestamptz)
language sql security definer set search_path=''
as $$ select (e.ad_free_active and p.status='paid' and p.refunded_at is null and (e.expires_at is null or e.expires_at>now())),
e.payment_reference,e.expires_at from axion_private.discord_entitlements e
join axion_private.payments p using(payment_reference) where e.discord_user_id=p_discord_user_id limit 1; $$;

create or replace function public.axion_revoke_adfree(p_reference text default null,p_email text default null,p_discord_user_id text default null,p_reason text default null)
returns integer language plpgsql security definer set search_path=''
as $$
declare v_count integer:=0;
begin
 if num_nonnulls(p_reference,p_email,p_discord_user_id)<>1 then raise exception 'Supply exactly one revocation identifier'; end if;
 if p_discord_user_id is not null then
  update axion_private.payments set status='refunded',refunded_at=now(),updated_at=now()
  where payment_reference in(select payment_reference from axion_private.discord_entitlements where discord_user_id=p_discord_user_id);
  update axion_private.discord_entitlements set ad_free_active=false,revoked_at=now(),revoke_reason=left(p_reason,500) where discord_user_id=p_discord_user_id;
  get diagnostics v_count=row_count;
 else
  update axion_private.payments set status='refunded',refunded_at=now(),updated_at=now()
  where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and email=lower(btrim(p_email)));
  get diagnostics v_count=row_count;
  update axion_private.discord_entitlements set ad_free_active=false,revoked_at=now(),revoke_reason=left(p_reason,500)
  where payment_reference in(select payment_reference from axion_private.payments
   where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and email=lower(btrim(p_email))));
 end if;
 return v_count;
end; $$;
revoke all on function public.axion_redeem_adfree_code(text,text,text,text) from public,anon,authenticated;
revoke all on function public.axion_adfree_entitlement_status(text) from public,anon,authenticated;
revoke all on function public.axion_revoke_adfree(text,text,text,text) from public,anon,authenticated;
grant execute on function public.axion_redeem_adfree_code(text,text,text,text) to service_role;
grant execute on function public.axion_adfree_entitlement_status(text) to service_role;
grant execute on function public.axion_revoke_adfree(text,text,text,text) to service_role;