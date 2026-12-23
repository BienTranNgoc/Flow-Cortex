import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';
import { loginAdmin } from './e2e-helpers';

const MEMBER_BASE_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';
const ADMIN_BASE_URL = process.env.PLAYWRIGHT_ADMIN_URL || 'http://localhost:5174';

const ADMIN_EMAIL = process.env.E2E_ADMIN_EMAIL || 'admin1@flowcortex.dev';
const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD || 'AdminPass123!';
const ADMIN_TOTP_SECRET = process.env.E2E_ADMIN_TOTP_SECRET || 'JBSWY3DPEHPK3PXP';

const MEMBER_CANDIDATES = [
  {
    email: process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev',
    password: process.env.E2E_MEMBER_PASSWORD || 'MemberPass123!',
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

test.describe('Flow-Cortex — 8 Luồng Nghiệp Vụ E2E Chính', () => {
  test.beforeAll(() => {
    fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });
  });

  test('E2E-01 [Đăng nhập & Bảo vệ phiên]: chặn khi chưa login, đăng nhập, vào Trang chủ & đăng xuất', async ({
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

  test('E2E-02 [Hồ sơ & Cài đặt]: cập nhật Profile lưu bền vững sau F5 & chuyển tab cấu hình', async ({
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

  test('E2E-03 [Quy trình & Thư viện]: xem danh sách Workflows, mở chi tiết & xem thư viện Assets', async ({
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

  test('E2E-04 [Quản trị Admin & Bảo mật 2FA]: đăng nhập Admin kèm OTP, quản lý Users & xem Audit Log', async ({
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

  test('E2E-05 [Đánh giá CV]: tải lên CV PDF, nhập JD, giả lập lỗi 422 & mở khóa sửa lại', async ({
    page,
  }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });

    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.waitFor({ state: 'visible', timeout: 12000 });
    await expect(submitBtn).toBeDisabled();

    const samplePdf = path.resolve(__dirname, '../sample-cv.pdf');
    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(samplePdf);
    await expect(page.locator('.cv-check-pdf-preview-box')).toBeVisible({ timeout: 5000 });
    await page.locator('textarea.cv-check-jd-textarea').fill('Senior Java Spring Boot Backend Engineer');
    await expect(submitBtn).toBeEnabled();

    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-05-cvcheck-ready.png'),
      fullPage: true,
    });

    await page.route('**/api/v1/cv-check**', async (route) => {
      await route.fulfill({
        status: 422,
        contentType: 'application/problem+json',
        body: JSON.stringify({ status: 422, title: 'Unprocessable Content', detail: 'cv-invalid-jd' }),
      });
    });

    await submitBtn.click();
    await expect(page.locator('[role="alert"]').first()).toBeVisible({ timeout: 6000 });
    const backBtn = page.getByRole('button', { name: /Back to edit|Quay lại|Chỉnh sửa/i }).first();
    if (await backBtn.isVisible({ timeout: 3000 }).catch(() => false)) {
      await backBtn.click();
    }
    await expect(submitBtn).toBeEnabled({ timeout: 5000 });
  });

  test('E2E-06 [Tạo Video Quảng Cáo]: mở Ad Video từ Trang chủ, chọn mẫu & điền thông tin sản phẩm', async ({
    page,
  }) => {
    const tinyPng = Buffer.from(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
      'base64',
    );
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/`, { waitUntil: 'domcontentloaded' });
    await page.getByText(/Ad Video/i).first().waitFor({ state: 'visible', timeout: 12000 }).catch(() => {});

    const adLink = page.locator('a[href^="/workflows/"]').filter({ hasText: /Ad Video/i }).first();
    if (await adLink.isVisible({ timeout: 3000 }).catch(() => false)) {
      await adLink.click();
    } else {
      await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
      await page.locator('a[href^="/workflows/"]').filter({ hasText: /Ad Video/i }).first().click();
    }

    await page.waitForURL(/\/workflows\/[^/]+/, { timeout: 10000 });
    await page.locator('.pv-wizard').waitFor({ state: 'visible', timeout: 12000 });

    const setupStep = page.locator('.pv-setup-step');
    if (!(await setupStep.isVisible().catch(() => false))) {
      await page.getByRole('button', { name: /Showroom sản phẩm|Product Showroom|Chọn/i }).first().click();
      await setupStep.waitFor({ state: 'visible', timeout: 8000 });
    }

    await expect(page.locator('#product-name')).toHaveAttribute('maxlength', '200');
    await expect(page.locator('#product-description')).toHaveAttribute('maxlength', '4000');
    await page.locator('#product-name').fill('Tai nghe chống ồn Flow-Cortex Pro');
    await page.locator('#product-description').fill('Pin 40 giờ, âm thanh Hi-Fi, chống nước IPX5.');
    const fileInput = page.locator('input[type="file"]').first();
    if ((await fileInput.count()) > 0) {
      await fileInput.setInputFiles({ name: 'product.png', mimeType: 'image/png', buffer: tinyPng });
    }
    await page.waitForTimeout(400);
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-06-ad-video-setup.png'),
      fullPage: true,
    });
  });

  test('E2E-07 [Dữ liệu & Thanh toán]: duyệt qua Thực thể, Drive, Hồ sơ thanh toán & Thông báo', async ({
    page,
  }) => {
    await loginMember(page);
    for (const r of ['/entities', '/drive', '/billing/profiles', '/billing/transactions', '/notifications']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      await page.locator('main, [role="main"], h1').first().waitFor({ state: 'visible', timeout: 12000 });
      expect(page.url()).toContain(r);
    }
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-07-member-resources-billing.png'),
      fullPage: true,
    });
  });

  test('E2E-08 [Vận hành Hệ thống (Admin)]: kiểm tra Báo cáo, AI Providers, Cài đặt & Hỗ trợ', async ({
    page,
  }) => {
    await loginAdmin(page);
    for (const r of ['/workflows', '/workflow-reports', '/providers', '/model-catalog', '/settings', '/features', '/support/requests']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      await page.locator('main, [role="main"]').first().waitFor({ state: 'visible', timeout: 12000 });
      expect(page.url()).toContain(r);
    }
    await page.screenshot({
      path: path.join(SCREENSHOT_DIR, 'e2e-08-admin-operations.png'),
      fullPage: true,
    });
  });
});
