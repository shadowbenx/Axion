Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok");
  return new Response(JSON.stringify({ error: "Refund requests are no longer accepted through AXION. Contact support for account or payment questions." }), {
    status: 410,
    headers: { "Content-Type": "application/json" }
  });
});