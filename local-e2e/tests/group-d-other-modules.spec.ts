import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';
import {
  ADMIN_BASE_URL,
  loginAdmin,
  loginMember,
  MEMBER_BASE_URL,
} from './e2e-helpers';

const SCREENSHOT_DIR = path.resolve(__dirname, '../screenshots/group-d');

interface RouteAuditResult {
  route: string;
  pageErrors: string[];
  httpErrors: string[];
  consoleErrors: string[];
}

async function auditAndCapture(
  page: Page,
  baseUrl: string,
  route: string,
  fileName: string,
): Promise<RouteAuditResult> {
  const result: RouteAuditResult = {
    route,
    pageErrors: [],
    httpErrors: [],
    consoleErrors: [],
  };

  const onPageError = (err: Error) => result.pageErrors.push(err.message);
  const onConsole = (msg: { type: () => string; text: () => string }) => {
    if (msg.type() === 'error') {
      result.consoleErrors.push(msg.text());
    }
  };
  const onResponse = (res: { status: () => number; url: () => string; request: () => { method: () => string } }) => {
    if (res.status() >= 400) {
      result.httpErrors.push(`${res.status()} ${res.request().method()} ${res.url()}`);
    }
  };

  page.on('pageerror', onPageError);
  page.on('console', onConsole);
  page.on('response', onResponse);

  await page.goto(`${baseUrl}${route}`, { waitUntil: 'domcontentloaded' });
  await page.locator('main, h1, table, section, form').first().waitFor({
    state: 'visible',
    timeout: 12000,
  });
  await page.waitForTimeout(900);

  await page.screenshot({
    path: path.join(SCREENSHOT_DIR, fileName),
    fullPage: true,
  });

  page.off('pageerror', onPageError);
  page.off('console', onConsole);
  page.off('response', onResponse);

  return result;
}

function logAuditSummary(app: string, results: RouteAuditResult[]): void {
  for (const r of results) {
    const issues = [
      ...r.pageErrors.map((e) => `PAGE_ERR: ${e}`),
      ...r.httpErrors.map((e) => `HTTP: ${e}`),
      ...r.consoleErrors.filter((c) => !c.includes('data:font/woff2')).map((e) => `CONSOLE: ${e}`),
    ];
    if (issues.length > 0) {
      console.log(`[${app}] ${r.route} -> ${issues.length} issue(s):\n  - ${issues.join('\n  - ')}`);
    } else {
      console.log(`[${app}] ${r.route} -> OK`);
    }
  }
}

test.describe('Nhóm D — Quét & Chụp ảnh toàn bộ màn hình còn lại (Member + Admin)', () => {
  test.beforeAll(() => {
    fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
  });

  test('D-01 [Member - Assets & Entities]: quét, chụp ảnh & kiểm tra validation form tạo Entity', async ({
    page,
  }) => {
    await loginMember(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/assets', 'd01-member-assets.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/entities', 'd02-member-entities.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/entities/new', 'd03-member-entities-new.png'));

    // Kiểm tra validation submit rỗng ở /entities/new
    const submitBtn = page.locator('form button[type="submit"]').first();
    if (await submitBtn.isVisible().catch(() => false)) {
      await submitBtn.click();
      await page.waitForTimeout(400);
      await expect(page).toHaveURL(/\/entities\/new/);
      const invalidCount = await page
        .locator('[aria-invalid="true"], .text-destructive, [role="alert"], input:invalid, textarea:invalid')
        .count();
      expect(invalidCount, 'Empty Entity form should trigger validation feedback').toBeGreaterThan(0);
    }

    logAuditSummary('Member', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });

  test('D-02 [Member - Explore, Check CV & Integrations]: quét, chụp ảnh & kiểm tra tương tác cơ bản', async ({
    page,
  }) => {
    await loginMember(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/explore', 'd04-member-explore.png'));
    await expect(page.locator('main')).toBeVisible();

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/check-cv', 'd05-member-check-cv.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/integrations', 'd06-member-integrations.png'));
    await expect(page.locator('main')).toBeVisible();

    logAuditSummary('Member', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });

  test('D-03 [Member - Chat, History, Memory & Kho]: quét & chụp ảnh các màn hình AI Chat & Kho', async ({
    page,
  }) => {
    await loginMember(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/chat', 'd07-member-chat.png'));
    await expect(page.locator('textarea, input[type="text"], [contenteditable="true"]').first()).toBeVisible();

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/chat/history', 'd08-member-chat-history.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/chat/memory', 'd09-member-chat-memory.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/assets?tab=history', 'd10-member-result-history.png'));
    await expect(page.locator('main')).toBeVisible();

    logAuditSummary('Member', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });

  test('D-04 [Member - Billing, Notifications & Docs]: quét & chụp ảnh Billing, Thông báo & Tài liệu', async ({
    page,
  }) => {
    await loginMember(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/billing/profiles', 'd11-member-billing-profiles.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/billing/transactions', 'd12-member-billing-transactions.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/notifications', 'd13-member-notifications.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/notifications/preferences', 'd14-member-notification-prefs.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/docs', 'd15-member-docs.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/docs/api', 'd16-member-docs-api.png'));
    results.push(await auditAndCapture(page, MEMBER_BASE_URL, '/docs/guides', 'd17-member-docs-guides.png'));

    logAuditSummary('Member', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });

  test('D-05 [Admin - Dashboard, Providers, Model Catalog, Media Jobs, Onboarding & Payment]: quét & chụp ảnh', async ({
    page,
  }) => {
    await loginAdmin(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/dashboard', 'd18-admin-dashboard.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/providers', 'd19-admin-providers.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/model-catalog', 'd20-admin-model-catalog.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/media-jobs', 'd21-admin-media-jobs.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/onboarding-sample', 'd22-admin-onboarding-sample.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/payment-settings', 'd23-admin-payment-settings.png'));

    logAuditSummary('Admin', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });

  test('D-06 [Admin - Support, Chat Settings & Content]: quét & chụp ảnh Support, Chat & Content', async ({
    page,
  }) => {
    await loginAdmin(page);
    const results: RouteAuditResult[] = [];

    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/support/articles', 'd24-admin-support-articles.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/support/groups', 'd25-admin-support-groups.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/support/requests', 'd26-admin-support-requests.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/support/settings', 'd27-admin-support-settings.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/chat/settings', 'd28-admin-chat-settings.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/content/documents', 'd29-admin-content-documents.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/content/media', 'd30-admin-content-media.png'));
    results.push(await auditAndCapture(page, ADMIN_BASE_URL, '/content/trend-taxonomy', 'd31-admin-trend-taxonomy.png'));

    logAuditSummary('Admin', results);
    for (const r of results) {
      expect(r.pageErrors, `Page error on ${r.route}`).toEqual([]);
    }
  });
});
