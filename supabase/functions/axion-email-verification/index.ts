Deno.serve((req: Request) => new Response(
  JSON.stringify({ error: "This legacy email endpoint has been retired. Use axion-adfree-api; verification messages are sent exclusively through Brevo." }),
  { status: 410, headers: { "Content-Type": "application/json", "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type", "Access-Control-Allow-Methods": "POST, OPTIONS" } }
));