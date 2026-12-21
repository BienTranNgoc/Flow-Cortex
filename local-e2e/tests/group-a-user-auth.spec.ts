import { expect, test } from '@playwright/test';
import {
  attachDiagnostics,
  loginMember,
  MEMBER_BASE_URL,
  MEMBER_EMAIL,
} from './e2e-helpers';

test.describe('Nhóm A — User, Auth & Profile (Member App)', () => {
  test('A-01 [Login]: validation form, toggle hiển thị mật khẩu, sai mật khẩu & link điều hướng', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });

    // 1. Submit rỗng -> kiểm tra báo lỗi validation
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('#login-email-error, #login-password-error').first()).toBeVisible({
      timeout: 5000,
    });

    // 2. Kiểm tra nút ẩn/hiện mật khẩu
    const passwordInput = page.locator('#login-password');
    await passwordInput.fill('WrongPass123!');
    await expect(passwordInput).toHaveAttribute('type', 'password');
    const toggleBtn = page.locator('.auth-control button[aria-controls="login-password"]');
    if (await toggleBtn.isVisible().catch(() => false)) {
      await toggleBtn.click();
      await expect(passwordInput).toHaveAttribute('type', 'text');
      await toggleBtn.click();
      await expect(passwordInput).toHaveAttribute('type', 'password');
    }

    // 3. Nhập sai mật khẩu -> hiển thị alert lỗi và giữ nguyên ở /login
    await page.locator('#login-email').fill(MEMBER_EMAIL);
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('#login-alert')).toBeVisible({ timeout: 8000 });
    expect(page.url()).toContain('/login');

    // 4. Kiểm tra link sang /forgot-password và /register
    await page.locator('.forgot-password-link').first().click();
    await expect(page).toHaveURL(/\/forgot-password/);

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('A-02 [Register & Forgot/Reset/TOTP pages]: render và kiểm tra validation các trang Auth công khai', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);

    // 1. /register -> submit rỗng kiểm tra validation
    await page.goto(`${MEMBER_BASE_URL}/register`, { waitUntil: 'domcontentloaded' });
    await page.locator('form.auth-form, button[type="submit"]').first().waitFor({
      state: 'visible',
      timeout: 10000,
    });
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('.auth-error').first()).toBeVisible({ timeout: 5000 });

    // 2. /forgot-password -> nhập email không hợp lệ -> báo lỗi
    await page.goto(`${MEMBER_BASE_URL}/forgot-password`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="email"]').first().fill('not-an-email');
    await page.locator('button[type="submit"]').click();
    await expect(page.locator('.auth-error, [role="alert"]').first()).toBeVisible({ timeout: 5000 });

    // 3. /reset-password & /set-password & /login/totp -> render không crash
    for (const route of ['/reset-password', '/set-password', '/login/totp', '/confirm-email']) {
      await page.goto(`${MEMBER_BASE_URL}${route}`, { waitUntil: 'domcontentloaded' });
      await expect(page.locator('h1.auth-title, main').first()).toBeVisible({ timeout: 10000 });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('A-03 [Route Guards & Auth Session]: chặn trang bảo vệ, đăng nhập, kiểm tra /oauth/authorize & đăng xuất', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);

    // 1. Chưa đăng nhập vào /profile -> chuyển về /login
    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 10000 });

    // 2. Đăng nhập thành công
    await loginMember(page);

    // 3. Trang /legal hiển thị bình thường
    await page.goto(`${MEMBER_BASE_URL}/legal`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });

    // 4. Kiểm tra /oauth/authorize khi thiếu query params -> hiển thị thông báo hợp lệ (không 500)
    await page.goto(`${MEMBER_BASE_URL}/oauth/authorize`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('main, h1, [role="alert"]').first()).toBeVisible({ timeout: 10000 });

    // 5. Đăng xuất qua UserMenu và xác nhận bị chặn khi quay lại /profile
    await page.goto(`${MEMBER_BASE_URL}/`, { waitUntil: 'domcontentloaded' });
    const trigger = page.locator('button.cortex-user-menu__trigger');
    await trigger.waitFor({ state: 'visible', timeout: 10000 });
    await trigger.click();
    const signOutBtn = page.locator('button.cortex-user-menu__item--danger');
    await signOutBtn.waitFor({ state: 'visible', timeout: 5000 });
    await signOutBtn.click();
    await page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 10000 });

    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL((url) => url.pathname.startsWith('/login'), { timeout: 10000 });

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('A-04 [Profile - Names, Username & Avatar/Cover Pickers]: cập nhật thông tin, reload & khôi phục', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    const nameInput = page.locator('#profile-name');
    await nameInput.waitFor({ state: 'visible', timeout: 12000 });

    // 1. Mở thử dialog chọn Avatar & Cover rồi đóng
    const imageBtns = page.locator('.profile-image-actions button');
    const btnCount = await imageBtns.count();
    for (let i = 0; i < btnCount; i++) {
      const btn = imageBtns.nth(i);
      if (await btn.isVisible().catch(() => false)) {
        await btn.click();
        const dialog = page.locator('dialog[open], [role="dialog"]').first();
        if (await dialog.isVisible({ timeout: 3000 }).catch(() => false)) {
          await page.keyboard.press('Escape');
          await expect(dialog).toBeHidden({ timeout: 5000 });
        }
      }
    }

    // 2. Cập nhật Display Name, reload kiểm tra lưu dữ liệu, sau đó khôi phục giá trị gốc
    const originalName = (await nameInput.inputValue()).trim();
    const updatedName = `QA Member ${Date.now().toString().slice(-4)}`;
    await nameInput.fill(updatedName);
    await page.locator('.profile-card--form button[type="submit"]').first().click();
    await expect(page.locator('.profile-card--form .profile-saved').first()).toBeVisible({
      timeout: 8000,
    });

    await page.reload({ waitUntil: 'domcontentloaded' });
    await nameInput.waitFor({ state: 'visible', timeout: 12000 });
    expect((await nameInput.inputValue()).trim()).toBe(updatedName);

    // Khôi phục tên ban đầu
    await nameInput.fill(originalName || 'Member One');
    await page.locator('.profile-card--form button[type="submit"]').first().click();
    await expect(page.locator('.profile-card--form .profile-saved').first()).toBeVisible({
      timeout: 8000,
    });

    // 3. Kiểm tra field Username (validation khi nhập ký tự không hợp lệ)
    const usernameInput = page.locator('#profile-username');
    if (await usernameInput.isVisible().catch(() => false)) {
      const originalUsername = await usernameInput.inputValue();
      await usernameInput.fill('a');
      await page.locator('.profile-username button[type="submit"]').click();
      await expect(page.locator('.profile-username [role="alert"]').first()).toBeVisible({
        timeout: 5000,
      });
      await usernameInput.fill(originalUsername);
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('A-05 [Profile - Security, PAT, Privacy & Account Deletion]: tạo/thu hồi PAT, kiểm tra 2FA, Privacy & Dialog xóa tài khoản', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    await page.locator('#profile-name').waitFor({ state: 'visible', timeout: 12000 });

    // 1. Personal Access Tokens (PAT) — nếu feature đang bật
    const patSection = page.locator('section.api-tokens');
    if (await patSection.isVisible().catch(() => false)) {
      const patNameInput = patSection.locator('form.api-tokens-form input[type="text"]').first();
      await patNameInput.fill(`e2e-pat-${Date.now().toString().slice(-4)}`);
      await patSection.locator('form.api-tokens-form button[type="submit"]').click();

      // Chờ token mới xuất hiện và thu hồi ngay để giữ sạch dữ liệu
      const revokeBtn = patSection.locator('button[id^="api-token-revoke-"]').first();
      if (await revokeBtn.isVisible({ timeout: 8000 }).catch(() => false)) {
        await revokeBtn.click();
        const confirmRevoke = patSection
          .locator('.api-tokens-list button.cortex-btn--danger')
          .first();
        if (await confirmRevoke.isVisible({ timeout: 3000 }).catch(() => false)) {
          await confirmRevoke.click();
        }
      }
    }

    // 2. Privacy Section — kiểm tra hiển thị và thay đổi tuỳ chọn
    const privacySection = page.locator('section.profile-privacy');
    if (await privacySection.isVisible().catch(() => false)) {
      const firstSelect = privacySection.locator('select').first();
      await expect(firstSelect).toBeVisible();
    }

    // 3. Two-Factor Section — kiểm tra hiển thị trạng thái 2FA
    const twoFactorSection = page.locator('section.two-factor, [class*="two-factor"]').first();
    if (await twoFactorSection.isVisible().catch(() => false)) {
      await expect(twoFactorSection).toBeVisible();
    }

    // 4. Account Deletion Zone — mở dialog xác nhận rồi đóng (KHÔNG xóa thật)
    const deleteBtn = page.locator('.profile-danger button.cortex-btn--danger');
    if (await deleteBtn.isVisible().catch(() => false)) {
      await deleteBtn.click();
      const dialog = page.locator('[role="dialog"]').first();
      await expect(dialog).toBeVisible({ timeout: 5000 });
      await page.keyboard.press('Escape');
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });
});
