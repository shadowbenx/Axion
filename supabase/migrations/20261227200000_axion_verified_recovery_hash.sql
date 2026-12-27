-- Attach a recovery-code hash only after a Paystack transaction has been
-- verified and its entitlement has been created. Existing recovery hashes are
-- intentionally never overwritten, preserving codes already issued to buyers.

CREATE OR REPLACE FUNCTION public.axion_attach_entitlement_recovery_hash(
  p_reference text,
  p_recovery_hash text
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'pg_catalog', 'axion_private'
AS $function$
DECLARE
  v_changed integer;
BEGIN
  IF p_reference IS NULL
     OR p_reference !~ '^axion_[a-f0-9]{32}$'
     OR p_recovery_hash IS NULL
     OR p_recovery_hash !~ '^[0-9a-f]{64}$' THEN
    RETURN false;
  END IF;

  UPDATE axion_private.entitlements AS e
  SET recovery_code_hash = p_recovery_hash
  FROM axion_private.purchases AS p
  WHERE p.id = e.purchase_id
    AND p.paystack_reference = p_reference
    AND p.status = 'paid'
    AND p.refunded_at IS NULL
    AND e.revoked_at IS NULL
    AND (
      e.recovery_code_hash IS NULL
      OR e.recovery_code_hash = p_recovery_hash
    );

  GET DIAGNOSTICS v_changed = ROW_COUNT;
  RETURN v_changed > 0;
END;
$function$;

REVOKE ALL ON FUNCTION public.axion_attach_entitlement_recovery_hash(text, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.axion_attach_entitlement_recovery_hash(text, text) FROM anon, authenticated;
GRANT EXECUTE ON FUNCTION public.axion_attach_entitlement_recovery_hash(text, text) TO service_role;
