-- Process Paystack refund.processed webhooks and revoke both new and legacy entitlements.
create or replace function public.axion_process_paystack_refund(
  p_transaction_reference text,
  p_refund_reference text,
  p_event_key text
) returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_payment_reference text;
  v_purchase_id uuid;
  v_inserted integer;
begin
  if p_transaction_reference is null or length(p_transaction_reference) < 5 or length(p_transaction_reference) > 100
     or p_event_key is null or length(p_event_key) < 5 or length(p_event_key) > 200 then
    raise exception 'Invalid refund event';
  end if;

  insert into axion_private.payment_events(provider_event_id, paystack_reference, event_type)
  values (p_event_key, p_transaction_reference, 'refund.processed')
  on conflict (provider_event_id) do nothing;
  get diagnostics v_inserted = row_count;
  if v_inserted = 0 then return true; end if;

  update axion_private.payments
    set status = 'refunded', refunded_at = coalesce(refunded_at, now()), updated_at = now()
    where payment_reference = p_transaction_reference
    returning payment_reference into v_payment_reference;

  if v_payment_reference is not null then
    update axion_private.discord_entitlements
      set ad_free_active = false, revoked_at = coalesce(revoked_at, now()),
          revoke_reason = 'Paystack refund processed'
      where payment_reference = v_payment_reference;
    return true;
  end if;

  update axion_private.purchases
    set refunded_at = coalesce(refunded_at, now()),
        paystack_refund_id = coalesce(paystack_refund_id, p_refund_reference),
        status = 'refunded'
    where paystack_reference = p_transaction_reference
    returning id into v_purchase_id;

  if v_purchase_id is null then raise exception 'Refund transaction reference was not found'; end if;

  update axion_private.entitlements
    set ad_free_active = false, revoked_at = coalesce(revoked_at, now())
    where purchase_id = v_purchase_id;
  return true;
end;
$$;

revoke all on function public.axion_process_paystack_refund(text,text,text) from public, anon, authenticated;
grant execute on function public.axion_process_paystack_refund(text,text,text) to service_role;
