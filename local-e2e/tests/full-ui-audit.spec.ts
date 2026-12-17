import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';

const MEMBER_BASE_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';
const ADMIN_BASE_URL = process.env.PLAYWRIGHT_ADMIN_URL || 'http://localhost:5174';

function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value) {
    throw new Error(`${name} environment variable is required`);
  }
  return value;
}

const ADMIN_EMAIL = process.env.E2E_ADMIN_EMAIL || 'admin1@flowcortex.dev';
const ADMIN_PASSWORD = requireEnv('E2E_ADMIN_PASSWORD');
const ADMIN_TOTP_SECRET = requireEnv('E2E_ADMIN_TOTP_SECRET');

const MEMBER_CANDIDATES = [
  {
    email: process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev',
    password: requireEnv('E2E_MEMBER_PASSWORD'),
  },
];

const AUDIT_SCREENSHOT_DIR = path.resolve(__dirname, '../screenshots/audit');
const MEMBER_STORAGE_PATH = path.resolve(__dirname, '../test-results/member-auth.json');
const ADMIN_STORAGE_PATH = path.resolve(__dirname, '../test-results/admin-auth.json');
const REPORT_PATH = path.resolve(__dirname, '../audit-report.md');

interface AuditFinding {
  screen: string;
  app: 'Member' | 'Admin';
  route: string;
  category: 'JS/Console' | 'API/Network' | 'Layout/UI' | 'i18n/Placeholder' | 'Navigation';
  detail: string;
  screenshot: string;
}

interface ScreenSummary {
  index: number;
  app: 'Member' | 'Admin';
  name: string;
  route: string;
  finalUrl: string;
  status: 'Pass' | 'Có lỗi';
  issueCount: number;
  screenshot: string;
}

function generateTotp(base32Secret: string): string {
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

async function loginMember(context: BrowserContext): Promise<boolean> {
  const page = await context.newPage();
  for (const cred of MEMBER_CANDIDATES) {
    await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
    await page.locator('#login-email').fill(cred.email);
    await page.locator('#login-password').fill(cred.password);
    await page.locator('button[type="submit"]').click();

    const redirected = await page
      .waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 8000 })
      .then(() => true)
      .catch(() => false);

    if (redirected) {
      await context.storageState({ path: MEMBER_STORAGE_PATH });
      await page.close();
      return true;
    }
  }
  await page.close();
  return false;
}

