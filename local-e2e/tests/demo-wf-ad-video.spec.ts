import { expect, test, type Page } from '@playwright/test';
import { ADMIN_BASE_URL, MEMBER_BASE_URL, attachDiagnostics, loginAdmin, loginMember } from './e2e-helpers';

const TINY_PNG_BUFFER = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64',
);

async function openAdVideoWizard(page: Page): Promise<void> {
  await page.goto(`${MEMBER_BASE_URL}/`, { waitUntil: 'domcontentloaded' });
  await page.getByText(/Ad Video/i).first().waitFor({ state: 'visible', timeout: 12000 }).catch(() => {});

  const directLink = page.locator('a[href^="/workflows/"]').filter({ hasText: /Ad Video/i }).first();
  if (await directLink.isVisible({ timeout: 3000 }).catch(() => false)) {
    await directLink.click();
  } else {
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const wfLink = page.locator('a[href^="/workflows/"]').filter({ hasText: /Ad Video/i }).first();
    await wfLink.waitFor({ state: 'visible', timeout: 10000 });
    await wfLink.click();
  }

  await page.waitForURL(/\/workflows\/[^/]+/, { timeout: 10000 });
  await page.locator('.pv-wizard').waitFor({ state: 'visible', timeout: 12000 });
}

async function enterSetupStep(page: Page): Promise<void> {
  const setupStep = page.locator('.pv-setup-step');
  if (await setupStep.isVisible().catch(() => false)) return;
  const chooseBtn = page.getByRole('button', { name: /Showroom sản phẩm|Product Showroom|Chọn/i }).first();
  await chooseBtn.waitFor({ state: 'visible', timeout: 10000 });
  await chooseBtn.click();
  await setupStep.waitFor({ state: 'visible', timeout: 8000 });
}

test.describe('Workflow Tạo Video Quảng Cáo — Ad Video (ADV-01 → ADV-08, 0 tốn AI)', () => {
  test('ADV-01 [Mở Studio Ad Video từ Trang chủ]: tìm card Ad Video giao diện Nodi và mở Wizard', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await expect(page.locator('.pv-wizard')).toBeVisible();
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-02 [Wizard 3 bước & Chọn Template]: chọn Showroom sản phẩm, qua bước 2 và quay lại bước 1', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);
    await expect(page.locator('#product-name')).toBeVisible();

    const backBtn = page.getByRole('button', { name: /Quay lại|Đổi mẫu|Back|Change/i }).first();
    if (await backBtn.isVisible({ timeout: 3000 }).catch(() => false)) {
      await backBtn.click();
      await enterSetupStep(page);
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-03 [Validation bỏ trống trường]: submit rỗng kiểm tra báo lỗi thiếu tên, mô tả và ảnh sản phẩm', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);

    await page.locator('button[type="submit"]').first().click();
    await expect(page.locator('.field-error[role="alert"]').first()).toBeVisible({ timeout: 5000 });
    await expect(page.locator('#product-name')).toHaveAttribute('aria-invalid', 'true');
    await expect(page.locator('#product-description')).toHaveAttribute('aria-invalid', 'true');
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-04 [Giá trị biên (BVA) độ dài nhập liệu]: kiểm tra maxlength 200/4000 và nhập hợp lệ xóa báo lỗi', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);

    await expect(page.locator('#product-name')).toHaveAttribute('maxlength', '200');
    await expect(page.locator('#product-description')).toHaveAttribute('maxlength', '4000');
    await page.locator('#product-name').fill('Tai nghe chống ồn Pro Max');
    await page.locator('#product-description').fill('Âm thanh Hi-Fi, pin 40 giờ, chống nước IPX5.');
    await expect(page.locator('#product-name')).not.toHaveAttribute('aria-invalid', 'true');
    await expect(page.locator('#product-description')).not.toHaveAttribute('aria-invalid', 'true');
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-05 [Upload ảnh sản phẩm & Chặn file sai]: thử file .txt (chặn) và tải lên ảnh .png hợp lệ', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);

    const fileInput = page.locator('#product-images');
    const pickedNames = page.locator('.pv-image-tile-name');
    await fileInput.setInputFiles({ name: 'invalid.txt', mimeType: 'text/plain', buffer: Buffer.from('text') });
    await expect(page.locator('.app-toast--error')).toContainText('invalid.txt');
    await expect(pickedNames).toHaveCount(0);
    await fileInput.setInputFiles({ name: 'product.png', mimeType: 'image/png', buffer: TINY_PNG_BUFFER });
    await expect(pickedNames).toHaveText(['product.png']);
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-06 [Bảng quyết định (Decision Table) Audio & Duyệt]: chuyển đổi radio Audio/Voice/Auto-approve', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);

    const radioGroups = page.locator('.pv-segmented[role="radiogroup"]');
    const count = await radioGroups.count();
    for (let i = 0; i < count; i++) {
      const radios = radioGroups.nth(i).locator('button[role="radio"]');
      if ((await radios.count()) >= 2) {
        await radios.nth(1).click();
        await expect(radios.nth(1)).toHaveClass(/pv-tab--active/);
        await radios.nth(0).click();
        await expect(radios.nth(0)).toHaveClass(/pv-tab--active/);
      }
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-07 [Giả lập lỗi 402 (thiếu credit) & 503]: mock lỗi kiểm tra thông báo và mở khóa nút bấm', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await openAdVideoWizard(page);
    await enterSetupStep(page);

    await page.locator('#product-name').fill('Loa Bluetooth Mini');
    await page.locator('#product-description').fill('Thiết kế nhỏ gọn, bass trầm mạnh mẽ.');
    await page.locator('#product-images').setInputFiles({ name: 'product.png', mimeType: 'image/png', buffer: TINY_PNG_BUFFER });

    // Both calls are mocked: a real input check or run would call a paid AI provider.
    await page.route('**/api/v1/ad-videos/input-checks', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ status: 'clear', issues: [] }) }),
    );
    const mockedStatuses: number[] = [];
    let status = 402;
    await page.route('**/api/v1/ad-videos/runs', async (route) => {
      mockedStatuses.push(status);
      await route.fulfill({
        status,
        contentType: 'application/problem+json',
        body: JSON.stringify({ status, title: status === 402 ? 'Insufficient Credits' : 'Service Unavailable', detail: `mock-${status}` }),
      });
    });

    const submitBtn = page.locator('button[type="submit"]').first();
    for (status of [402, 503]) {
      await submitBtn.click();
      await expect.poll(() => mockedStatuses.at(-1), { timeout: 15000 }).toBe(status);
      await expect(page.locator('.pv-form [role="alert"]').first()).toBeVisible({ timeout: 6000 });
      await expect(submitBtn).toBeEnabled({ timeout: 5000 });
    }
    expect(mockedStatuses).toEqual([402, 503]);
    expect(diag.pageErrors).toEqual([]);
  });

  test('ADV-08 [Mobile & Quản trị Media Jobs (Admin)]: kiểm tra Ad Video Mobile 390x844 và /media-jobs Admin', async ({ page }) => {
    await loginMember(page);
    await page.setViewportSize({ width: 390, height: 844 });
    await openAdVideoWizard(page);
    await page.waitForTimeout(400);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 8);
    expect(overflow).toBeFalsy();

    await page.setViewportSize({ width: 1280, height: 800 });
    await loginAdmin(page);
    await page.goto(`${ADMIN_BASE_URL}/media-jobs`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/media-jobs');
  });
});
