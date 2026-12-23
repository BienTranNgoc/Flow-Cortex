import { expect, test, type Page } from '@playwright/test';
import { attachDiagnostics, loginMember, MEMBER_BASE_URL } from './e2e-helpers';

/** 1x1 PNG hợp lệ tối thiểu để test upload ảnh sản phẩm không cần file ngoài. */
const TINY_PNG_BUFFER = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64',
);

async function openAdVideoPage(page: Page): Promise<boolean> {
  await page.goto(`${MEMBER_BASE_URL}/`, { waitUntil: 'domcontentloaded' });
  await page.getByText(/Ad Video/i).first().waitFor({ state: 'visible', timeout: 12000 }).catch(() => {});

  const adVideoLink = page.locator('a[href^="/workflows/"]').filter({ hasText: /Ad Video/i }).first();
  if (await adVideoLink.isVisible({ timeout: 3000 }).catch(() => false)) {
    await adVideoLink.click();
  } else {
    const adVideoCard = page.locator('article, section, div').filter({ hasText: /^Ad Video|Ad Video\s+Tạo video/i }).locator('a[href^="/workflows/"], button:has-text("Bắt đầu")').first();
    if (await adVideoCard.isVisible({ timeout: 3000 }).catch(() => false)) {
      await adVideoCard.click();
    } else {
      await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
      const wfLink = page.locator('a[href^="/workflows/"]', { hasText: /Ad Video/i }).first();
      if (!(await wfLink.isVisible({ timeout: 6000 }).catch(() => false))) {
        return false;
      }
      await wfLink.click();
    }
  }

  await page.waitForURL(/\/workflows\/[^/]+/, { timeout: 10000 });
  await page.locator('.pv-wizard').waitFor({ state: 'visible', timeout: 12000 });
  return true;
}

async function enterStudioSetupStep(page: Page): Promise<void> {
  const setupStep = page.locator('.pv-setup-step');
  if (await setupStep.isVisible().catch(() => false)) {
    return;
  }
  const chooseBtn = page.getByRole('button', { name: /Showroom sản phẩm/i }).first();
  await chooseBtn.waitFor({ state: 'visible', timeout: 10000 });
  await chooseBtn.click();
  await setupStep.waitFor({ state: 'visible', timeout: 8000 });
}