async function loginAdmin(context: BrowserContext): Promise<boolean> {
  const page = await context.newPage();
  await page.goto(`${ADMIN_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
  await page.locator('#login-email').fill(ADMIN_EMAIL);
  await page.locator('#login-password').fill(ADMIN_PASSWORD);
  await page.locator('button[type="submit"]').click();

  const totpInput = page.locator('#totp-code, input[autocomplete="one-time-code"], input[name="code"]');
  await Promise.race([
    totpInput.first().waitFor({ state: 'visible', timeout: 8000 }).catch(() => {}),
    page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 8000 }).catch(() => {}),
  ]);

  if (await totpInput.first().isVisible().catch(() => false)) {
    const code = generateTotp(ADMIN_TOTP_SECRET);
    await totpInput.first().fill(code);
    const submitBtn = page.locator('button[type="submit"]');
    if (await submitBtn.isVisible().catch(() => false)) {
      await submitBtn.click();
    }
    await page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 8000 }).catch(() => {});
  }

  const loggedIn = !page.url().includes('/login');
  if (loggedIn) {
    await context.storageState({ path: ADMIN_STORAGE_PATH });
  }
  await page.close();
  return loggedIn;
}

async function probeInteractiveElements(page: Page): Promise<void> {
  const tabs = page.locator('[role="tab"]');
  const tabCount = Math.min(await tabs.count(), 4);
  for (let i = 1; i < tabCount; i++) {
    const tab = tabs.nth(i);
    if (await tab.isVisible().catch(() => false)) {
      await tab.click({ timeout: 2000 }).catch(() => {});
      await page.waitForTimeout(300);
    }
  }
  if (tabCount > 1 && (await tabs.first().isVisible().catch(() => false))) {
    await tabs.first().click({ timeout: 2000 }).catch(() => {});
    await page.waitForTimeout(200);
  }

  const dropdowns = page.locator('button[aria-haspopup="menu"], button[aria-haspopup="listbox"]');
  const ddCount = Math.min(await dropdowns.count(), 2);
  for (let i = 0; i < ddCount; i++) {
    const dd = dropdowns.nth(i);
    const label = ((await dd.innerText().catch(() => '')) || (await dd.getAttribute('aria-label')) || '').toLowerCase();
    if (/logout|sign out|đăng xuất|delete|remove|xóa/.test(label)) continue;
    if (await dd.isVisible().catch(() => false)) {
      await dd.click({ timeout: 1500 }).catch(() => {});
      await page.waitForTimeout(200);
      await page.keyboard.press('Escape').catch(() => {});
    }
  }
}

async function auditScreen(
  page: Page,
  opts: {
    index: number;
    app: 'Member' | 'Admin';
    name: string;
    baseUrl: string;
    route: string;
    isPublic?: boolean;
  },
  findings: AuditFinding[],
  summaries: ScreenSummary[],
): Promise<void> {
  const { index, app, name, baseUrl, route, isPublic } = opts;
  const slug = `${String(index).padStart(2, '0')}-${app.toLowerCase()}-${name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '')}`;
  const screenshotName = `${slug}.png`;
  const screenshotPath = path.join(AUDIT_SCREENSHOT_DIR, screenshotName);

  const pageErrors: string[] = [];
  const consoleErrors: string[] = [];
  const apiErrors: string[] = [];

  const onPageError = (err: Error) => pageErrors.push(err.message);
  const onConsole = (msg: { type: () => string; text: () => string }) => {
    if (msg.type() === 'error') {
      const text = msg.text();
      if (isPublic && text.includes('status of 401')) return;
      consoleErrors.push(text);
    }
  };
  const onResponse = (res: { status: () => number; url: () => string; request: () => { method: () => string } }) => {
    const status = res.status();
    if (status >= 400) {
      const url = res.url();
      if (isPublic && status === 401 && url.includes('/api/v1/auth/me')) return;
      apiErrors.push(`${res.request().method()} ${status} ${url}`);
    }
  };

  page.on('pageerror', onPageError);
  page.on('console', onConsole);
  page.on('response', onResponse);

  let finalUrl = `${baseUrl}${route}`;
  try {
    await page.goto(`${baseUrl}${route}`, { waitUntil: 'domcontentloaded', timeout: 15000 });
    await page.waitForTimeout(1200);
    finalUrl = page.url();

    if (!isPublic && finalUrl.includes('/login')) {
      findings.push({
        screen: name,
        app,
        route,
        category: 'Navigation',
        detail: `Bị chuyển hướng về trang /login khi truy cập ${route}`,
        screenshot: screenshotName,
      });
    }

    await probeInteractiveElements(page);

    const domChecks = await page.evaluate(() => {
      const overflowX = document.documentElement.scrollWidth > window.innerWidth;
      const scrollWidth = document.documentElement.scrollWidth;
      const innerWidth = window.innerWidth;

      const brokenImages = Array.from(document.querySelectorAll('img'))
        .filter((img) => {
          const style = window.getComputedStyle(img);
          return style.display !== 'none' && style.visibility !== 'hidden';
        })
        .filter((img) => img.complete && img.naturalWidth === 0)
        .map((img) => img.getAttribute('src') || img.getAttribute('alt') || 'img');

      const obscuredButtons: string[] = [];
      const buttons = Array.from(document.querySelectorAll('button, [role="button"]')).slice(0, 40);
      for (const btn of buttons) {
        const style = window.getComputedStyle(btn);
        const rect = btn.getBoundingClientRect();
        if (
          style.display === 'none' ||
          style.visibility === 'hidden' ||
          rect.width <= 0 ||
          rect.height <= 0 ||
          rect.bottom < 0 ||
          rect.top > window.innerHeight
        ) {
          continue;
        }
        const cx = rect.left + rect.width / 2;
        const cy = rect.top + rect.height / 2;
        if (cx < 0 || cy < 0 || cx > window.innerWidth || cy > window.innerHeight) continue;
        const topEl = document.elementFromPoint(cx, cy);
        if (topEl && topEl !== btn && !btn.contains(topEl) && !topEl.contains(btn)) {
          const label = (btn as HTMLElement).innerText.trim() || btn.getAttribute('aria-label') || 'button';
          obscuredButtons.push(`${label} (covered by ${topEl.tagName.toLowerCase()})`);
        }
      }

      const bodyText = document.body?.innerText || '';
      const rawPlaceholders: string[] = [];
      const rawMatches = bodyText.match(/\b(undefined|NaN)\b|\[object Object\]/g);
      if (rawMatches) {
        rawPlaceholders.push(...Array.from(new Set(rawMatches)));
      }

      const i18nKeyPattern =
        /\b(?:common|auth|workflow|workflows|admin|billing|chat|drive|support|nav|errors|validation|dashboard|assets|entities|runs|settings|users|providers)\.[a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+\b/g;
      const i18nMatches = bodyText.match(i18nKeyPattern);
      if (i18nMatches) {
        rawPlaceholders.push(...Array.from(new Set(i18nMatches)).slice(0, 10));
      }

      return {
        overflowX,
        scrollWidth,
        innerWidth,
        brokenImages,
        obscuredButtons: obscuredButtons.slice(0, 5),
        rawPlaceholders,
      };
    });

    for (const err of pageErrors) {
      findings.push({ screen: name, app, route, category: 'JS/Console', detail: `pageerror: ${err}`, screenshot: screenshotName });
    }
    for (const err of Array.from(new Set(consoleErrors))) {
      findings.push({ screen: name, app, route, category: 'JS/Console', detail: `console.error: ${err}`, screenshot: screenshotName });
    }
    for (const err of Array.from(new Set(apiErrors))) {
      findings.push({ screen: name, app, route, category: 'API/Network', detail: err, screenshot: screenshotName });
    }
    if (domChecks.overflowX) {
      findings.push({
        screen: name,
        app,
        route,
        category: 'Layout/UI',
        detail: `Tràn chiều ngang: scrollWidth (${domChecks.scrollWidth}) > innerWidth (${domChecks.innerWidth})`,
        screenshot: screenshotName,
      });
    }
    if (domChecks.brokenImages.length > 0) {
      findings.push({
        screen: name,
        app,
        route,
        category: 'Layout/UI',
        detail: `Ảnh vỡ (naturalWidth=0): ${domChecks.brokenImages.join(', ')}`,
        screenshot: screenshotName,
      });
    }
    if (domChecks.obscuredButtons.length > 0) {
      findings.push({
        screen: name,
        app,
        route,
        category: 'Layout/UI',
        detail: `Nút bị che khuất: ${domChecks.obscuredButtons.join('; ')}`,
        screenshot: screenshotName,
      });
    }
    if (domChecks.rawPlaceholders.length > 0) {
      findings.push({
        screen: name,
        app,
        route,
        category: 'i18n/Placeholder',
        detail: `Chuỗi thô / i18n chưa dịch: ${domChecks.rawPlaceholders.join(', ')}`,
        screenshot: screenshotName,
      });
    }

    await page.screenshot({ path: screenshotPath, fullPage: true }).catch(() => {});
  } catch (err) {
    findings.push({
      screen: name,
      app,
      route,
      category: 'Navigation',
      detail: `Lỗi điều hướng: ${(err as Error).message}`,
      screenshot: screenshotName,
    });
    await page.screenshot({ path: screenshotPath, fullPage: true }).catch(() => {});
  } finally {
    page.off('pageerror', onPageError);
    page.off('console', onConsole);
    page.off('response', onResponse);
  }

  const issueCount = findings.filter((f) => f.app === app && f.route === route).length;
  summaries.push({
    index,
    app,
    name,
    route,
    finalUrl,
    status: issueCount === 0 ? 'Pass' : 'Có lỗi',
    issueCount,
    screenshot: screenshotName,
  });
}

function writeMarkdownReport(summaries: ScreenSummary[], findings: AuditFinding[]): void {
  const total = summaries.length;
  const passed = summaries.filter((s) => s.status === 'Pass').length;
  const failed = total - passed;

  const lines: string[] = [
    '# Báo cáo kiểm thử UI Crawl & Bug Hunt (Flow-Cortex)',
    '',
    `- **Tổng số màn hình đã quét:** ${total}`,
    `- **Pass:** ${passed}`,
    `- **Có lỗi:** ${failed}`,
    `- **Tổng số lỗi phát hiện:** ${findings.length}`,
    '',
    '## 1. Danh sách màn hình đã kiểm tra',
    '',
    '| # | App | Màn hình | Route | Trạng thái | Số lỗi | Ảnh chụp |',
    '|---|-----|----------|-------|------------|--------|----------|',
  ];

  for (const s of summaries) {
    lines.push(
      `| ${s.index} | ${s.app} | ${s.name} | \`${s.route}\` | ${s.status} | ${s.issueCount} | \`screenshots/audit/${s.screenshot}\` |`,
    );
  }

  lines.push('', '## 2. Chi tiết các lỗi phát hiện', '');
  if (findings.length === 0) {
    lines.push('Không phát hiện lỗi nào trên các màn hình đã quét.');
  } else {
    lines.push('| App | Màn hình | Route | Loại lỗi | Chi tiết | Ảnh chụp |');
    lines.push('|-----|----------|-------|----------|----------|----------|');
    for (const f of findings) {
      const safeDetail = f.detail.replace(/\|/g, '\\|').replace(/\r?\n/g, ' ');
      lines.push(
        `| ${f.app} | ${f.screen} | \`${f.route}\` | ${f.category} | ${safeDetail} | \`screenshots/audit/${f.screenshot}\` |`,
      );
    }
  }

  fs.writeFileSync(REPORT_PATH, `${lines.join('\n')}\n`, 'utf8');
}

