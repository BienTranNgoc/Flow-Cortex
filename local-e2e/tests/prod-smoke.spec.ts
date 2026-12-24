import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';

const PROD_BASE_URL = process.env.PROD_BASE_URL || '';
const PROD_EMAIL = process.env.PROD_EMAIL || 'member1@flowcortex.dev';
const PROD_PASSWORD = process.env.PROD_PASSWORD || '';
const SAMPLE_CV = path.resolve(__dirname, '../sample-cv.pdf');

// `npm test` runs every spec, so production is reached only when its address is given.
test.skip(!PROD_BASE_URL, 'Truyền PROD_BASE_URL="https://..." để chạy smoke test trên Production');

async function loginProdMember(page: Page): Promise<void> {
  test.skip(!PROD_PASSWORD, 'Truyền $env:PROD_PASSWORD="..." để chạy các ca cần đăng nhập Production');
  await page.goto(`${PROD_BASE_URL}/login`, { waitUntil: 'domcontentloaded', timeout: 20000 });
  await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
  await page.locator('#login-email').fill(PROD_EMAIL);
  await page.locator('#login-password').fill(PROD_PASSWORD);
  await page.locator('button[type="submit"]').click();
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 15000 });
}

test.describe('Smoke Production UI — Nhóm 1: Truy cập & Xác thực tài khoản', () => {
  test('SMK-02 [Trang Đăng nhập HTTPS]: mở trang đăng nhập qua HTTPS, hiển thị đầy đủ ô nhập & nút bấm', async ({ page }) => {
    await page.goto(`${PROD_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    expect(page.url().startsWith('https://')).toBeTruthy();
    await expect(page.locator('#login-email')).toBeVisible();
    await expect(page.locator('#login-password')).toBeVisible();
    await expect(page.locator('button[type="submit"]')).toBeVisible();
  });

  test('SMK-09 [Đăng ký & Quên mật khẩu]: chuyển qua trang Đăng ký và Quên mật khẩu hiển thị đầy đủ', async ({ page }) => {
    await page.goto(`${PROD_BASE_URL}/register`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/register');
    await page.goto(`${PROD_BASE_URL}/forgot-password`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/forgot-password');
  });

  test('SMK-12 [Chặn vào trang nội bộ khi chưa đăng nhập]: mở /workflows chưa login tự đẩy về trang Đăng nhập', async ({ page }) => {
    await page.goto(`${PROD_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL(/\/login/, { timeout: 10000 });
  });

  test('SMK-10 [Đăng nhập thành công]: nhập tài khoản Member và vào được Trang chủ Production', async ({ page }) => {
    await loginProdMember(page);
    expect(page.url()).not.toContain('/login');
  });

  test('SMK-14 [Hồ sơ cá nhân & F5]: mở trang Hồ sơ và nhấn F5 tải lại vẫn giữ phiên đăng nhập', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    await page.reload({ waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/profile');
  });

  test('SMK-18 [Đăng xuất an toàn]: đăng xuất xong thử mở lại /workflows bị chặn về trang Đăng nhập', async ({ page }) => {
    await loginProdMember(page);
    await page.evaluate(async () => {
      await fetch('/api/v1/auth/logout', { method: 'POST' });
      localStorage.clear();
      sessionStorage.clear();
    });
    await page.goto(`${PROD_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL(/\/login/, { timeout: 10000 });
  });
});

test.describe('Smoke Production UI — Nhóm 2: Quy trình, Tài nguyên & Khám phá', () => {
  test('SMK-27 [Danh sách Quy trình]: mở trang Quy trình và thử gõ từ khóa tìm kiếm', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const search = page.locator('input[type="search"], input[placeholder*="Tìm"], input[placeholder*="Search"]').first();
    if (await search.isVisible({ timeout: 3000 }).catch(() => false)) {
      await search.fill('CV');
      await page.waitForTimeout(300);
      await search.fill('');
    }
    expect(page.url()).toContain('/workflows');
  });

  test('SMK-31 [Lịch sử chạy, Lịch hẹn & Chạy hàng loạt]: mở 3 trang Runs, Schedules và Batches', async ({ page }) => {
    await loginProdMember(page);
    for (const r of ['/runs', '/runs/schedules', '/runs/batches']) {
      await page.goto(`${PROD_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('SMK-33 [Thư viện Assets & F5 trực tiếp]: vào trang Assets rồi nhấn F5 tải lại bình thường (hồi quy BUG-01)', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/assets`, { waitUntil: 'domcontentloaded' });
    const reloadRes = await page.reload({ waitUntil: 'domcontentloaded' });
    expect(reloadRes?.status()).toBe(200);
    expect(reloadRes?.headers()['content-type'] || '').toContain('text/html');
  });

  test('SMK-34 [Thực thể & Tạo mới]: mở danh sách Thực thể và form Tạo mới Thực thể', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/entities`, { waitUntil: 'domcontentloaded' });
    await page.goto(`${PROD_BASE_URL}/entities/new`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/entities/new');
  });

  test('SMK-35 [Kho & Khám phá]: mở Lịch sử kết quả trong Kho và chợ mẫu Khám phá', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/assets?tab=history`, { waitUntil: 'domcontentloaded' });
    await page.goto(`${PROD_BASE_URL}/explore`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/explore');
  });
});

test.describe('Smoke Production UI — Nhóm 3: Tính năng AI, Chat, Thanh toán & Mobile', () => {
  test('SMK-36 [Kiểm tra CV — Upload & Nhập JD]: tải lên sample-cv.pdf, nhập và xóa thử JD (0 tốn AI)', async ({ page }) => {
    await loginProdMember(page);
    await page.goto(`${PROD_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const fileInput = page.locator('input[type="file"]').first();
    await fileInput.waitFor({ state: 'attached', timeout: 10000 });
    await fileInput.setInputFiles(SAMPLE_CV);
    const jd = page.locator('textarea').first();
    await jd.waitFor({ state: 'visible', timeout: 10000 });
    await jd.fill('Backend Engineer Java Spring Boot');
    await jd.fill('');
  });

  test('SMK-40 [Tích hợp & AI Chat]: mở trang Tích hợp, AI Chat, Lịch sử Chat và Bộ nhớ', async ({ page }) => {
    await loginProdMember(page);
    for (const r of ['/integrations', '/chat', '/chat/history', '/chat/memory']) {
      await page.goto(`${PROD_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('SMK-42 [Kiểm tra lỗi 429 Realtime khi chuyển trang nhanh]: phát hiện hồi quy BUG-03 trên Production', async ({ page }) => {
    await loginProdMember(page);
    const sse429: string[] = [];
    page.on('response', (r) => {
      if (r.status() === 429 && r.url().includes('realtime/stream')) sse429.push(r.url());
    });
    for (const r of ['/entities', '/check-cv', '/integrations', '/chat']) {
      await page.goto(`${PROD_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      await page.waitForTimeout(500);
    }
    expect(sse429, `Phát hiện lỗi 429 SSE (BUG-03 / XP-88): ${sse429.length} lần`).toEqual([]);
  });

  test('SMK-45 [Thanh toán, Thông báo & Tài liệu]: mở Billing, Thông báo, Tài liệu và Pháp lý', async ({ page }) => {
    await loginProdMember(page);
    for (const r of ['/billing/profiles', '/billing/transactions', '/notifications', '/docs', '/legal']) {
      await page.goto(`${PROD_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('SMK-50 [Hiển thị trên điện thoại 390x844]: kiểm tra trang Quy trình trên Mobile không bị tràn ngang', async ({ page }) => {
    await loginProdMember(page);
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${PROD_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(800);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 4);
    expect(overflow).toBeFalsy();
  });
});
