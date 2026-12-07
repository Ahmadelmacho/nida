import type { Env } from './types';

export interface EmailSendResult {
  delivered: boolean;
  devCode?: string;
}

function buildOtpHtml(appName: string, code: string): string {
  const spaced = `${code.slice(0, 3)} ${code.slice(3)}`;
  return `<!doctype html>
<html>
  <body style="margin:0;padding:24px;background:#111110;color:#f3f0e8;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;">
    <div style="max-width:440px;margin:0 auto;background:#181715;border:1px solid #2a2724;border-radius:10px;padding:28px;">
      <p style="margin:0 0 8px;font-size:14px;color:#de9f48;font-weight:600;letter-spacing:0.04em;">${appName} · نداء</p>
      <h1 style="margin:0 0 12px;font-size:20px;color:#f3f0e8;font-weight:600;">Your sign-in code</h1>
      <p style="margin:0 0 20px;font-size:14px;color:#b3ada1;line-height:1.5;">
        Enter this 6-digit code in ${appName} to sign in and sync your prayer tracker and preferences across your devices.
      </p>
      <div style="background:#111110;border:1px solid #3b3733;border-radius:8px;padding:16px;text-align:center;margin:0 0 20px;">
        <span style="font-size:30px;font-weight:700;letter-spacing:0.18em;color:#f3f0e8;font-variant-numeric:tabular-nums;">${spaced}</span>
      </div>
      <p style="margin:0;font-size:12px;color:#8c867b;line-height:1.5;">
        This code expires in 10 minutes. If you did not request it, you can safely ignore this email.
      </p>
    </div>
  </body>
</html>`;
}

function buildOtpText(appName: string, code: string): string {
  return `Your ${appName} sign-in code is: ${code}\n\nThis code expires in 10 minutes. If you did not request it, you can ignore this email.`;
}

function parseFromHeader(fromHeader: string): { name: string; email: string } {
  const match = fromHeader.match(/^(.*)<([^>]+)>$/);
  if (match) {
    return { name: match[1].trim() || 'Nida', email: match[2].trim() };
  }
  return { name: 'Nida', email: fromHeader.trim() };
}

export async function sendOtpEmail(env: Env, toEmail: string, code: string): Promise<EmailSendResult> {
  const appName = env.APP_NAME || 'Nida';
  const from = env.EMAIL_FROM || 'Nida <noreply@nida.app>';
  const subject = `${code} is your ${appName} sign-in code`;
  const html = buildOtpHtml(appName, code);
  const text = buildOtpText(appName, code);

  if (env.RESEND_API_KEY) {
    const response = await fetch('https://api.resend.com/emails', {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${env.RESEND_API_KEY}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify({ from, to: [toEmail], subject, html, text })
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      console.error(`Resend email delivery failed (${response.status}): ${body.slice(0, 300)}`);
      throw new Error('Could not send your sign-in code right now. Please try again in a moment.');
    }
    return { delivered: true };
  }

  if (env.BREVO_API_KEY) {
    const sender = parseFromHeader(from);
    const response = await fetch('https://api.brevo.com/v3/smtp/email', {
      method: 'POST',
      headers: {
        'api-key': env.BREVO_API_KEY,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify({
        sender,
        to: [{ email: toEmail }],
        subject,
        htmlContent: html,
        textContent: text
      })
    });
    if (!response.ok) {
      const body = await response.text().catch(() => '');
      console.error(`Brevo email delivery failed (${response.status}): ${body.slice(0, 300)}`);
      throw new Error('Could not send your sign-in code right now. Please try again in a moment.');
    }
    return { delivered: true };
  }

  if (env.DEV_MODE === 'true') {
    console.log(`[NIDA DEV OTP] ${toEmail} => ${code}`);
    return { delivered: true, devCode: code };
  }

  throw new Error('Email sign-in is not configured on this server yet.');
}