test.describe('Flow-Cortex Full UI Audit (Member & Admin)', () => {
  test('crawls all Member App and Admin Console routes and generates audit-report.md', async ({ browser }) => {
    test.setTimeout(300_000);
    fs.mkdirSync(AUDIT_SCREENSHOT_DIR, { recursive: true });
    fs.mkdirSync(path.dirname(MEMBER_STORAGE_PATH), { recursive: true });

    const findings: AuditFinding[] = [];
    const summaries: ScreenSummary[] = [];
    let counter = 1;

    // 1. Member public routes + login
    const memberPublicContext = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const memberPublicPage = await memberPublicContext.newPage();
    const memberPublicRoutes = [
      { name: 'Member Login', route: '/login' },
      { name: 'Member Register', route: '/register' },
      { name: 'Member Forgot Password', route: '/forgot-password' },
      { name: 'Member Legal', route: '/legal' },
    ];
    for (const item of memberPublicRoutes) {
      await auditScreen(
        memberPublicPage,
        { index: counter++, app: 'Member', name: item.name, baseUrl: MEMBER_BASE_URL, route: item.route, isPublic: true },
        findings,
        summaries,
      );
    }
    await memberPublicPage.close();

    const memberLoggedIn = await loginMember(memberPublicContext);
    await memberPublicContext.close();
    expect.soft(memberLoggedIn, 'Member login should succeed').toBeTruthy();

    // 2. Member authenticated routes using storageState
    if (memberLoggedIn) {
      const memberAuthContext = await browser.newContext({
        storageState: MEMBER_STORAGE_PATH,
        viewport: { width: 1280, height: 800 },
      });
      const memberPage = await memberAuthContext.newPage();
      const memberRoutes = [
        { name: 'Home Dashboard', route: '/' },
        { name: 'Workflows List', route: '/workflows' },
        { name: 'Run History', route: '/runs' },
        { name: 'Schedules', route: '/runs/schedules' },
        { name: 'Batches', route: '/runs/batches' },
        { name: 'Assets', route: '/assets' },
        { name: 'Entities', route: '/entities' },
        { name: 'New Entity', route: '/entities/new' },
        { name: 'Explore Marketplace', route: '/explore' },
        { name: 'Check CV', route: '/check-cv' },
        { name: 'Integrations', route: '/integrations' },
        { name: 'Chat', route: '/chat' },
        { name: 'Chat History', route: '/chat/history' },
        { name: 'Chat Memory', route: '/chat/memory' },
        { name: 'Drive', route: '/drive' },
        { name: 'Billing Profiles', route: '/billing/profiles' },
        { name: 'Payment History', route: '/billing/transactions' },
        { name: 'Builder Dashboard', route: '/builder/dashboard' },
        { name: 'Notifications', route: '/notifications' },
        { name: 'Notification Preferences', route: '/notifications/preferences' },
        { name: 'Profile', route: '/profile' },
        { name: 'Docs', route: '/docs' },
        { name: 'Docs API', route: '/docs/api' },
        { name: 'Docs Guides', route: '/docs/guides' },
      ];
      for (const item of memberRoutes) {
        await auditScreen(
          memberPage,
          { index: counter++, app: 'Member', name: item.name, baseUrl: MEMBER_BASE_URL, route: item.route },
          findings,
          summaries,
        );
      }
      await memberAuthContext.close();
    }

    // 3. Admin public route + login (with TOTP)
    const adminPublicContext = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const adminPublicPage = await adminPublicContext.newPage();
    await auditScreen(
      adminPublicPage,
      { index: counter++, app: 'Admin', name: 'Admin Login', baseUrl: ADMIN_BASE_URL, route: '/login', isPublic: true },
      findings,
      summaries,
    );
    await adminPublicPage.close();

    const adminLoggedIn = await loginAdmin(adminPublicContext);
    await adminPublicContext.close();
    expect.soft(adminLoggedIn, 'Admin login (with TOTP) should succeed').toBeTruthy();

    // 4. Admin authenticated routes using storageState
    if (adminLoggedIn) {
      const adminAuthContext = await browser.newContext({
        storageState: ADMIN_STORAGE_PATH,
        viewport: { width: 1280, height: 800 },
      });
      const adminPage = await adminAuthContext.newPage();
      const adminRoutes = [
        { name: 'Admin Dashboard', route: '/dashboard' },
        { name: 'Admin Workflows', route: '/workflows' },
        { name: 'Admin Runs', route: '/runs' },
        { name: 'Workflow Reports', route: '/workflow-reports' },
        { name: 'Users', route: '/users' },
        { name: 'Providers', route: '/providers' },
        { name: 'Model Catalog', route: '/model-catalog' },
        { name: 'SMS Outbox', route: '/sms-outbox' },
        { name: 'Phone Verification', route: '/phone-verification' },
        { name: 'Admin Settings', route: '/settings' },
        { name: 'Feature Switches', route: '/features' },
        { name: 'Media Jobs', route: '/media-jobs' },
        { name: 'Onboarding Sample', route: '/onboarding-sample' },
        { name: 'Admin Accounts', route: '/admin-accounts' },
        { name: 'Roles', route: '/roles' },
        { name: 'New Role', route: '/roles/new' },
        { name: 'Audit Log', route: '/audit' },
        { name: 'Payment Settings', route: '/payment-settings' },
        { name: 'Support Articles', route: '/support/articles' },
        { name: 'Support Groups', route: '/support/groups' },
        { name: 'Support Requests', route: '/support/requests' },
        { name: 'Support Settings', route: '/support/settings' },
        { name: 'Chat Settings', route: '/chat/settings' },
        { name: 'Content Documents', route: '/content/documents' },
        { name: 'Media Library', route: '/content/media' },
        { name: 'Trend Taxonomy', route: '/content/trend-taxonomy' },
      ];
      for (const item of adminRoutes) {
        await auditScreen(
          adminPage,
          { index: counter++, app: 'Admin', name: item.name, baseUrl: ADMIN_BASE_URL, route: item.route },
          findings,
          summaries,
        );
      }
      await adminAuthContext.close();
    }

    writeMarkdownReport(summaries, findings);
    console.log(
      `=== Audit Complete: ${summaries.length} screens scanned, ${findings.length} issues found. Report: ${REPORT_PATH} ===`,
    );
  });
});
