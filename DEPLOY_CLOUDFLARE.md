# Deploying with Docker + Cloudflare Tunnel

This project is set up so the browser only ever talks to **one** origin: an nginx container
that serves the built React app and reverse-proxies every `/api/*` call to the right backend
service over Docker's internal network. That's what makes a single Cloudflare Tunnel work at
all — there's nothing else to expose, and nothing for the browser to CORS against.

This exact setup (build, `docker compose up`, and a real `cloudflared` quick tunnel) has been
tested end-to-end: login, KYC document upload, admin verification, AI document analysis, and a
real signature-verified Razorpay payment all confirmed working over HTTPS through the tunnel.

## 1. Fill in `.env`

Open the `.env` file at the project root. `MYSQL_ROOT_PASSWORD`, `JWT_SECRET`, and
`IMS_INTERNAL_SERVICE_TOKEN` are already filled in with freshly generated values — leave them as
they are. You only need to provide:

- `RAZORPAY_KEY_ID` / `RAZORPAY_KEY_SECRET` — use **test** keys from your Razorpay dashboard.
- `OPENROUTER_API_KEY` — from https://openrouter.ai/keys.

## 2. Build and start everything

```bash
docker compose up -d --build
```

This starts 8 containers: MySQL, MongoDB, the 5 backend services, and the nginx+frontend
container. First build takes a few minutes (Maven/npm/dotnet/pip all download fresh). Check
everything is healthy:

```bash
docker compose ps
```

All services should show `Up`. If `payment-service` (or any Java service) restart-loops with
"no main manifest attribute", rebuild it: `docker compose build <service> && docker compose up -d <service>`.

Open `http://localhost:5173` yourself first and confirm login works before opening it to the
internet.

## 3. Start the tunnel

```powershell
cloudflared tunnel --url http://localhost:5173
```

Cloudflare prints a random `https://<random-words>.trycloudflare.com` URL — that's the one you
share. It changes every time you restart `cloudflared`, since this is an ephemeral "quick
tunnel" (fine for demos/testing; for a stable link you'd need a named tunnel on a domain you
control, which is a separate Cloudflare setup this project doesn't require).

## What NOT to worry about

- **CORS**: not applicable — the browser only ever calls the tunnel's own origin. nginx forwards
  to each backend server-side, which isn't subject to browser CORS rules at all.
- **HTTP/HTTPS mixed content**: not applicable either, for the same reason — every request the
  browser makes is a relative path (`/api/...`) resolved against the HTTPS tunnel origin, never
  a hardcoded `http://localhost:PORT`.

## One real thing to know

The AI document analysis call can legitimately take 60–150 seconds on the free OpenRouter tier.
nginx is configured to wait up to 170 seconds for it, so it will complete — it's just not
instant. If you swap in a different (slower) model, raise `proxy_read_timeout` /
`proxy_send_timeout` in `frontend/Insurance_Management_System_Frontend_V1.0/nginx.conf`
accordingly and rebuild the frontend image.

## Stopping

```bash
docker compose down
```

Add `-v` to also delete the MySQL/MongoDB data volumes (irreversible — only do this if you want
a clean slate).
