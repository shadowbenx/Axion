export async function sendVerificationEmail({ to, code }: { to: string; code: string }) {
  const apiKey = Deno.env.get("BREVO_API_KEY");
  const sender = Deno.env.get("EMAIL_FROM");
  const senderName = Deno.env.get("EMAIL_FROM_NAME") ?? "AXION";
  if (!apiKey || !sender) throw new Error("Brevo email service is not configured");
  const response = await fetch("https://api.brevo.com/v3/smtp/email", {
    method: "POST",
    headers: { "api-key": apiKey, "content-type": "application/json", accept: "application/json" },
    body: JSON.stringify({
      sender: { email: sender, name: senderName }, to: [{ email: to }],
      subject: "Your AXION ad-free verification code",
      textContent: `Your AXION verification code is ${code}. It expires in 15 minutes and can only be used once. If you did not make this purchase, ignore this email.`,
      htmlContent: `<div style="font-family:Arial,sans-serif;max-width:520px;margin:auto;padding:28px;background:#100d1a;color:#fff;border-radius:16px"><h1 style="color:#a78bfa">Your AXION verification code</h1><p>Enter this code in AXION to activate your email-linked ad-free access:</p><div style="font-size:30px;font-weight:700;letter-spacing:6px;padding:18px;background:#211a32;border-radius:12px;text-align:center">${code}</div><p>This code expires in <b>15 minutes</b> and can only be used once.</p><p style="color:#aaa;font-size:12px">If you did not make this purchase, ignore this email.</p></div>`,
    }),
  });
  if (!response.ok) {
    const detail = await response.text().catch(() => "");
    console.error("Brevo delivery failed", response.status, detail.slice(0, 300));
    throw new Error("Verification email could not be delivered");
  }
}
