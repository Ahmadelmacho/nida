# Nida Sync server

Cloudflare Workers, Durable Objects, and D1 backend for optional cross-device sync.

Live endpoint: `https://nida-sync.buhmeed.com`

## Required secrets

Run these commands inside `sync-server/`:

### Google Sign-In

In Google Cloud Console, open **Google Auth Platform -> Clients -> Create OAuth Client ID (Web application)** and configure:

- Authorized redirect URI: `https://nida-sync.buhmeed.com/auth/google/callback`
- Scopes: `openid`, `email`, and `profile`

Upload the credentials as Cloudflare Worker secrets:

```sh
pnpm exec wrangler secret put GOOGLE_CLIENT_ID
pnpm exec wrangler secret put GOOGLE_CLIENT_SECRET
```

### 6-digit email sign-in codes

Configure either Brevo (free tier: 300 emails/day) or Resend (free tier: 3,000 emails/month):

```sh
pnpm exec wrangler secret put BREVO_API_KEY
```

Or for Resend:

```sh
pnpm exec wrangler secret put RESEND_API_KEY
```

Set `EMAIL_FROM` in `wrangler.toml` to a verified sender address on your domain, then deploy:

```sh
pnpm run deploy
```

Wrangler resolves the target Cloudflare account via `wrangler login` or the `CLOUDFLARE_ACCOUNT_ID` environment variable.

## Local development

Create `sync-server/.dev.vars`:

```dotenv
JWT_SECRET=local-dev-secret-change-me
DEV_MODE=true
```

Apply the local D1 migrations and start Wrangler:

```sh
pnpm run db:migrate:local
pnpm run dev
```

When `DEV_MODE=true` and no email provider key is configured, 6-digit login codes print to the Wrangler terminal.
