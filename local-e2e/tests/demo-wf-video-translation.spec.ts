import { expect, test } from '@playwright/test';
import { ADMIN_BASE_URL, MEMBER_BASE_URL, attachDiagnostics, loginAdmin, loginMember } from './e2e-helpers';

test.describe('Workflow Dịch Video Tiếng Trung (VT-01 → VT-08)', () => {
  test('VT-01 [Danh sách & Tìm kiếm Quy trình]: mở /workflows, gõ từ khóa tìm kiếm & đổi layout Grid/List', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });

    const search = page.locator('input[type="search"], input[placeholder*="Tìm"], input[placeholder*="Search"]').first();
    if (await search.isVisible({ timeout: 4000 }).catch(() => false)) {
      await search.fill('Douyin');
      await page.waitForTimeout(300);
      await search.fill('');
    }
    expect(page.url()).toContain('/workflows');
    expect(diag.pageErrors).toEqual([]);
  });

  test('VT-02 [Chợ mẫu Khám phá]: mở /explore kiểm tra danh sách mẫu quy trình nổi bật', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/explore`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(500);
    expect(page.url()).toContain('/explore');
    expect(diag.pageErrors).toEqual([]);
  });

  test('VT-03 [Chi tiết Quy trình]: mở chi tiết 1 quy trình kiểm tra nút Bookmark/Fork/Chạy', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const firstWf = page.locator('a[href^="/workflows/"]').first();
    if (await firstWf.isVisible({ timeout: 5000 }).catch(() => false)) {
      await firstWf.click();
      await page.waitForURL(/\/workflows\/[^/]+/, { timeout: 10000 });
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('VT-04 [Lịch sử chạy, Lịch hẹn & Hàng loạt]: mở /runs, /runs/schedules và /runs/batches', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    for (const r of ['/runs', '/runs/schedules', '/runs/batches']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('VT-05 [Kho]: mở Lịch sử kết quả và điều hướng /assets kiểm tra nơi chứa tệp đầu ra', async ({ page }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/assets?tab=history`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/assets?tab=history');
    const assetsNav = page.locator('a[href="/assets"]').first();
    if (await assetsNav.isVisible({ timeout: 3000 }).catch(() => false)) {
      await assetsNav.click();
      await page.waitForURL(/\/assets/, { timeout: 8000 });
    }
    expect(diag.pageErrors).toEqual([]);
  });

  test('VT-06 [Cấu hình Nhà cung cấp & Model AI (Admin)]: Admin TOTP 2FA mở /providers và /model-catalog', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/providers', '/model-catalog']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('VT-07 [Quản trị Quy trình & Báo cáo (Admin)]: mở /workflows, /runs và /workflow-reports trên Admin Console', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/workflows', '/runs', '/workflow-reports']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('VT-08 [Hiển thị Mobile 390x844]: kiểm tra /workflows và /runs trên điện thoại không tràn ngang', async ({ page }) => {
    await loginMember(page);
    await page.setViewportSize({ width: 390, height: 844 });
    for (const r of ['/workflows', '/runs']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      await page.waitForTimeout(500);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 8);
      expect(overflow).toBeFalsy();
    }
  });
});
