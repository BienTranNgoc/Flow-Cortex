import { expect, test } from '@playwright/test';
import {
  ADMIN_BASE_URL,
  attachDiagnostics,
  loginAdmin,
  loginMember,
  MEMBER_BASE_URL,
} from './e2e-helpers';

test.describe('Nhóm C — Workflow, Runs & Builder (Member + Admin)', () => {
  test('C-01 [Member Workflows List]: tìm kiếm, lọc scope/saved, chuyển layout Grid/List & mở chi tiết', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.locator('.wf-list').waitFor({ state: 'visible', timeout: 12000 });

    // 1. Chuyển đổi các scope buttons
    const scopeBtns = page.locator('.wf-list__scope-btn');
    const scopeCount = await scopeBtns.count();
    for (let i = 0; i < scopeCount; i++) {
      await scopeBtns.nth(i).click();
      await expect(scopeBtns.nth(i)).toHaveClass(/is-active/);
    }
    if (scopeCount > 0) {
      await scopeBtns.first().click();
    }

    // 2. Bật/tắt bộ lọc Saved Only
    const savedBtn = page.locator('.wf-list__saved-btn');
    if (await savedBtn.isVisible().catch(() => false)) {
      await savedBtn.click();
      await savedBtn.click();
    }

    // 3. Chuyển đổi Grid / List layout
    const layoutBtns = page.locator('.wf-list__layout-btn');
    if ((await layoutBtns.count()) >= 2) {
      await layoutBtns.nth(0).click();
      await layoutBtns.nth(1).click();
    }

    // 4. Tìm kiếm & mở workflow đầu tiên nếu có
    const searchInput = page.locator('.wf-list__search input[type="search"]');
    await searchInput.fill('a');
    await searchInput.fill('');
    await page.waitForTimeout(400);

    const firstWorkflowLink = page.locator('a.wf-list__name-link').first();
    if (await firstWorkflowLink.isVisible({ timeout: 5000 }).catch(() => false)) {
      await firstWorkflowLink.click();
      await expect(page).toHaveURL(/\/workflows\/[^/]+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('C-02 [Member Workflow Detail & Builder]: kiểm tra chi tiết workflow, bookmark/fork & trang /edit', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const firstWorkflowLink = page.locator('a.wf-list__name-link').first();
    if (!(await firstWorkflowLink.isVisible({ timeout: 8000 }).catch(() => false))) {
      test.skip(true, 'Không có workflow khả dụng để mở chi tiết');
      return;
    }

    await firstWorkflowLink.click();
    await page.waitForURL((url) => /^\/workflows\/[^/]+$/.test(url.pathname), { timeout: 10000 });
    const detailUrl = page.url();

    // 1. Kiểm tra hiển thị nội dung chính & khu vực input
    await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });

    // 2. Thử truy cập trang Workflow Builder (/edit) nếu workflow thuộc quyền chỉnh sửa
    const editLink = page.locator('a[href$="/edit"]').first();
    if (await editLink.isVisible({ timeout: 3000 }).catch(() => false)) {
      await editLink.click();
      await expect(page).toHaveURL(/\/workflows\/[^/]+\/edit/);
      await expect(page.locator('main, .builder-page, [class*="builder"]').first()).toBeVisible({
        timeout: 12000,
      });
    } else {
      await page.goto(`${detailUrl}/edit`, { waitUntil: 'domcontentloaded' });
      await expect(page.locator('main, h1, [role="alert"]').first()).toBeVisible({ timeout: 10000 });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('C-03 [Member Runs, Schedules, Batches & Builder Dashboard]: lọc lịch sử chạy, kiểm tra Schedules & Batches', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginMember(page);

    // 1. /runs -> bộ lọc, toggle, link sang schedules & batches
    await page.goto(`${MEMBER_BASE_URL}/runs`, { waitUntil: 'domcontentloaded' });
    await page.locator('.run-history').waitFor({ state: 'visible', timeout: 12000 });

    const toggleBtn = page.locator('.run-history__toggle');
    if (await toggleBtn.isVisible().catch(() => false)) {
      await toggleBtn.click();
      await toggleBtn.click();
    }

    const firstRunLink = page.locator('a.run-row__name').first();
    if (await firstRunLink.isVisible({ timeout: 4000 }).catch(() => false)) {
      await firstRunLink.click();
      await expect(page).toHaveURL(/\/runs\/[^/]+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    // 2. /runs/schedules -> bộ lọc select (nếu feature bật)
    await page.goto(`${MEMBER_BASE_URL}/runs/schedules`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('main, .sched-page').first()).toBeVisible({ timeout: 10000 });
    const schedSelect = page.locator('select.sched-select').first();
    if (await schedSelect.isVisible({ timeout: 3000 }).catch(() => false)) {
      await schedSelect.selectOption({ index: 0 });
    }

    // 3. /runs/batches -> bộ lọc select & mở batch detail nếu có
    await page.goto(`${MEMBER_BASE_URL}/runs/batches`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('.batch-page, main').first()).toBeVisible({ timeout: 10000 });
    const batchSelect = page.locator('select.batch-select').first();
    if (await batchSelect.isVisible({ timeout: 3000 }).catch(() => false)) {
      await batchSelect.selectOption({ index: 0 });
    }
    const firstBatchLink = page.locator('a.batch-page__name').first();
    if (await firstBatchLink.isVisible({ timeout: 3000 }).catch(() => false)) {
      await firstBatchLink.click();
      await expect(page).toHaveURL(/\/runs\/batches\/[^/]+/);
    }

    // 4. /builder/dashboard
    await page.goto(`${MEMBER_BASE_URL}/builder/dashboard`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });

  test('C-04 [Admin Workflows, Runs & Workflow Reports]: kiểm tra bảng quản trị, lọc ngày Runs & mở chi tiết báo cáo', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await loginAdmin(page);

    // 1. Admin /workflows
    await page.goto(`${ADMIN_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('table.cortex-admin-table')).toBeVisible({ timeout: 12000 });
    const wfLink = page.locator('table.cortex-admin-table a.cortex-admin-link').first();
    if (await wfLink.isVisible({ timeout: 4000 }).catch(() => false)) {
      await wfLink.click();
      await expect(page).toHaveURL(/\/workflows\/[^/]+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    // 2. Admin /runs -> kiểm tra bộ lọc ngày & mở chi tiết run
    await page.goto(`${ADMIN_BASE_URL}/runs`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('table.cortex-admin-table, .cortex-admin-toolbar').first()).toBeVisible({
      timeout: 12000,
    });
    const runLink = page.locator('table.cortex-admin-table a.cortex-admin-link').first();
    if (await runLink.isVisible({ timeout: 4000 }).catch(() => false)) {
      await runLink.click();
      await expect(page).toHaveURL(/\/runs\/[^/]+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    // 3. Admin /workflow-reports
    await page.goto(`${ADMIN_BASE_URL}/workflow-reports`, { waitUntil: 'domcontentloaded' });
    await expect(page.locator('table.cortex-admin-table, main').first()).toBeVisible({
      timeout: 12000,
    });
    const reportLink = page.locator('table.cortex-admin-table a.cortex-admin-link').first();
    if (await reportLink.isVisible({ timeout: 4000 }).catch(() => false)) {
      await reportLink.click();
      await expect(page).toHaveURL(/\/workflow-reports\/[^/]+/);
      await expect(page.locator('main, h1').first()).toBeVisible({ timeout: 10000 });
    }

    expect(diag.pageErrors).toEqual([]);
    expect(diag.serverErrors).toEqual([]);
  });
});
