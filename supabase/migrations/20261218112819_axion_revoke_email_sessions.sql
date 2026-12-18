-- Admin revocations also invalidate email access tokens; retain Discord overload compatibility for historical records.
create or replace function public.axion_revoke_adfree(
 p_reference text default null,p_email text default null,p_discord_user_id text default null,p_reason text default null
) returns integer language plpgsql security definer set search_path=''
as $$
declare v_count integer:=0;
begin
 if num_nonnulls(p_reference,p_email,p_discord_user_id)<>1 then raise exception 'Supply exactly one revocation identifier'; end if;
 if p_discord_user_id is not null then
  update axion_private.payments set status='refunded',refunded_at=coalesce(refunded_at,now()),updated_at=now()
  where payment_reference in(select payment_reference from axion_private.discord_entitlements where discord_user_id=p_discord_user_id);
  update axion_private.discord_entitlements set ad_free_active=false,revoked_at=coalesce(revoked_at,now()),revoke_reason=left(p_reason,500)
  where discord_user_id=p_discord_user_id;
  get diagnostics v_count=row_count;
 else
  update axion_private.payments set status='refunded',refunded_at=coalesce(refunded_at,now()),updated_at=now()
  where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and lower(email)=lower(btrim(p_email)));
  get diagnostics v_count=row_count;
  update axion_private.entitlement_access_tokens set revoked_at=coalesce(revoked_at,now())
  where (p_email is not null and lower(email)=lower(btrim(p_email)) and revoked_at is null)
  or (p_reference is not null and lower(email)=(select lower(email) from axion_private.payments where payment_reference=p_reference));
  update axion_private.discord_entitlements set ad_free_active=false,revoked_at=coalesce(revoked_at,now()),revoke_reason=left(p_reason,500)
  where payment_reference in(select payment_reference from axion_private.payments
   where (p_reference is not null and payment_reference=p_reference) or (p_email is not null and lower(email)=lower(btrim(p_email))));
  update axion_private.entitlements set ad_free_active=false,revoked_at=coalesce(revoked_at,now())
  where purchase_id in(select id from axion_private.purchases
   where (p_reference is not null and paystack_reference=p_reference) or (p_email is not null and lower(customer_email)=lower(btrim(p_email))));
 end if;
 return v_count;
end; $$;
revoke all on function public.axion_revoke_adfree(text,text,text,text) from public,anon,authenticated;
grant execute on function public.axion_revoke_adfree(text,text,text,text) to service_role;
