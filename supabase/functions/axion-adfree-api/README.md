# AXION Discord-bound ad-free payments

The new backend is deployed as a Supabase Edge Function:
`https://bckornaslcedovpameyz.supabase.co/functions/v1/axion-adfree-api`

Routes:
- `POST /payments/initialize` — body: `{ "email": "...", "plan": "monthly|lifetime", "currency": "NGN|USD" }`
- `POST /webhooks/paystack` — configure as the Paystack webhook URL.
- `POST /verify-code` — requires `Authorization: Bearer <Discord OAuth access token>`; body: `{ "payment_reference": "...", "email": "...", "code": "..." }`
- `GET /entitlement/status` — requires the same Discord OAuth bearer token.
- `POST /admin/revoke` — requires `x-admin-api-key`; body contains exactly one of `payment_reference`, `email`, or `discord_user_id`, plus optional `reason`.

The API validates Discord tokens with Discord's `/users/@me` endpoint and persists only the Discord user ID. It does not save usernames, avatars, or Discord emails. Codes are 10-character cryptographically random uppercase alphanumeric strings; only SHA-256 hashes are stored. The webhook validates Paystack's HMAC-SHA512 signature and independently verifies the transaction. Database functions serialize redemption and webhook processing.

## Required Edge Function secrets

Set these in Supabase Dashboard → Project Settings → Edge Functions → Secrets:
- `PAYSTACK_SECRET_KEY`
- `BREVO_API_KEY`
- `EMAIL_FROM` (a sender verified in Brevo)
- `EMAIL_FROM_NAME` (e.g. AXION)
- `ADMIN_API_KEY` (generate a long random value; never put it in the app)
- `VERIFICATION_CODE_PEPPER` (generate a separate long random value; never put it in the app)
- `ALLOWED_ORIGINS` (comma-separated website origins, e.g. `https://axion.site.je`)

Supabase Edge Functions also need `SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` server-side. Confirm those are available in the project's Edge Function environment; never ship the service-role key to Android or the website.

## Important integration notes

The NGN amounts currently match the existing Android checkout source: monthly NGN 710 and lifetime NGN 3,050. USD uses the currently displayed equivalents of USD 0.51 and USD 2.19. Paystack must have USD payments enabled for the merchant account; otherwise USD initialization will be rejected by Paystack.

The Android client must obtain an actual Discord OAuth access token (prefer authorization-code + PKCE) and send it as a Bearer token. The existing WebView token-extraction implementation is not OAuth and should be replaced before release. The client must refresh entitlement on app launch/resume and periodically while foregrounded; any failed status check means ads stay visible.

The new backend is deployed but does not become active in the APK until the app UI calls this API. The new secret values must be configured before live payment/email testing.