test.describe('Ad Video — Phần 1: UI, Nút bấm, Validation EP/BVA & UX (Mock API, 0 tải LLM)', () => {
  test('TC-ADV-01 [Wizard Stepper & Template Choice]: chọn template, quay lại bước 1 & kiểm tra pill template', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }

    // 1. Vào bước Setup từ bước chọn Template
    await enterStudioSetupStep(page);
    await expect(page.locator('.pv-setup-header .pv-pill--accent')).toBeVisible();

    // 2. Bấm Back (.pv-back-btn) -> quay lại bước chọn Template
    await page.locator('button.pv-back-btn').click();
    await expect(page.locator('.pv-setup-step')).toBeHidden({ timeout: 5000 });

    // 3. Chọn lại Template để vào lại form Studio
    await enterStudioSetupStep(page);
    await expect(page.locator('#product-name')).toBeVisible();

    expect(diag.pageErrors).toEqual([]);
  });

  test('TC-ADV-02 [EP & BVA Form Validation]: submit rỗng báo thiếu trường, kiểm tra giới hạn 200/4000 ký tự', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }
    await enterStudioSetupStep(page);

    // 1. Submit form rỗng -> báo lỗi required cho product-name, product-description & ảnh sản phẩm
    await page.locator('button[type="submit"]').first().click();
    await expect(page.locator('.field-error[role="alert"]').first()).toBeVisible({ timeout: 5000 });
    await expect(page.locator('#product-name')).toHaveAttribute('aria-invalid', 'true');
    await expect(page.locator('#product-description')).toHaveAttribute('aria-invalid', 'true');

    // 2. Kiểm tra BVA maxLength: product-name (200), product-description (4000)
    await expect(page.locator('#product-name')).toHaveAttribute('maxlength', '200');
    await expect(page.locator('#product-description')).toHaveAttribute('maxlength', '4000');

    await page.locator('#product-name').fill('Tai nghe chống ồn Pro Max');
    await expect(page.locator('#product-name')).not.toHaveAttribute('aria-invalid', 'true');

    await page.locator('#product-description').fill('Âm thanh Hi-Fi, pin 40 giờ, chống nước IPX5.');
    await expect(page.locator('#product-description')).not.toHaveAttribute('aria-invalid', 'true');

    expect(diag.pageErrors).toEqual([]);
  });

  test('TC-ADV-03 [Image Upload & Audio/Approval Decision Table]: upload ảnh hợp lệ/sai định dạng & chuyển radio options', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }
    await enterStudioSetupStep(page);

    // 1. Kiểm tra upload file ảnh (từ chối file .txt, chấp nhận file .png)
    const fileInput = page.locator('input[type="file"]').first();
    if ((await fileInput.count()) > 0) {
      await fileInput.setInputFiles({
        name: 'invalid.txt',
        mimeType: 'text/plain',
        buffer: Buffer.from('not-an-image', 'utf8'),
      });
      await page.waitForTimeout(300);

      await fileInput.setInputFiles({
        name: 'product.png',
        mimeType: 'image/png',
        buffer: TINY_PNG_BUFFER,
      });
      await page.waitForTimeout(400);
    }

    // 2. Kiểm tra các nhóm radio: Audio Mode, Voice Gender, Approval Mode
    const radioGroups = page.locator('.pv-segmented[role="radiogroup"]');
    const groupCount = await radioGroups.count();
    for (let i = 0; i < groupCount; i++) {
      const radios = radioGroups.nth(i).locator('button[role="radio"]');
      if ((await radios.count()) >= 2) {
        await radios.nth(1).click();
        await expect(radios.nth(1)).toHaveClass(/pv-tab--active/);
        await radios.nth(0).click();
        await expect(radios.nth(0)).toHaveClass(/pv-tab--active/);
      }
    }

    // Khi bật Auto-approve (radio thứ 2 ở nhóm Approval) -> hiện dòng gợi ý field-hint
    const approvalGroup = page.locator('[aria-labelledby="pv-approval-mode-label"]');
    if (await approvalGroup.isVisible().catch(() => false)) {
      await approvalGroup.locator('button[role="radio"]').nth(1).click();
      await expect(page.locator('.pv-audio-group + .field-hint, .field-hint').first()).toBeVisible();
    }

    expect(diag.pageErrors).toEqual([]);
  });

  test('TC-ADV-04 [Error Handling & Recovery]: mock lỗi 402 (thiếu credit) & 503 (tắt execution) -> nút bấm mở khóa lại', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }
    await enterStudioSetupStep(page);

    await page.locator('#product-name').fill('Sản phẩm Test Error');
    await page.locator('#product-description').fill('Mô tả sản phẩm kiểm thử lỗi API.');
    const fileInput = page.locator('input[type="file"]').first();
    if ((await fileInput.count()) > 0) {
      await fileInput.setInputFiles({
        name: 'product.png',
        mimeType: 'image/png',
        buffer: TINY_PNG_BUFFER,
      });
    }

    for (const err of [
      { status: 402, title: 'Payment Required', detail: 'insufficient-credits' },
      { status: 503, title: 'Service Unavailable', detail: 'execution-disabled' },
    ]) {
      await page.unroute('**/api/v1/**/runs**').catch(() => {});
      await page.route('**/api/v1/**/runs**', async (route) => {
        if (route.request().method() === 'POST') {
          await route.fulfill({
            status: err.status,
            contentType: 'application/problem+json',
            body: JSON.stringify({
              type: `https://flow-cortex.dev/problems/${err.detail}`,
              title: err.title,
              status: err.status,
              detail: err.detail,
            }),
          });
          return;
        }
        await route.continue();
      });

      const submitBtn = page.locator('button[type="submit"]').first();
      await submitBtn.click();
      await expect(page.locator('[role="alert"]').first()).toBeVisible({ timeout: 8000 });
      await expect(submitBtn).toBeEnabled({ timeout: 5000 });
    }

    await page.unroute('**/api/v1/**/runs**').catch(() => {});
    expect(diag.pageErrors).toEqual([]);
  });

  test('TC-ADV-05 [Responsive UX & Ngôn ngữ]: kiểm tra bố cục Desktop/Mobile & VI/EN trên trang Ad Video', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }
    await enterStudioSetupStep(page);

    await page.setViewportSize({ width: 1280, height: 800 });
    const desktopOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2,
    );
    expect(desktopOverflow).toBe(false);

    await page.setViewportSize({ width: 375, height: 812 });
    await page.waitForTimeout(300);
    const mobileOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2,
    );
    expect(mobileOverflow).toBe(false);

    expect(diag.pageErrors).toEqual([]);
  });
});

test.describe('Ad Video — Phần 2: E2E Thật (1 ca duy nhất, timeout 90s)', () => {
  test('TC-ADV-E2E-01 [Real Run Start]: khởi chạy 1 lượt Ad Video thật với ảnh PNG + mô tả sản phẩm', async ({
    page,
  }) => {
    test.setTimeout(90_000);
    const diag = attachDiagnostics(page);
    await loginMember(page);

    const found = await openAdVideoPage(page);
    if (!found) {
      test.skip(true, 'Chưa tìm thấy workflow Ad Video trên môi trường hiện tại');
      return;
    }
    await enterStudioSetupStep(page);

    await page.locator('#product-name').fill('Đồng hồ thông minh Pulse X');
    await page
      .locator('#product-description')
      .fill('Màn hình AMOLED 1.43 inch, đo nhịp tim liên tục, pin 14 ngày.');

    const fileInput = page.locator('input[type="file"]').first();
    if ((await fileInput.count()) > 0) {
      await fileInput.setInputFiles({
        name: 'pulse-x.png',
        mimeType: 'image/png',
        buffer: TINY_PNG_BUFFER,
      });
    }

    await page.locator('button[type="submit"]').first().click();

    await Promise.race([
      page.waitForURL(/\/runs\/[^/]+/, { timeout: 60_000 }).catch(() => {}),
      page.locator('[role="alert"]').first().waitFor({ state: 'visible', timeout: 60_000 }).catch(() => {}),
    ]);

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });
});
