# AXION payment backend

The deployed Supabase Edge Function source is tracked under `supabase/functions/`.

## Required Edge Function secrets

The email verification function requires these project secrets:

- `RESEND_API_KEY`: a Resend API key with permission to send email.
- `AXION_EMAIL_FROM`: a sender address on a domain verified in Resend, for example `AXION <noreply@your-verified-domain>`.
- `AXION_OTP_PEPPER`: a long, random secret used when hashing email codes. Generate a unique value; do not reuse a Paystack key or password.

Do not put these values in the Android app or commit them to GitHub. Add them in the Supabase Dashboard under the project's Edge Function secrets. Never send the values in chat.

The existing server-side `SUPABASE_SERVICE_ROLE_KEY` and `PAYSTACK_SECRET_KEY` are used only by Edge Functions. They must never be included in the APK.

## Payment rules currently deployed

- One-time lifetime purchase only.
- Nigerian test price: NGN 100 (10,000 kobo); restore to NGN 1,000 (100,000 kobo) before release.
- International display price: USD 1.00, charged as NGN 1,367 (136,700 kobo) using the agreed fixed equivalent.
- Both Paystack transactions currently use NGN.
- Email code: 12 uppercase alphanumeric characters, expires after 10 minutes, and can be used once.
- The verification token expires after 15 minutes and can be used once for checkout or restoration.
- Payment verification checks Paystack status, reference, exact amount, currency, and customer email.
- Lifetime access is issued only after server-side verification.
- Refund access is revoked only after a fully processed refund event is confirmed by Paystack.
- Email verification and purchase restoration do not require Discord login.

## Paystack webhook

Configure the test-mode webhook URL as:

`https://bckornaslcedovpameyz.supabase.co/functions/v1/axion-paystack-webhook`

The webhook verifies the Paystack signature. Configure the corresponding live-mode webhook separately when production credentials are enabled.

## Release checklist

1. Add and verify the Resend sender domain, then configure the three email secrets above.
2. Test email delivery, invalid/expired/reused codes, resend throttling, and verification token expiry.
3. Test Paystack successful, failed, abandoned, duplicate, wrong-amount, wrong-currency, and wrong-email transactions in test mode.
4. Test restoration on a second device and offline entitlement cache expiry.
5. Test pending, failed, and fully processed refunds; only a fully processed refund removes lifetime access.
6. Change the Nigerian price from NGN 100 to NGN 1,000 in both the database validation and Edge Function before release.
7. Switch Paystack to live credentials only after end-to-end tests and production webhook configuration are complete.
