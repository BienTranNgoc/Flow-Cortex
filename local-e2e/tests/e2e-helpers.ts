import crypto from 'node:crypto';
import { expect, type Page } from '@playwright/test';

export const MEMBER_BASE_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';
export const ADMIN_BASE_URL = process.env.PLAYWRIGHT_ADMIN_URL || 'http://localhost:5174';

export function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value) {
    throw new Error(`${name} environment variable is required`);
  }
  return value;
}

export const MEMBER_EMAIL = process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev';
export const ADMIN_EMAIL = process.env.E2E_ADMIN_EMAIL || 'admin1@flowcortex.dev';
const DEFAULT_MEMBER_PASSWORD = process.env.E2E_MEMBER_PASSWORD || 'MemberPass123!';
const DEFAULT_ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD || 'AdminPass123!';
const DEFAULT_ADMIN_TOTP_SECRET = process.env.E2E_ADMIN_TOTP_SECRET || 'JBSWY3DPEHPK3PXP';

export function generateTotp(base32Secret: string): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const cleaned = base32Secret.toUpperCase().replace(/=+$/, '').replace(/\s+/g, '');
  let bits = '';
  for (const ch of cleaned) {
    const val = alphabet.indexOf(ch);
    if (val >= 0) bits += val.toString(2).padStart(5, '0');
  }
  const bytes: number[] = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) {
    bytes.push(Number.parseInt(bits.slice(i, i + 8), 2));
  }
  const key = Buffer.from(bytes);
  const counter = Math.floor(Date.now() / 1000 / 30);
  const msg = Buffer.alloc(8);
  msg.writeUInt32BE(Math.floor(counter / 0x100000000), 0);
  msg.writeUInt32BE(counter >>> 0, 4);
  const hmac = crypto.createHmac('sha1', key).update(msg).digest();
  const offset = hmac[hmac.length - 1] & 0x0f;
  const code =
    (((hmac[offset] & 0x7f) << 24) |
      ((hmac[offset + 1] & 0xff) << 16) |
      ((hmac[offset + 2] & 0xff) << 8) |
      (hmac[offset + 3] & 0xff)) %
    1_000_000;
  return String(code).padStart(6, '0');
}

export async function loginMember(page: Page): Promise<void> {
  const password = DEFAULT_MEMBER_PASSWORD;
  await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
  await page.locator('#login-email').fill(MEMBER_EMAIL);
  await page.locator('#login-password').fill(password);
  await page.locator('button[type="submit"]').click();

  await page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 12000 });
}

let cachedAdminState: Awaited<ReturnType<ReturnType<Page['context']>['storageState']>> | null = null;

export async function loginAdmin(page: Page): Promise<void> {
  if (cachedAdminState) {
    if (cachedAdminState.cookies.length > 0) {
      await page.context().addCookies(cachedAdminState.cookies);
    }
    const adminOrigin = cachedAdminState.origins.find((o) => o.origin === ADMIN_BASE_URL);
    if (adminOrigin && adminOrigin.localStorage.length > 0) {
      await page.goto(`${ADMIN_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
      await page.evaluate((items) => {
        for (const item of items) {
          localStorage.setItem(item.name, item.value);
        }
      }, adminOrigin.localStorage);
    }
    await page.goto(`${ADMIN_BASE_URL}/dashboard`, { waitUntil: 'domcontentloaded' });
    await Promise.race([
      page.locator('nav[aria-label="Admin navigation"], main h1').first().waitFor({ state: 'visible', timeout: 5000 }).catch(() => {}),
      page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 5000 }).catch(() => {}),
    ]);
    if (!page.url().includes('/login')) {
      return;
    }
  }

  const password = DEFAULT_ADMIN_PASSWORD;
  const totpSecret = DEFAULT_ADMIN_TOTP_SECRET;

  await page.goto(`${ADMIN_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
  await page.locator('#login-email').fill(ADMIN_EMAIL);
  await page.locator('#login-password').fill(password);
  await page.locator('button[type="submit"]').click();

  const totpInput = page.locator('#totp-code, input[autocomplete="one-time-code"], input[name="code"]');
  await Promise.race([
    totpInput.first().waitFor({ state: 'visible', timeout: 10000 }).catch(() => {}),
    page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 }).catch(() => {}),
  ]);

  if (await totpInput.first().isVisible().catch(() => false)) {
    const code = generateTotp(totpSecret);
    await totpInput.first().fill(code);
    const submitBtn = page.locator('button[type="submit"]');
    if (await submitBtn.isVisible().catch(() => false)) {
      await submitBtn.click();
    }
    await page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 12000 });
  }

  expect(page.url()).not.toContain('/login');
  cachedAdminState = await page.context().storageState();
}

export interface PageDiagnostics {
  pageErrors: string[];
  serverErrors: string[];
  consoleErrors: string[];
}

export function attachDiagnostics(page: Page): PageDiagnostics {
  const diag: PageDiagnostics = {
    pageErrors: [],
    serverErrors: [],
    consoleErrors: [],
  };
  page.on('pageerror', (err) => diag.pageErrors.push(err.message));
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      diag.consoleErrors.push(msg.text());
    }
  });
  page.on('response', (res) => {
    if (res.status() >= 500) {
      diag.serverErrors.push(`${res.status()} ${res.request().method()} ${res.url()}`);
    }
  });
  return diag;
}
