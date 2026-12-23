import path from 'node:path';
import { expect, test } from '@playwright/test';
import { ADMIN_BASE_URL, MEMBER_BASE_URL, loginAdmin, loginMember } from './e2e-helpers';

const SAMPLE_CV = path.resolve(__dirname, '../sample-cv.pdf');

// ============================================================================
// NHÓM CHÍNH — NGƯỜI DÙNG, PHÂN QUYỀN ADMIN & QUY TRÌNH (LOCAL UI DEMO)
// ============================================================================
test.describe('Nhóm Chính — Người dùng, Phân quyền Admin & Quy trình', () => {
  test('TC-C-01 [Đăng nhập Trang chủ]: nhập tài khoản Member hợp lệ và vào Trang chủ', async ({ page }) => {
    await loginMember(page);
    expect(page.url()).not.toContain('/login');
  });

  test('TC-C-02 [Đăng xuất & Chặn quay lại]: đăng xuất xong mở lại /workflows bị đẩy về trang Đăng nhập', async ({ page }) => {
    await loginMember(page);
    await page.evaluate(async () => {
      await fetch('/api/v1/auth/logout', { method: 'POST' });
      localStorage.clear();
      sessionStorage.clear();
    });
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL(/\/login/, { timeout: 10000 });
  });

  test('TC-C-03 [Các trang Xác thực công khai]: mở trang Đăng nhập, Đăng ký và Quên mật khẩu', async ({ page }) => {
    for (const r of ['/login', '/register', '/forgot-password']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-C-05 [Hồ sơ cá nhân & F5]: mở trang Hồ sơ cá nhân và nhấn F5 vẫn giữ nguyên phiên', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/profile`, { waitUntil: 'domcontentloaded' });
    await page.reload({ waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/profile');
  });

  test('TC-C-12 [Chặn vào trang nội bộ chưa đăng nhập]: mở /workflows khi chưa login tự chuyển về /login', async ({ page }) => {
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    await page.waitForURL(/\/login/, { timeout: 10000 });
  });

  test('TC-C-07 [Đăng nhập Admin 2FA (TOTP)]: tự sinh mã OTP 6 số đăng nhập vào Admin Dashboard', async ({ page }) => {
    await loginAdmin(page);
    await page.goto(`${ADMIN_BASE_URL}/dashboard`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/dashboard');
    await page.goto(`${ADMIN_BASE_URL}/admin-accounts`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/admin-accounts');
  });

  test('TC-C-20 [Quản lý Người dùng & Vai trò]: mở danh sách Users, Roles và form tạo mới Role trên Admin', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/users', '/roles', '/roles/new']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-C-21 [Nhật ký kiểm toán Audit Log]: mở trang Nhật ký thao tác quản trị trên Admin', async ({ page }) => {
    await loginAdmin(page);
    await page.goto(`${ADMIN_BASE_URL}/audit`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/audit');
  });

  test('TC-C-08 [Danh sách Quy trình]: mở trang Quy trình và thử gõ từ khóa tìm kiếm', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/workflows`, { waitUntil: 'domcontentloaded' });
    const search = page.locator('input[type="search"], input[placeholder*="Tìm"], input[placeholder*="Search"]').first();
    if (await search.isVisible({ timeout: 3000 }).catch(() => false)) {
      await search.fill('CV');
      await page.waitForTimeout(300);
      await search.fill('');
    }
    expect(page.url()).toContain('/workflows');
  });

  test('TC-C-10 [Lịch sử chạy, Lịch hẹn & Hàng loạt]: mở trang Runs, Schedules và Batches phía Member', async ({ page }) => {
    await loginMember(page);
    for (const r of ['/runs', '/runs/schedules', '/runs/batches']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-C-34 [Quản trị Quy trình & Báo cáo]: mở Workflows, Runs và Báo cáo Quy trình phía Admin', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/workflows', '/runs', '/workflow-reports']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });
});

// ============================================================================
// NHÓM PHỤ — AI CHECK CV, MEDIA, TÀI NGUYÊN & THANH TOÁN (LOCAL UI DEMO)
// ============================================================================
test.describe('Nhóm Phụ — AI Check CV, Media, Tài nguyên & Thanh toán', () => {
  test('TC-P-01 [Kiểm tra CV — Tải PDF & Nhập JD]: tải lên sample-cv.pdf, nhập và xóa thử JD (0 tốn AI)', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });
    const fileInput = page.locator('input[type="file"]').first();
    await fileInput.waitFor({ state: 'attached', timeout: 10000 });
    await fileInput.setInputFiles(SAMPLE_CV);
    const ta = page.locator('textarea').first();
    await ta.waitFor({ state: 'visible', timeout: 10000 });
    await ta.fill('Java Spring Boot Backend Engineer');
    await ta.fill('');
  });

  test('TC-P-03 [Kho lưu trữ Drive]: mở trang Drive hiển thị danh sách thư mục và tệp', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/drive`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/drive');
  });

  test('TC-P-05 [Quản lý Thực thể]: mở danh sách Thực thể và giao diện Tạo mới Thực thể', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/entities`, { waitUntil: 'domcontentloaded' });
    await page.goto(`${MEMBER_BASE_URL}/entities/new`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/entities/new');
  });

  test('TC-P-07 [Hồ sơ Thanh toán & Lịch sử giao dịch]: mở trang Billing Profiles và Payment History', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/billing/profiles`, { waitUntil: 'domcontentloaded' });
    await page.goto(`${MEMBER_BASE_URL}/billing/transactions`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/billing/transactions');
  });

  test('TC-P-08 [Khám phá & Tích hợp]: mở chợ mẫu Khám phá và trang Tích hợp kết nối', async ({ page }) => {
    await loginMember(page);
    for (const r of ['/explore', '/integrations']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-P-30 [Cài đặt Thanh toán Admin]: mở màn hình cấu hình cổng thanh toán phía Admin', async ({ page }) => {
    await loginAdmin(page);
    await page.goto(`${ADMIN_BASE_URL}/payment-settings`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/payment-settings');
  });
});

// ============================================================================
// NHÓM CÒN LẠI — THÔNG BÁO, CHAT, TÀI LIỆU & HỖ TRỢ QUẢN TRỊ (LOCAL UI DEMO)
// ============================================================================
test.describe('Nhóm Còn lại — Thông báo, Chat, Tài liệu & Hỗ trợ Quản trị', () => {
  test('TC-L-02 [Thông báo & Cài đặt nhận tin]: mở danh sách Thông báo và tùy chọn nhận thông báo', async ({ page }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/notifications`, { waitUntil: 'domcontentloaded' });
    await page.goto(`${MEMBER_BASE_URL}/notifications/preferences`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/notifications/preferences');
  });

  test('TC-L-03 [AI Chat & Bộ nhớ]: mở trang AI Chat, Lịch sử, Bộ nhớ phía Member và Cài đặt Chat phía Admin', async ({ page }) => {
    await loginMember(page);
    for (const r of ['/chat', '/chat/history', '/chat/memory']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
    await loginAdmin(page);
    await page.goto(`${ADMIN_BASE_URL}/chat/settings`, { waitUntil: 'domcontentloaded' });
    expect(page.url()).toContain('/chat/settings');
  });

  test('TC-L-04 [Tài liệu & Quản lý nội dung]: mở Tài liệu hướng dẫn Member và Thư viện nội dung Admin', async ({ page }) => {
    await loginMember(page);
    for (const r of ['/docs', '/docs/api', '/docs/guides']) {
      await page.goto(`${MEMBER_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
    await loginAdmin(page);
    for (const r of ['/content/documents', '/content/media']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-L-05 [Trung tâm Hỗ trợ Admin]: mở Bài viết, Nhóm, Yêu cầu và Cài đặt Hỗ trợ trên Admin', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/support/articles', '/support/groups', '/support/requests', '/support/settings']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-L-06 [Cấu hình AI & Danh mục Admin]: mở Providers, Model Catalog, Media Jobs & Trend Taxonomy', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/providers', '/model-catalog', '/media-jobs', '/onboarding-sample', '/content/trend-taxonomy']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-L-07 [Hộp thư SMS & Xác thực SĐT Admin]: mở SMS Outbox và Phone Verification trên Admin', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/sms-outbox', '/phone-verification']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });

  test('TC-L-08 [Cài đặt hệ thống & Cờ tính năng Admin]: mở Settings và Feature Switches trên Admin', async ({ page }) => {
    await loginAdmin(page);
    for (const r of ['/settings', '/features']) {
      await page.goto(`${ADMIN_BASE_URL}${r}`, { waitUntil: 'domcontentloaded' });
      expect(page.url()).toContain(r);
    }
  });
});
