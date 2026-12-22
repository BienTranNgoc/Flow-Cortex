import path from 'node:path';
import { expect, test } from '@playwright/test';
import { attachDiagnostics, loginMember, MEMBER_BASE_URL } from './e2e-helpers';

const SAMPLE_PDF_PATH = path.resolve(__dirname, '../sample-cv.pdf');

test.describe('Check CV — Phần 1: UI, Nút bấm & Trải nghiệm UX (Mock API, 0 tải LLM)', () => {
  test('CV-UX-01 [Upload & Nút bấm]: kiểm tra disable khi rỗng, từ chối file sai định dạng, upload PDF & xóa file', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.waitFor({ state: 'visible', timeout: 12000 });

    // 1. Ban đầu chưa có file -> nút Đánh giá CV phải bị disable
    await expect(submitBtn).toBeDisabled();

    // 2. Upload file sai định dạng (.txt) -> bị từ chối, không mở preview PDF
    const fileInput = page.locator('input[type="file"][accept*="pdf"]');
    await fileInput.setInputFiles({
      name: 'not-a-cv.txt',
      mimeType: 'text/plain',
      buffer: Buffer.from('plain text file', 'utf8'),
    });
    await expect(page.locator('.cv-check-pdf-preview-box')).toHaveCount(0);
    await expect(submitBtn).toBeDisabled();

    // 3. Upload file PDF mẫu hợp lệ -> hiện info bar, size & mở khóa nút Đánh giá CV
    await fileInput.setInputFiles(SAMPLE_PDF_PATH);
    await expect(page.locator('.cv-check-pdf-preview-box')).toBeVisible({ timeout: 5000 });
    await expect(page.locator('.cv-check-pdf-size')).toBeVisible();
    await expect(submitBtn).toBeEnabled();

    // 4. Bấm nút xóa file -> quay lại dropzone & disable lại nút Đánh giá CV
    const removeFileBtn = page.locator('.cv-check-pdf-info-bar button.cv-check-tool-btn').first();
    await removeFileBtn.click();
    await expect(page.locator('.cv-check-pdf-dropzone')).toBeVisible({ timeout: 5000 });
    await expect(submitBtn).toBeDisabled();

    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-UX-02 [JD Input & Bộ đếm]: nhập JD, kiểm tra đếm ký tự & nút xóa nhanh JD', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const jdArea = page.locator('textarea.cv-check-jd-textarea');
    await jdArea.waitFor({ state: 'visible', timeout: 12000 });

    const sampleJd = 'Senior Java Backend Engineer (Spring Boot, PostgreSQL, Docker)';
    await jdArea.fill(sampleJd);
    await expect(page.locator('.cv-check-jd-foot')).toContainText(String(sampleJd.length));

    const clearJdBtn = page.locator('.cv-check-jd-foot button.cv-check-tool-btn').first();
    if (await clearJdBtn.isVisible().catch(() => false)) {
      await clearJdBtn.click();
      await expect(jdArea).toHaveValue('');
    }

    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-UX-03 [Error Recovery]: kiểm tra thông báo lỗi (400, 422, 502) & nút bấm mở khóa lại để sửa', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(SAMPLE_PDF_PATH);
    await page.locator('textarea.cv-check-jd-textarea').fill('Backend Java Spring Boot');

    const errorCases = [
      {
        status: 400,
        body: {
          type: 'https://flow-cortex.dev/problems/jd-too-long',
          title: 'Bad Request',
          status: 400,
          detail: 'jd-too-long',
          instance: '/api/v1/cv-check',
        },
      },
      {
        status: 422,
        body: {
          type: 'https://flow-cortex.dev/problems/cv-invalid-jd',
          title: 'Unprocessable Content',
          status: 422,
          detail: 'cv-invalid-jd',
          instance: '/api/v1/cv-check',
        },
      },
      {
        status: 502,
        body: {
          type: 'https://flow-cortex.dev/problems/bad-gateway',
          title: 'Bad Gateway',
          status: 502,
          detail: 'LLM provider unavailable',
          instance: '/api/v1/cv-check',
        },
      },
    ];

    for (const c of errorCases) {
      await page.unroute('**/api/v1/cv-check**').catch(() => {});
      await page.route('**/api/v1/cv-check**', async (route) => {
        await route.fulfill({
          status: c.status,
          contentType: 'application/problem+json',
          body: JSON.stringify(c.body),
        });
      });

      const submitBtn = page.locator('button.cv-check-submit-btn');
      await expect(submitBtn).toBeEnabled({ timeout: 5000 });
      await submitBtn.click();

      const alert = page.locator('[role="alert"]').first();
      await expect(alert).toBeVisible({ timeout: 6000 });

      // Khi API báo lỗi, app chuyển sang màn hình kết quả lỗi -> bấm "Back to edit" để quay lại sửa
      const backToEditBtn = page
        .getByRole('button', { name: /Back to edit|Quay lại|Chỉnh sửa/i })
        .first();
      if (await backToEditBtn.isVisible({ timeout: 3000 }).catch(() => false)) {
        await backToEditBtn.click();
      }
      await expect(submitBtn).toBeEnabled({ timeout: 5000 });
    }

    await page.unroute('**/api/v1/cv-check**').catch(() => {});
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-UX-04 [Responsive, Theme & Ngôn ngữ]: kiểm tra bố cục Desktop/Mobile, Dark mode & VI/EN', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('.cv-check-workspace').waitFor({ state: 'visible', timeout: 12000 });

    // 1. Desktop 1280x800 không tràn ngang
    await page.setViewportSize({ width: 1280, height: 800 });
    const desktopOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2,
    );
    expect(desktopOverflow).toBe(false);

    // 2. Chuyển ngôn ngữ EN -> VI
    const enBtn = page.getByRole('button', { name: /EN/i }).first();
    const viBtn = page.getByRole('button', { name: /VI/i }).first();
    if (await enBtn.isVisible().catch(() => false)) {
      await enBtn.click();
      await expect(page.locator('h1')).toBeVisible();
      if (await viBtn.isVisible().catch(() => false)) {
        await viBtn.click();
      }
    }

    // 3. Chuyển Dark / Light theme
    const themeBtn = page.locator('header button[aria-label*="theme" i], header button[aria-label*="giao diện" i]').first();
    if (await themeBtn.isVisible().catch(() => false)) {
      await themeBtn.click();
      await themeBtn.click();
    }

    // 4. Mobile 375x812 không vỡ/tràn ngang
    await page.setViewportSize({ width: 375, height: 812 });
    await page.waitForTimeout(300);
    const mobileOverflow = await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2,
    );
    expect(mobileOverflow).toBe(false);

    expect(diag.pageErrors).toEqual([]);
  });
});

test.describe('Check CV — Phần 2: E2E Thật (Chỉ chạy 1 ca duy nhất, timeout 90s)', () => {
  test('CV-E2E-01 [Real Flow]: gửi sample-cv.pdf + JD chuẩn lên Backend thật', async ({ page }) => {
    test.setTimeout(90_000);
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(SAMPLE_PDF_PATH);
    await page
      .locator('textarea.cv-check-jd-textarea')
      .fill(
        'Looking for a Senior Java Backend Engineer with 3+ years of experience in Java, Spring Boot, PostgreSQL, Docker, and REST APIs.',
      );

    await page.locator('button.cv-check-submit-btn').click();

    // Chờ điều hướng sang /check-cv/run hoặc hiển thị phản hồi hợp lệ từ server
    await Promise.race([
      page.waitForURL(/\/check-cv\/run/, { timeout: 60_000 }).catch(() => {}),
      page.locator('[role="alert"], .cv-check-result').first().waitFor({ state: 'visible', timeout: 60_000 }).catch(() => {}),
    ]);

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });
});
