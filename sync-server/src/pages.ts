const SITE_ORIGIN = 'https://nida-sync.buhmeed.com';
const OG_IMAGE_URL = `${SITE_ORIGIN}/og-image.png`;
const OG_IMAGE_ALT = 'Nida (نداء) calligraphy emblem in gold on dark charcoal';

interface PageMeta {
  title: string;
  description: string;
  canonicalPath: '/' | '/privacy';
  ogTitle?: string;
  ogDescription?: string;
  jsonLd?: Record<string, unknown>;
}

function escapeHtmlAttr(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function pageShell(meta: PageMeta, bodyHtml: string): Response {
  const canonicalUrl = `${SITE_ORIGIN}${meta.canonicalPath}`;
  const ogTitle = meta.ogTitle ?? meta.title;
  const ogDescription = meta.ogDescription ?? meta.description;
  const jsonLdTag = meta.jsonLd
    ? `\n    <script type="application/ld+json">${JSON.stringify(meta.jsonLd).replace(/</g, '\\u003c')}</script>`
    : '';

  const html = `<!doctype html>
<html lang="en">
  <head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width,initial-scale=1" />
    <title>${escapeHtmlAttr(meta.title)}</title>
    <meta name="description" content="${escapeHtmlAttr(meta.description)}" />
    <link rel="canonical" href="${canonicalUrl}" />
    <meta name="theme-color" content="#111110" />
    <meta name="robots" content="index, follow" />
    <link rel="icon" type="image/png" href="/favicon.png" />
    <link rel="apple-touch-icon" href="/apple-touch-icon.png" />
    <meta property="og:type" content="website" />
    <meta property="og:site_name" content="Nida" />
    <meta property="og:title" content="${escapeHtmlAttr(ogTitle)}" />
    <meta property="og:description" content="${escapeHtmlAttr(ogDescription)}" />
    <meta property="og:url" content="${canonicalUrl}" />
    <meta property="og:image" content="${OG_IMAGE_URL}" />
    <meta property="og:image:type" content="image/png" />
    <meta property="og:image:width" content="256" />
    <meta property="og:image:height" content="256" />
    <meta property="og:image:alt" content="${escapeHtmlAttr(OG_IMAGE_ALT)}" />
    <meta name="twitter:card" content="summary" />
    <meta name="twitter:title" content="${escapeHtmlAttr(ogTitle)}" />
    <meta name="twitter:description" content="${escapeHtmlAttr(ogDescription)}" />
    <meta name="twitter:image" content="${OG_IMAGE_URL}" />
    <meta name="twitter:image:alt" content="${escapeHtmlAttr(OG_IMAGE_ALT)}" />${jsonLdTag}
    <style>
      :root{color-scheme:dark;--bg:#111110;--surface:#181715;--line:#2a2724;--ink:#f3f0e8;--ink2:#b3ada1;--ink3:#8c867b;--accent:#de9f48;}
      *{box-sizing:border-box}
      body{margin:0;background:var(--bg);color:var(--ink);font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;line-height:1.65;padding:32px 20px 64px;}
      main{max-width:720px;margin:0 auto;}
      header{display:flex;align-items:center;justify-content:space-between;gap:16px;padding-bottom:20px;border-bottom:1px solid var(--line);margin-bottom:28px;flex-wrap:wrap;}
      .brand{display:inline-flex;align-items:center;gap:10px;font-size:20px;font-weight:700;color:var(--ink);text-decoration:none;letter-spacing:-0.01em;}
      .brand-logo{width:28px;height:28px;border-radius:6px;display:block;flex-shrink:0;}
      .brand .ar{color:var(--accent);margin-left:8px;font-weight:500;}
      nav{display:flex;gap:18px;font-size:14px;}
      nav a{color:var(--ink2);text-decoration:none;}
      nav a:hover{color:var(--accent);}
      h1{font-size:28px;margin:0 0 12px;line-height:1.25;}
      h2{font-size:18px;margin:28px 0 8px;color:var(--ink);}
      p,li{color:var(--ink2);font-size:15px;}
      ul{padding-left:20px;}
      li{margin-bottom:6px;}
      a{color:var(--accent);}
      .card{background:var(--surface);border:1px solid var(--line);border-radius:10px;padding:20px 22px;margin:20px 0;}
      .cta{display:inline-block;padding:10px 16px;border-radius:8px;background:var(--accent);color:#111110;font-weight:600;text-decoration:none;font-size:14px;margin-right:10px;margin-top:8px;}
      .cta-secondary{background:transparent;color:var(--ink);border:1px solid var(--line);}
      pre{background:var(--bg);border:1px solid var(--line);border-radius:8px;padding:12px 14px;overflow-x:auto;font-size:13px;color:var(--ink);margin:14px 0 0;}
      footer{margin-top:44px;padding-top:18px;border-top:1px solid var(--line);font-size:13px;color:var(--ink3);}
    </style>
  </head>
  <body>
    <main>
      <header>
        <a class="brand" href="/"><img class="brand-logo" src="/favicon.png" alt="Nida" width="28" height="28" /><span>Nida<span class="ar">نداء</span></span></a>
        <nav>
          <a href="/">Overview</a>
          <a href="/privacy">Privacy policy</a>
          <a href="https://github.com/Ahmadelmacho/nida" rel="noopener">GitHub</a>
        </nav>
      </header>
      ${bodyHtml}
      <footer>
        Nida is free, open-source software (MIT License). Contact: <a href="mailto:nida@buhmeed.com">nida@buhmeed.com</a>
      </footer>
    </main>
  </body>
</html>`;
  return new Response(html, {
    status: 200,
    headers: {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'public, max-age=300'
    }
  });
}

export function renderHomePage(): Response {
  const title = 'Nida (نداء) | Offline Prayer Times, Adhan & Prayer Tracker Sync';
  const description =
    'Open-source, offline-first Islamic prayer times, Adhan, Qibla compass, and prayer tracker app for Windows and Android with optional cross-device sync. Free, with no ads or analytics.';

  return pageShell(
    {
      title,
      description,
      canonicalPath: '/',
      jsonLd: {
        '@context': 'https://schema.org',
        '@type': 'SoftwareApplication',
        name: 'Nida (نداء)',
        alternateName: 'Nida',
        url: `${SITE_ORIGIN}/`,
        image: OG_IMAGE_URL,
        applicationCategory: 'LifestyleApplication',
        operatingSystem: 'Windows, Android',
        description,
        isAccessibleForFree: true,
        license: 'https://opensource.org/licenses/MIT',
        offers: {
          '@type': 'Offer',
          price: '0',
          priceCurrency: 'USD'
        },
        downloadUrl: 'https://github.com/Ahmadelmacho/nida/releases/latest',
        softwareHelp: 'https://github.com/Ahmadelmacho/nida'
      }
    },
    `<h1>Nida (نداء)</h1>
    <p>An open-source, offline-first Islamic prayer times, Adhan, and prayer tracker app for Windows and Android, with macOS and iOS support planned. Free to use, with no ads and no analytics.</p>
    <div class="card">
      <h2>What Nida includes</h2>
      <ul>
        <li>Offline prayer times and Qibla direction across 12 calculation methods (Umm al-Qura, MWL, ISNA, Egyptian, Karachi, Diyanet, Dubai, Kuwait, Qatar, Singapore, Tehran, and Moonsighting) with Shafi'i and Hanafi Asr.</li>
        <li>A daily and weekly prayer tracker for Fajr, Dhuhr, Asr, Maghrib, and Isha on Windows and Android, including an interactive Android home screen widget.</li>
        <li>Optional real-time sync across devices using Google Sign-In or a 6-digit email code.</li>
      </ul>
      <a class="cta" href="https://github.com/Ahmadelmacho/nida/releases/latest" rel="noopener">Download Nida</a>
      <a class="cta cta-secondary" href="/privacy">Read privacy policy</a>
      <pre><code>irm https://nida-sync.buhmeed.com/install.ps1 | iex</code></pre>
    </div>
    <h2>How Google Sign-In works</h2>
    <p>If you choose <strong>Continue with Google</strong> inside Nida, the app asks only for the basic identity scopes (<code>openid</code>, <code>email</code>, and <code>profile</code>) to identify your account and sync your prayer tracker and preferences across your devices. See the <a href="/privacy">privacy policy</a> for details.</p>`
  );
}

export function renderPrivacyPage(): Response {
  return pageShell(
    {
      title: 'Nida Privacy Policy',
      description:
        'Privacy policy for Nida (نداء) and optional Nida Sync. Offline mode collects no personal data, and optional cloud sync uses Google Sign-In or 6-digit email codes with instant in-app deletion.',
      canonicalPath: '/privacy'
    },
    `<h1>Nida privacy policy</h1>
    <p>Effective date: December 7, 2026</p>
    <p>Nida ("we", "our", or "the app") is a free, open-source Islamic prayer times and prayer tracker app for Windows, Android, and upcoming desktop and mobile platforms. Nida works completely offline without an account, and signing in for Nida Sync is optional.</p>

    <h2>1. Offline mode</h2>
    <p>If you use Nida without signing in, we collect no personal data. Your location, prayer preferences, and prayer tracker history stay on your device.</p>

    <h2>2. Optional account and Nida Sync</h2>
    <p>If you sign in with your email address (using a 6-digit code) or Google Sign-In, we store only what is needed to authenticate you and sync your devices:</p>
    <ul>
      <li>Google or email identity: Google Sign-In asks only for the non-sensitive <code>openid</code>, <code>email</code>, and <code>profile</code> scopes to read your verified email address, display name, and Google user ID. Email sign-in stores your email address.</li>
      <li>Prayer tracker entries: the date, prayer name (Fajr, Dhuhr, Asr, Maghrib, or Isha), status (on time, late, missed, or cleared), and update timestamp.</li>
      <li>Shared app preferences: selected city, coordinates, timezone, prayer calculation method, madhab, high-latitude rule, prayer alert and offset rules, selected built-in voice IDs, theme, time format, and Arabic name display setting.</li>
      <li>Session metadata: device name, platform (Windows or Android), last-seen timestamp, and hashed session tokens so you stay signed in across app restarts.</li>
    </ul>
    <p>Device-only settings, including local audio volume, fade-in duration, custom imported audio files, and Windows startup or tray behavior, stay on your device and are never uploaded.</p>

    <h2>3. How we use your information</h2>
    <ul>
      <li>To sign you in and email 6-digit login codes when you request them.</li>
      <li>To sync your prayer tracker entries and shared preferences in real time across devices where you are signed in.</li>
      <li>To stop abuse using short-lived rate-limit counters.</li>
    </ul>
    <p>Nida has no ads and does not sell or rent personal data. We do not share Google user data with external AI models or data brokers, and we use Google user data only to authenticate and sync your Nida account in compliance with the Google API Services User Data Policy (including the Limited Use requirements).</p>

    <h2>4. Infrastructure providers</h2>
    <ul>
      <li>Cloudflare (Workers, D1, and Durable Objects) hosts authentication and real-time sync storage over HTTPS and WSS connections.</li>
      <li>Brevo delivers 6-digit sign-in emails when you request email sign-in.</li>
    </ul>

    <h2>5. Retention and account deletion</h2>
    <p>Synced data remains on our servers while your account is active. Six-digit login codes expire after 10 minutes, and expired authentication records are cleared daily.</p>
    <p>You can permanently delete your cloud account and all synced data at any time inside Nida under Settings, Account &amp; Sync, then Delete account and cloud data. Deletion immediately removes your user record, active sessions, and all synced prayer tracker and preference data from our servers while keeping your local device files intact. You can also request deletion by emailing <a href="mailto:nida@buhmeed.com">nida@buhmeed.com</a>.</p>

    <h2>6. Contact</h2>
    <p>Questions about this policy or your data? Email <a href="mailto:nida@buhmeed.com">nida@buhmeed.com</a> or open an issue at <a href="https://github.com/Ahmadelmacho/nida" rel="noopener">github.com/Ahmadelmacho/nida</a>.</p>`
  );
}

export function renderRobotsTxt(): Response {
  const body = [
    'User-agent: *',
    'Allow: /',
    'Allow: /privacy',
    'Disallow: /auth/',
    'Disallow: /sync/',
    `Sitemap: ${SITE_ORIGIN}/sitemap.xml`,
    ''
  ].join('\n');

  return new Response(body, {
    status: 200,
    headers: {
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'public, max-age=3600'
    }
  });
}

export function renderSitemapXml(): Response {
  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <url>
    <loc>${SITE_ORIGIN}/</loc>
    <changefreq>monthly</changefreq>
    <priority>1.0</priority>
  </url>
  <url>
    <loc>${SITE_ORIGIN}/privacy</loc>
    <changefreq>monthly</changefreq>
    <priority>0.8</priority>
  </url>
</urlset>
`;

  return new Response(xml, {
    status: 200,
    headers: {
      'Content-Type': 'application/xml; charset=utf-8',
      'Cache-Control': 'public, max-age=3600'
    }
  });
}
