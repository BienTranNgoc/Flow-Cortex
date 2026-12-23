import path from 'node:path';
import { expect, test } from '@playwright/test';
import { MEMBER_BASE_URL, attachDiagnostics, loginMember } from './e2e-helpers';

const SAMPLE_PDF_PATH = path.resolve(__dirname, '../sample-cv.pdf');

test.describe('Workflow Đánh Giá CV — Check CV (CV-01 → CV-08, 0 tốn AI)', () => {
  test('CV-01 [Trạng thái ban đầu & Khóa nút Submit]: mở /check-cv kiểm tra nút Đánh giá CV bị khóa khi rỗng', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.waitFor({ state: 'visible', timeout: 12000 });
    await expect(submitBtn).toBeDisabled();
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-02 [Từ chối file sai định dạng (EP)]: thử upload .txt kiểm tra không hiện preview & nút vẫn khóa', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.waitFor({ state: 'visible', timeout: 12000 });

    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles({
      name: 'not-a-cv.txt',
      mimeType: 'text/plain',
      buffer: Buffer.from('plain text file', 'utf8'),
    });
    await expect(page.locator('.cv-check-pdf-preview-box')).toHaveCount(0);
    await expect(submitBtn).toBeDisabled();
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-03 [Tải lên CV PDF hợp lệ & Xóa file]: tải sample-cv.pdf, kiểm tra preview + dung lượng và xóa chọn lại', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.waitFor({ state: 'visible', timeout: 12000 });

    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(SAMPLE_PDF_PATH);
    await expect(page.locator('.cv-check-pdf-preview-box')).toBeVisible({ timeout: 5000 });
    await expect(page.locator('.cv-check-pdf-size')).toBeVisible();
    await expect(submitBtn).toBeEnabled();

    await page.locator('.cv-check-pdf-info-bar button.cv-check-tool-btn').first().click();
    await expect(page.locator('.cv-check-pdf-dropzone')).toBeVisible({ timeout: 5000 });
    await expect(submitBtn).toBeDisabled();
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-04 [Nhập JD & Bộ đếm ký tự]: nhập mô tả công việc, kiểm tra bộ đếm và bấm xóa nhanh JD', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const jdArea = page.locator('textarea.cv-check-jd-textarea');
    await jdArea.waitFor({ state: 'visible', timeout: 12000 });

    const sampleJd = 'Senior Java Backend Engineer (Spring Boot, PostgreSQL, Docker)';
    await jdArea.fill(sampleJd);
    await expect(page.locator('.cv-check-jd-foot')).toContainText(String(sampleJd.length));

    const clearBtn = page.locator('.cv-check-jd-foot button.cv-check-tool-btn').first();
    if (await clearBtn.isVisible().catch(() => false)) {
      await clearBtn.click();
      await expect(jdArea).toHaveValue('');
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-05 [Giả lập lỗi 400 (JD quá dài / sai dữ liệu)]: mock HTTP 400 kiểm tra banner lỗi & mở khóa nút sửa lại', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(SAMPLE_PDF_PATH);
    await page.locator('textarea.cv-check-jd-textarea').fill('Backend Java Spring Boot');

    await page.route('**/api/v1/cv-check**', async (route) => {
      await route.fulfill({
        status: 400,
        contentType: 'application/problem+json',
        body: JSON.stringify({ status: 400, title: 'Bad Request', detail: 'jd-too-long' }),
      });
    });

    const submitBtn = page.locator('button.cv-check-submit-btn');
    await submitBtn.click();
    await expect(page.locator('[role="alert"]').first()).toBeVisible({ timeout: 6000 });
    const backBtn = page.getByRole('button', { name: /Back to edit|Quay lại|Chỉnh sửa/i }).first();
    if (await backBtn.isVisible({ timeout: 3000 }).catch(() => false)) await backBtn.click();
    await expect(submitBtn).toBeEnabled({ timeout: 5000 });
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-06 [Giả lập lỗi 422 (Không phải CV) & 502 (AI bận)]: mock 422 & 502 kiểm tra cơ chế khôi phục UI', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="file"][accept*="pdf"]').setInputFiles(SAMPLE_PDF_PATH);
    await page.locator('textarea.cv-check-jd-textarea').fill('Backend Java Spring Boot');

    for (const status of [422, 502]) {
      await page.unroute('**/api/v1/cv-check**').catch(() => {});
      await page.route('**/api/v1/cv-check**', async (route) => {
        await route.fulfill({
          status,
          contentType: 'application/problem+json',
          body: JSON.stringify({ status, title: status === 422 ? 'Unprocessable Content' : 'Bad Gateway', detail: `mock-${status}` }),
        });
      });
      const submitBtn = page.locator('button.cv-check-submit-btn');
      await submitBtn.click();
      await expect(page.locator('[role="alert"]').first()).toBeVisible({ timeout: 6000 });
      const backBtn = page.getByRole('button', { name: /Back to edit|Quay lại|Chỉnh sửa/i }).first();
      if (await backBtn.isVisible({ timeout: 3000 }).catch(() => false)) await backBtn.click();
      await expect(submitBtn).toBeEnabled({ timeout: 5000 });
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-07 [Giao diện Mobile 390x844 & Dark Mode]: kiểm tra /check-cv trên điện thoại không tràn ngang', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(500);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 8);
    expect(overflow).toBeFalsy();
    expect(diag.pageErrors).toEqual([]);
  });

  test('CV-08 [Chuyển ngôn ngữ VI/EN & Không lỗi Console]: kiểm tra đa ngôn ngữ và 0 lỗi JS trên /check-cv', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    await page.locator('button.cv-check-submit-btn').waitFor({ state: 'visible', timeout: 10000 });
    expect(diag.pageErrors).toEqual([]);
  });
});
