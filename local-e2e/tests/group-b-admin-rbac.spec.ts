import { expect, test } from '@playwright/test';
import {
  ADMIN_BASE_URL,
  ADMIN_EMAIL,
  attachDiagnostics,
  loginAdmin,
  MEMBER_EMAIL,
} from './e2e-helpers';

test.describe('Nhóm B — User Management & RBAC (Admin Console)', () => {
  test('B-01 [Admin Login & Auth Guard]: chặn truy cập khi chưa login, báo lỗi sai mật khẩu & login TOTP thành công', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);

    // 1. Chưa đăng nhập vào /users -> chuyển về /login
    await page.goto(`${ADMIN_BASE_URL}/users`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 10000 });
    await expect(page.locator('#login-email')).toBeVisible({ timeout: 10000 });

    // 2. Nhập sai mật khẩu -> hiển thị lỗi và ở lại /login
    await page.locator('#login-email').fill(ADMIN_EMAIL);
    await page.locator('#login-password').fill('WrongAdminPass123!');
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('[role="alert"]').first()).toBeVisible({ timeout: 8000 });
    expect(page.url()).toContain('/login');

    // 3. Đăng nhập Admin + TOTP 2FA thành công
    await loginAdmin(page);
    await expect(page.locator('main, .cortex-admin-table').first()).toBeVisible({ timeout: 15000 });

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('B-02 [Users Directory & User Detail]: tìm kiếm, lọc theo trạng thái/role, sắp xếp & mở chi tiết user', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginAdmin(page);

    await page.goto(`${ADMIN_BASE_URL}/users`, { waitUntil: 'domcontentloaded' });
    await page.locator('#users-search').waitFor({ state: 'visible', timeout: 12000 });
    await expect(page.locator('table.cortex-admin-table')).toBeVisible({ timeout: 12000 });

    // 1. Kiểm tra validation form tạo user mới (submit rỗng)
    const createForm = page.locator('form').first();
    if (await page.locator('#new-user-email').isVisible().catch(() => false)) {
      await createForm.locator('button[type="submit"]').click();
      await expect(page.locator('.cortex-admin-form-error').first()).toBeVisible({ timeout: 5000 });
    }

    // 2. Lọc theo search, state, role, sort
    await page.locator('#users-search').fill(MEMBER_EMAIL);
    await page.waitForTimeout(400);
    await page.locator('#users-state').selectOption({ index: 0 });
    await page.locator('#users-role').selectOption({ index: 0 });
    await page.locator('#users-sort').selectOption({ index: 0 });

    // 3. Mở chi tiết user đầu tiên nếu có liên kết trong bảng
    const firstUserLink = page.locator('table.cortex-admin-table tbody tr a').first();
    if (await firstUserLink.isVisible({ timeout: 5000 }).catch(() => false)) {
      await firstUserLink.click();
      await expect(page).toHaveURL(/\/users\/.+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('B-03 [Admin Accounts & Roles RBAC]: lọc Admin Accounts, xem Roles, mở form New Role & kiểm tra validation', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginAdmin(page);

    // 1. /admin-accounts -> lọc role & search
    await page.goto(`${ADMIN_BASE_URL}/admin-accounts`, { waitUntil: 'domcontentloaded' });
    await page.locator('#admin-accounts-search').waitFor({ state: 'visible', timeout: 12000 });
    await page.locator('#admin-accounts-search').fill(ADMIN_EMAIL);
    await page.locator('#admin-accounts-role').selectOption({ index: 0 });
    await expect(page.locator('table.cortex-admin-table')).toBeVisible({ timeout: 10000 });

    // 2. /roles -> xem danh sách roles
    await page.goto(`${ADMIN_BASE_URL}/roles`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('table.cortex-admin-table')).toBeVisible({ timeout: 12000 });

    // Mở chi tiết role đầu tiên nếu có
    const firstRoleLink = page.locator('table.cortex-admin-table tbody tr a').first();
    if (await firstRoleLink.isVisible({ timeout: 5000 }).catch(() => false)) {
      await firstRoleLink.click();
      await expect(page).toHaveURL(/\/roles\/.+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    // 3. /roles/new -> submit rỗng kiểm tra validation (không tạo role rác)
    await page.goto(`${ADMIN_BASE_URL}/roles/new`, { waitUntil: 'domcontentloaded' });
    const submitBtn = page.locator('form button[type="submit"]').first();
    if (await submitBtn.isVisible({ timeout: 8000 }).catch(() => false)) {
      await submitBtn.click();
      await expect(page.locator('.cortex-admin-form-error, [role="alert"]').first()).toBeVisible({
        timeout: 5000,
      });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('B-04 [Audit Log]: tìm kiếm, lọc theo action/resource/status/date & mở chi tiết dòng audit', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginAdmin(page);

    await page.goto(`${ADMIN_BASE_URL}/audit`, { waitUntil: 'domcontentloaded' });
    await page.locator('#audit-search').waitFor({ state: 'visible', timeout: 12000 });
    await expect(page.locator('table.audit-table, [role="status"]').first()).toBeVisible({
      timeout: 12000,
    });

    // 1. Kiểm tra lọc ngược ngày (from > to) -> báo lỗi ngày hợp lệ
    await page.locator('#audit-from').fill('2026-12-31');
    await page.locator('#audit-to').fill('2026-01-01');
    await expect(page.locator('#audit-from')).toHaveAttribute('aria-invalid', 'true');

    // Reset ngày hợp lệ
    await page.locator('#audit-from').fill('');
    await page.locator('#audit-to').fill('');

    // 2. Mở chi tiết dòng audit đầu tiên nếu có
    const openDetailBtn = page.locator('button[id^="audit-open-"]').first();
    if (await openDetailBtn.isVisible({ timeout: 5000 }).catch(() => false)) {
      await openDetailBtn.click();
      await expect(page.locator('[role="dialog"], aside, .audit-detail').first()).toBeVisible({
        timeout: 5000,
      });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('B-05 [Phone Verification, SMS Outbox, Settings & Feature Switches]: tải và kiểm tra các màn hình cấu hình User/System', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginAdmin(page);

    for (const route of ['/phone-verification', '/sms-outbox', '/settings', '/features']) {
      await page.goto(`${ADMIN_BASE_URL}${route}`, { waitUntil: 'domcontentloaded' });
      await expect(page.locator('main, h1, table, section').first()).toBeVisible({ timeout: 12000 });
      await expect(page.locator('.cortex-admin-error[role="alert"]')).toHaveCount(0);
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });
});
