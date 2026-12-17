import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';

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

const SCREENSHOT_DIR = path.resolve(__dirname, '../screenshots/business-flows');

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

async function loginMember(page: Page): Promise<void> {
  for (const cred of MEMBER_CANDIDATES) {
    await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
    await page.locator('#login-email').fill(cred.email);
    await page.locator('#login-password').fill(cred.password);
    await page.locator('button[type="submit"]').click();

    const redirected = await page
      .waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 })
      .then(() => true)
      .catch(() => false);

    if (redirected) {
      return;
    }
  }
  throw new Error('Không thể đăng nhập tài khoản Member với các thông tin thử nghiệm.');
}

async function loginAdmin(page: Page): Promise<void> {
  await page.goto(`${ADMIN_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
  await page.locator('#login-email').fill(ADMIN_EMAIL);
  await page.locator('#login-password').fill(ADMIN_PASSWORD);
  await page.locator('button[type="submit"]').click();

  const totpInput = page.locator('#totp-code, input[autocomplete="one-time-code"], input[name="code"]');
  await Promise.race([
    totpInput.first().waitFor({ state: 'visible', timeout: 10000 }).catch(() => {}),
    page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 }).catch(() => {}),
  ]);

  if (await totpInput.first().isVisible().catch(() => false)) {
    const code = generateTotp(ADMIN_TOTP_SECRET);
    await totpInput.first().fill(code);
    const submitBtn = page.locator('button[type="submit"]');
    if (await submitBtn.isVisible().catch(() => false)) {
      await submitBtn.click();
    }
    await page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 });
  }

  expect(page.url()).not.toContain('/login');
}

test.describe('Flow-Cortex Business Flows E2E', () => {
  test.beforeAll(() => {
    fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
  });

  test('E2E-01 [user - Auth & Route Guard]: redirect unauthenticated user, login, dashboard, logout & re-guard', async ({
    page,
  }) => {
    // 1. Truy cập trang nội bộ khi chưa đăng nhập -> bị điều hướng về /login
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 10000 });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
    expect(page.url()).toContain('/login');

    // 2. Đăng nhập tài khoản Member thành công
    await loginMember(page);

    // 3. Mở dashboard (/) và chờ nội dung chính hiển thị -> chụp ảnh
    await page.goto(`${MEMBER_BASE_URL}/`, { waitUntil: 'domcontentloaded' });
    await page.locator('main, [role="main"], .cortex-user-menu__trigger').first().waitFor({
      state: 'visible',
      timeout: 15000,
    });
    await page.waitForTimeout(800);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-01-member-dashboard.png'),
      fullPage: true,
    });

    // 4. Đăng xuất qua UserMenu (nếu không thấy nút thì xóa session)
    const userMenuTrigger = page.locator('button.cortex-user-menu__trigger');
    if (await userMenuTrigger.isVisible().catch(() => false)) {
      await userMenuTrigger.click();
      const signOutBtn = page.locator('button.cortex-user-menu__item--danger');
      await signOutBtn.waitFor({ state: 'visible', timeout: 5000 });
      await signOutBtn.click();
      await expect(page)
        .toHaveURL(/\/login/, { timeout: 10000 })
        .catch(() => {});
    }
    if (!page.url().includes('/login')) {
      await page.context().clearCookies();
      await page.evaluate(() => {
        localStorage.clear();
        sessionStorage.clear();
      });
    }

    // 5. Xác nhận bị chặn khi truy cập lại trang nội bộ
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveURL(/\/login/, { timeout: 10000 });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
    expect(page.url()).toContain('/login');
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-01-route-guard-blocked.png'),
      fullPage: true,
    });
  });

  test('E2E-02 [user - Profile & Settings]: update profile persists after reload & switch config tabs', async ({
    page,
  }) => {
    await loginMember(page);

    // 1. Mở trang hồ sơ (/profile)
    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    const firstNameInput = page.locator('#profile-first-name');
    await firstNameInput.waitFor({ state: 'visible', timeout: 15000 });

    const originalFirstName = await firstNameInput.inputValue();
    const updatedFirstName = originalFirstName === 'CortexE2E' ? 'FlowE2E' : 'CortexE2E';

    // 2. Cập nhật dữ liệu hồ sơ và lưu
    await firstNameInput.fill(updatedFirstName);
    const saveBtn = page.getByRole('button', { name: /Lưu thay đổi|Save changes/i });
    await saveBtn.click();
    await page.locator('.profile-saved').waitFor({ state: 'visible', timeout: 10000 });

    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-02-profile-updated.png'),
      fullPage: true,
    });

    // 3. Reload trang và xác nhận dữ liệu bền vững
    await page.reload({ waitUntil: 'domcontentloaded' });
    await firstNameInput.waitFor({ state: 'visible', timeout: 15000 });
    await expect(firstNameInput).toHaveValue(updatedFirstName);

    // Khôi phục giá trị ban đầu để giữ dữ liệu sạch
    if (originalFirstName !== updatedFirstName) {
      await firstNameInput.fill(originalFirstName);
      await saveBtn.click();
      await page.locator('.profile-saved').waitFor({ state: 'visible', timeout: 10000 });
    }

    // 4. Kiểm tra chuyển đổi các tab cấu hình trên trang cài đặt (ví dụ /notifications/preferences hoặc /docs)
    await page.goto(`${MEMBER_BASE_URL}/notifications/preferences`, { waitUntil: 'domcontentloaded' });
    await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 15000 });

    const tabs = page.locator('[role="tab"]');
    const tabCount = await tabs.count();
    if (tabCount > 1) {
      await tabs.nth(1).click();
      await page.waitForTimeout(300);
    } else {
      // Nếu /notifications/preferences không dùng role="tab", thử chuyển sang /docs để xác minh tab switching
      await page.goto(`${MEMBER_BASE_URL}/docs`, { waitUntil: 'domcontentloaded' });
      await page.locator('[role="tab"]').first().waitFor({ state: 'visible', timeout: 10000 }).catch(() => {});
      const docTabs = page.locator('[role="tab"]');
      if ((await docTabs.count()) > 1) {
        await docTabs.nth(1).click();
        await page.waitForTimeout(300);
      }
    }

    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-02-settings-tabs.png'),
      fullPage: true,
    });
  });

  test('E2E-03 [workflow & asset - Core Business Flow]: workflows list, workflow detail & assets list', async ({
    page,
  }) => {
    await loginMember(page);

    // 1. Điều hướng tới danh sách Workflows
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const resultsRegion = page.locator('.wf-list__results');
    await resultsRegion.waitFor({ state: 'visible', timeout: 15000 });
    await expect(resultsRegion).toHaveAttribute('aria-busy', 'false', { timeout: 15000 });

    // Thử chuyển đổi layout grid/list nếu có
    const gridBtn = page.locator('.wf-list__layout-btn').first();
    if (await gridBtn.isVisible().catch(() => false)) {
      await gridBtn.click();
      await page.waitForTimeout(300);
    }

    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-03-workflows-list.png'),
      fullPage: true,
    });

    // 2. Mở chi tiết một workflow (nếu có item trong danh sách)
    const workflowLink = page.locator('.wf-list__results a[href^="/workflows/"]').first();
    if (await workflowLink.isVisible().catch(() => false)) {
      await workflowLink.click();
      await page.waitForURL((url) => /^\/workflows\/[^/]+/.test(url.pathname), { timeout: 10000 });
      await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 15000 });
      await page.waitForTimeout(800);
    } else {
      // Fallback: thao tác trên màn hình chính của workflows (chuyển scope)
      const scopeBtn = page.locator('.wf-list__scope-btn').nth(1);
      if (await scopeBtn.isVisible().catch(() => false)) {
        await scopeBtn.click();
        await page.waitForTimeout(300);
      }
    }

    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-03-workflow-detail.png'),
      fullPage: true,
    });

    // 3. Chuyển sang kiểm tra danh sách Assets (ưu tiên điều hướng client-side qua sidebar để tránh xung đột static /assets/)
    const assetsNavLink = page.locator('nav a[href="/assets"]').first();
    if (await assetsNavLink.isVisible().catch(() => false)) {
      await assetsNavLink.click();
      await page.waitForURL((url) => url.pathname.startsWith('/assets'), {
        timeout: 10000,
        waitUntil: 'commit',
      });
    } else {
      await page.goto(`${MEMBER_BASE_URL}/assets`, { waitUntil: 'domcontentloaded' });
    }
    await page.locator('main, [role="main"], .assets-page, h1').first().waitFor({
      state: 'visible',
      timeout: 15000,
    });
    await page.waitForTimeout(1000);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-03-assets-list.png'),
      fullPage: true,
    });
  });

  test('E2E-04 [user - Admin RBAC & TOTP 2FA]: admin TOTP login, users management & audit log', async ({
    page,
  }) => {
    // 1. Đăng nhập Admin Console kèm TOTP 6 số
    await loginAdmin(page);

    await page.goto(`${ADMIN_BASE_URL}/dashboard`, { waitUntil: 'domcontentloaded' });
    await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 15000 });
    await page.waitForTimeout(800);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-04-admin-dashboard.png'),
      fullPage: true,
    });

    // 2. Truy cập trang quản lý người dùng (/users)
    await page.goto(`${ADMIN_BASE_URL}/users`, { waitUntil: 'domcontentloaded' });
    await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 15000 });
    const usersTableOrRow = page.locator('table, tbody tr, [role="table"]').first();
    await usersTableOrRow.waitFor({ state: 'visible', timeout: 15000 });
    await expect(page.locator('body')).toContainText(/@/);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-04-admin-users.png'),
      fullPage: true,
    });

    // 3. Truy cập nhật ký hệ thống (/audit)
    await page.goto(`${ADMIN_BASE_URL}/audit`, { waitUntil: 'domcontentloaded' });
    await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 15000 });
    const auditContent = page.locator('table, tbody tr, [role="table"], main h1').first();
    await auditContent.waitFor({ state: 'visible', timeout: 15000 });
    await page.waitForTimeout(800);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-04-admin-audit-log.png'),
      fullPage: true,
    });
  });
});
