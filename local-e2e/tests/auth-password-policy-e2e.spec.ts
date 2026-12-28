import { expect, test, type Page, type Route } from '@playwright/test';
import { ADMIN_BASE_URL, attachDiagnostics, MEMBER_BASE_URL } from './e2e-helpers';

const BACKEND_BASE_URL = process.env.E2E_BACKEND_URL || 'http://localhost:8080';

const DEFAULT_FEATURES = {
  emailConfirmation: false,
  phoneVerification: false,
  uploadContentCheck: false,
  runCancellation: false,
  credits: false,
  passwordReset: true,
  supportWidget: false,
  supportAssistant: false,
};

const ADMIN_ME = {
  id: '00000000-0000-0000-0000-000000000001',
  email: 'admin@flowcortex.dev',
  name: 'Platform Admin',
  role: 'ADMIN',
  roleName: 'Admin',
  status: 'ACTIVE',
  hasPassword: true,
  passwordSetupRequired: false,
  permissions: ['user.account.view', 'user.account.create', 'user.account.update'],
  adminDisabled: false,
  phoneVerificationRequired: false,
  accountDeletion: null,
  totp: { enabled: true, required: true, verified: true },
};

function json(status: number, body: unknown, contentType = 'application/json') {
  return {
    status,
    contentType,
    body: JSON.stringify(body),
  };
}

function problem(status: number, body: Record<string, unknown>) {
  return json(status, { status, ...body }, 'application/problem+json');
}

async function setLocale(page: Page, locale: 'en' | 'vi') {
  await page.addInitScript((lang) => {
    window.localStorage.setItem('flow-cortex.locale', lang);
  }, locale);
}

async function stubCommonMemberAuth(page: Page) {
  await page.route('**/api/v1/features', (route) => route.fulfill(json(200, DEFAULT_FEATURES)));
  await page.route('**/api/v1/auth/look', (route) =>
    route.fulfill(json(200, { look: 'default', active: 'default' })),
  );
  await page.route('**/api/v1/auth/refresh', (route) =>
    route.fulfill(problem(401, { detail: 'Unauthenticated' })),
  );
}

async function expectTopRightErrorToast(page: Page, text: string) {
  const toaster = page.locator('[data-sonner-toaster]').first();
  await expect(toaster).toHaveAttribute('data-y-position', 'top');
  await expect(toaster).toHaveAttribute('data-x-position', 'right');
  const toast = page.locator('[data-sonner-toast][data-type="error"]').filter({ hasText: text });
  await expect(toast.first()).toBeVisible({ timeout: 5000 });
}

test.describe('PR1-C23 — Auth Password Policy, Toast & A11y (Mocked UI/E2E)', () => {
  test('Member /register (EN & VI): checklist, Unicode/NFD, length/byte boundaries, ARIA tree & top-right toasts', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await stubCommonMemberAuth(page);

    const registerBodies: unknown[] = [];
    await page.route('**/api/v1/auth/register', async (route) => {
      registerBodies.push(route.request().postDataJSON());
      await route.fulfill(problem(403, { detail: 'Self-registration is not available' }));
    });

    await page.goto(`${MEMBER_BASE_URL}/register`, { waitUntil: 'domcontentloaded' });
    const passwordInput = page.locator('#register-password');
    const confirmInput = page.locator('#register-confirmPassword');
    const checklist = page.locator('#register-password-checklist');

    await expect(passwordInput).toBeVisible();
    // Hidden by default until the visitor focuses the password field or triggers validation.
    await expect(checklist).toHaveCount(0);
    await expect(passwordInput).not.toHaveAttribute('aria-describedby', /register-password-checklist/);
    await expect(confirmInput).not.toHaveAttribute('aria-describedby', /register-password-checklist/);

    await passwordInput.focus();
    await expect(checklist).toBeVisible();
    await expect(checklist).not.toHaveAttribute('aria-live');
    await expect(passwordInput).toHaveAttribute('aria-describedby', 'register-password-checklist');

    // Verify Chromium's real Accessibility Tree exposes screen-reader state for every criterion.
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Password requirements":
        - listitem: /8\\+ chars\\s*, Not yet met/
        - listitem: /Uppercase \\(A–Z\\)\\s*, Not yet met/
        - listitem: /Lowercase \\(a–z\\)\\s*, Not yet met/
        - listitem: /Number \\(0–9\\)\\s*, Not yet met/
        - listitem: /Special char\\s*, Not yet met/
    `);

    // 1. Empty submit -> single summary toast, zero API calls, and hover reveals close button.
    await page.getByRole('button', { name: 'Get started free →' }).click();
    await expectTopRightErrorToast(page, 'Please check the highlighted fields and try again.');
    const summaryToast = page
      .locator('[data-sonner-toast][data-type="error"]')
      .filter({ hasText: 'Please check the highlighted fields and try again.' })
      .first();
    const closeButton = summaryToast.locator('[data-close-button="true"]');
    await expect(closeButton).toHaveCSS('opacity', '0');
    await summaryToast.hover();
    await expect(closeButton).toHaveCSS('opacity', '1');
    await closeButton.click();
    await expect(summaryToast).toHaveCount(0);
    expect(registerBodies).toHaveLength(0);

    // 2. Vietnamese accented letter (NFC & NFD) and space must NOT satisfy the symbol criterion.
    await page.locator('#register-firstName').fill('An');
    await page.locator('#register-lastName').fill('Tran');
    await page.locator('#register-email').fill('an@example.com');

    for (const weak of ['Abcdef1ế', 'Abcdef1ế'.normalize('NFD'), 'Abcdef1 ']) {
      await passwordInput.fill(weak);
      await confirmInput.fill(weak);
      await page.getByRole('button', { name: 'Get started free →' }).click();
      await expect(passwordInput).toHaveAttribute(
        'aria-describedby',
        'register-password-error register-password-checklist',
      );
      await expect(checklist.locator('[data-criterion="special"]')).toHaveAttribute(
        'data-state',
        'invalid',
      );
    }
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Password requirements":
        - listitem: /8\\+ chars\\s*, Met/
        - listitem: /Uppercase \\(A–Z\\)\\s*, Met/
        - listitem: /Lowercase \\(a–z\\)\\s*, Met/
        - listitem: /Number \\(0–9\\)\\s*, Met/
        - listitem: /Special char\\s*, Missing requirement/
    `);
    await expectTopRightErrorToast(
      page,
      'Password must include uppercase, lowercase, a number, and a special character',
    );
    expect(registerBodies).toHaveLength(0);

    // 3. Length vs UTF-8 byte boundary checks: 7 chars (9 bytes), 73 bytes, exact 72 bytes.
    await passwordInput.fill('Ab1!xxế');
    await expect(checklist.locator('[data-criterion="length"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    await passwordInput.fill(`Ab1!${'ế'.repeat(23)}`);
    await expect(checklist.locator('[data-criterion="length"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    await expect(checklist.locator('[data-criterion="length"]')).toContainText('≤ 72 UTF-8 bytes');
    const exact72Bytes = `Ab1!${'ế'.repeat(22)}xy`;
    await passwordInput.fill(exact72Bytes);
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Password requirements":
        - listitem: /8\\+ chars\\s*, Met/
        - listitem: /Uppercase \\(A–Z\\)\\s*, Met/
        - listitem: /Lowercase \\(a–z\\)\\s*, Met/
        - listitem: /Number \\(0–9\\)\\s*, Met/
        - listitem: /Special char\\s*, Met/
    `);

    // Blurring once all 5 criteria pass collapses the checklist cleanly.
    await confirmInput.fill(exact72Bytes);
    await expect(checklist).toHaveCount(0);

    // 4. Valid strong password submits and surfaces server refusal toast.
    await page.getByRole('button', { name: 'Get started free →' }).click();
    expect(registerBodies).toHaveLength(1);
    await expectTopRightErrorToast(page, 'Self-registration is not available');

    // 5. Switch to Vietnamese, focus password again and verify localized checklist & ARIA tree.
    await page.getByRole('button', { name: /^VI/ }).click();
    await passwordInput.focus();
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Yêu cầu mật khẩu":
        - listitem: /8\\+ ký tự\\s*, Đã đạt/
        - listitem: /Chữ hoa \\(A–Z\\)\\s*, Đã đạt/
        - listitem: /Chữ thường \\(a–z\\)\\s*, Đã đạt/
        - listitem: /Số \\(0–9\\)\\s*, Đã đạt/
        - listitem: /Ký tự đặc biệt\\s*, Đã đạt/
    `);

    expect(diag.pageErrors).toEqual([]);
  });

  test('Member /login: summary toast on client error, server 401/423 toast, and legacy weak password allowed', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await stubCommonMemberAuth(page);

    const loginBodies: unknown[] = [];
    let attempt = 0;
    await page.route('**/api/v1/auth/login', async (route) => {
      attempt += 1;
      loginBodies.push(route.request().postDataJSON());
      if (attempt === 1) {
        await route.fulfill(problem(401, { detail: 'Invalid email or password' }));
        return;
      }
      await route.fulfill(
        problem(423, {
          type: 'https://flow-cortex.dev/problems/account-locked',
          detail: 'Account is temporarily locked',
          lockedUntil: '2026-12-27T14:35:00.000Z',
        }),
      );
    });

    await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('button[type="submit"]').click();
    await expectTopRightErrorToast(page, 'Please check the highlighted fields and try again.');

    // Legacy weak password must NOT be blocked client-side on Login.
    await page.locator('#login-email').fill('legacy@example.com');
    await page.locator('#login-password').fill('12345678');
    await page.locator('button[type="submit"]').click();

    await expectTopRightErrorToast(page, 'Invalid email or password');
    expect(loginBodies[0]).toMatchObject({ email: 'legacy@example.com', password: '12345678' });

    await page.locator('button[type="submit"]').click();
    await expect(page.locator('#login-alert')).toBeVisible();
    await expectTopRightErrorToast(page, 'Too many attempts. Try again at');

    expect(diag.pageErrors).toEqual([]);
  });

  test('Member /set-password: checklist, aria-describedby, weak password block & expired token toast', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await stubCommonMemberAuth(page);

    await page.route('**/api/v1/auth/password-link', (route) =>
      route.fulfill(
        json(200, {
          accessToken: 'jwt-setup-link',
          expiresIn: 900,
          passwordSetupRequired: true,
          passwordSetupToken: 'setup-tok-1',
        }),
      ),
    );
    await page.route('**/api/v1/auth/me', (route) =>
      route.fulfill(
        json(200, {
          ...ADMIN_ME,
          role: 'MEMBER',
          roleName: 'Member',
          permissions: [],
          hasPassword: false,
          passwordSetupRequired: true,
          totp: { enabled: false, required: false, verified: false },
        }),
      ),
    );
    const putCalls: unknown[] = [];
    await page.route('**/api/v1/me/password', async (route) => {
      putCalls.push(route.request().postDataJSON());
      await route.fulfill(
        problem(422, { detail: 'Token expired', code: 'PASSWORD_SETUP_TOKEN_INVALID' }),
      );
    });

    await page.goto(`${MEMBER_BASE_URL}/set-password?token=link-1`, {
      waitUntil: 'domcontentloaded',
    });
    const passwordInput = page.locator('#set-password-password');
    const confirmInput = page.locator('#set-password-confirmPassword');
    await expect(passwordInput).toBeVisible();
    await expect(page.locator('#set-password-checklist')).toHaveCount(0);
    await passwordInput.focus();
    await expect(passwordInput).toHaveAttribute('aria-describedby', 'set-password-checklist');
    await expect(confirmInput).not.toHaveAttribute('aria-describedby', /set-password-checklist/);

    await page.locator('#set-password-firstName').fill('Binh');
    await page.locator('#set-password-lastName').fill('Le');
    await passwordInput.fill('Abcdef1ế');
    await confirmInput.fill('Abcdef1ế');
    await page.locator('button[type="submit"]').click();

    await expect(passwordInput).toHaveAttribute(
      'aria-describedby',
      'set-password-password-error set-password-checklist',
    );
    await expectTopRightErrorToast(
      page,
      'Password must include uppercase, lowercase, a number, and a special character',
    );
    expect(putCalls).toHaveLength(0);

    await passwordInput.fill('NewPass1!');
    await confirmInput.fill('NewPass1!');
    await page.locator('button[type="submit"]').click();
    expect(putCalls).toHaveLength(1);
    await expectTopRightErrorToast(page, 'This password setup has expired. Ask for a new link below.');

    expect(diag.pageErrors).toEqual([]);
  });

  test('Member /reset-password: stale server error suppressed after edit, fresh error & expired token still toast', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await stubCommonMemberAuth(page);

    let pendingRoute: Route | null = null;
    let releaseRequest!: () => void;
    let requestArrived!: () => void;
    let arrivedPromise = new Promise<void>((resolve) => {
      requestArrived = resolve;
    });
    let releasePromise = new Promise<void>((resolve) => {
      releaseRequest = resolve;
    });

    const resetGate = () => {
      arrivedPromise = new Promise<void>((resolve) => {
        requestArrived = resolve;
      });
      releasePromise = new Promise<void>((resolve) => {
        releaseRequest = resolve;
      });
    };

    let mode: 'stale-400' | 'fresh-400' | 'expired-422' = 'stale-400';
    await page.route('**/api/v1/auth/reset-password', async (route) => {
      pendingRoute = route;
      requestArrived();
      await releasePromise;
      if (mode === 'expired-422') {
        await route.fulfill(
          problem(422, {
            detail: 'This reset link is no longer valid',
            code: 'RESET_LINK_INVALID',
          }),
        );
        return;
      }
      await route.fulfill(
        problem(400, {
          detail: 'Validation failed',
          errors: { password: 'Password rejected by server' },
        }),
      );
    });

    await page.goto(`${MEMBER_BASE_URL}/reset-password#token=abc`, {
      waitUntil: 'domcontentloaded',
    });
    const passwordInput = page.locator('#reset-password-password');
    const confirmInput = page.locator('#reset-password-confirmPassword');
    await expect(passwordInput).toBeVisible();
    await expect(page.locator('#reset-password-checklist')).toHaveCount(0);
    await passwordInput.focus();
    await expect(passwordInput).toHaveAttribute('aria-describedby', 'reset-password-checklist');
    await expect(confirmInput).not.toHaveAttribute('aria-describedby', /reset-password-checklist/);

    // 1. Stale 400 response after editing -> keep B, no inline error, no focus steal, no toast.
    await passwordInput.fill('OldSecret8!');
    await confirmInput.fill('OldSecret8!');
    await page.locator('button[type="submit"]').click();
    await arrivedPromise;
    expect(pendingRoute).not.toBeNull();

    await passwordInput.fill('EditedPass9!');
    await confirmInput.fill('EditedPass9!');
    await confirmInput.focus();
    releaseRequest();
    await page.waitForTimeout(200);

    await expect(passwordInput).toHaveValue('EditedPass9!');
    await expect(page.locator('#reset-password-password-error')).toHaveCount(0);
    await expect(confirmInput).toBeFocused();
    await expect(page.locator('[data-sonner-toast][data-type="error"]')).toHaveCount(0);

    // 2. Fresh 400 response without editing -> inline error, focus moved, exactly 1 error toast.
    mode = 'fresh-400';
    resetGate();
    await page.locator('button[type="submit"]').click();
    await arrivedPromise;
    releaseRequest();

    await expect(page.locator('#reset-password-password-error')).toHaveText(
      'Password rejected by server',
    );
    await expect(passwordInput).toHaveAttribute(
      'aria-describedby',
      'reset-password-password-error reset-password-checklist',
    );
    await expect(passwordInput).toBeFocused();
    await expectTopRightErrorToast(page, 'Password rejected by server');

    // 3. Expired token 422 still takes priority even if user edits while in flight.
    mode = 'expired-422';
    resetGate();
    await page.locator('button[type="submit"]').click();
    await arrivedPromise;
    await passwordInput.fill('EditedAgain9!');
    releaseRequest();

    await expect(page.getByText('This reset link is no longer valid').first()).toBeVisible();
    await expectTopRightErrorToast(page, 'This reset link is no longer valid');

    expect(diag.pageErrors).toEqual([]);
  });

  test('Member /forgot-password: malformed email and 429 rate-limit both trigger error toast', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await stubCommonMemberAuth(page);

    await page.route('**/api/v1/auth/forgot-password', (route) =>
      route.fulfill(
        problem(429, {
          detail: 'Too many reset requests. Try again later.',
          retryAfterSeconds: 1250,
        }),
      ),
    );

    await page.goto(`${MEMBER_BASE_URL}/forgot-password`, { waitUntil: 'domcontentloaded' });
    const emailInput = page.locator('#reset-request-email');
    await expect(emailInput).toBeVisible();

    await emailInput.fill('not-an-email');
    await page.locator('button[type="submit"]').click();
    await expectTopRightErrorToast(page, 'Enter a valid email address');

    await emailInput.fill('an@example.com');
    await page.locator('button[type="submit"]').click();
    await expectTopRightErrorToast(page, 'Too many reset requests. Try again in 21 minutes.');

    expect(diag.pageErrors).toEqual([]);
  });

  test('Admin /login: summary toast on client errors and 401 server toast without blocking legacy password', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await setLocale(page, 'en');
    await page.route('**/api/v1/auth/refresh', (route) =>
      route.fulfill(problem(401, { detail: 'Unauthenticated' })),
    );

    const loginBodies: unknown[] = [];
    await page.route('**/api/v1/auth/login', async (route) => {
      loginBodies.push(route.request().postDataJSON());
      await route.fulfill(problem(401, { detail: 'Invalid email or password' }));
    });

    await page.goto(`${ADMIN_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('button[type="submit"]').click();
    await expectTopRightErrorToast(page, 'Please check the highlighted fields and try again.');

    await page.locator('#login-email').fill('admin@flowcortex.dev');
    await page.locator('button[type="submit"]').click();
    await expectTopRightErrorToast(page, 'Password is required');

    await page.locator('#login-password').fill('12345678');
    await page.locator('button[type="submit"]').click();
    expect(loginBodies[0]).toMatchObject({ email: 'admin@flowcortex.dev', password: '12345678' });
    await expectTopRightErrorToast(page, 'Invalid email or password');

    expect(diag.pageErrors).toEqual([]);
  });

  test('Admin /users Create User (EN & VI): checklist, ARIA tree, aria-describedby, blocks weak & accepts strong password', async ({
    page,
  }) => {
    const diag = attachDiagnostics(page);
    await page.addInitScript(() => {
      window.localStorage.setItem('flow-cortex.locale', 'en');
      window.localStorage.setItem('flowcortex.auth.token', 'fake-admin-token');
    });

    // Catch-all registered first (Playwright matches routes LIFO) so background Admin shell queries
    // never leak to a live localhost:8080 backend with the fake token and trigger a 401 logout.
    await page.route('**/api/v1/**', (route) => route.fulfill(json(200, {})));
    await page.route('**/api/v1/auth/refresh', (route) =>
      route.fulfill(json(200, { accessToken: 'fake-admin-token', expiresIn: 900 })),
    );
    await page.route('**/api/v1/auth/me', (route) => route.fulfill(json(200, ADMIN_ME)));
    await page.route('**/api/v1/users/stats', (route) =>
      route.fulfill(
        json(200, {
          total: 1,
          active: 1,
          pendingConfirmation: 0,
          locked: 0,
          suspended: 0,
          newLast7Days: 1,
        }),
      ),
    );
    await page.route('**/api/v1/users?*', (route) =>
      route.fulfill(json(200, { items: [], page: 0, size: 20, total: 0 })),
    );
    const createdBodies: unknown[] = [];
    await page.route('**/api/v1/users', async (route) => {
      if (route.request().method() === 'POST') {
        createdBodies.push(route.request().postDataJSON());
        await route.fulfill(
          json(201, {
            id: '00000000-0000-0000-0000-000000000099',
            email: 'n***@flowcortex.dev',
            name: 'N*** U***',
            role: 'MEMBER',
            roleName: 'Member',
            status: 'ACTIVE',
            state: 'active',
            staffTarget: false,
          }),
        );
        return;
      }
      await route.fulfill(json(200, { items: [], page: 0, size: 20, total: 0 }));
    });

    await page.goto(`${ADMIN_BASE_URL}/users`, { waitUntil: 'domcontentloaded' });
    await page.getByRole('button', { name: 'Add user' }).click();

    const passwordInput = page.locator('#new-user-password');
    const checklist = page.locator('#new-user-password-checklist');
    await expect(checklist).toHaveCount(0);
    await passwordInput.focus();
    await expect(passwordInput).toHaveAttribute('aria-describedby', 'new-user-password-checklist');
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Password requirements":
        - listitem: /8\\+ chars\\s*, Not yet met/
        - listitem: /Uppercase \\(A–Z\\)\\s*, Not yet met/
        - listitem: /Lowercase \\(a–z\\)\\s*, Not yet met/
        - listitem: /Number \\(0–9\\)\\s*, Not yet met/
        - listitem: /Special char\\s*, Not yet met/
    `);

    await page.locator('#new-user-email').fill('new@flowcortex.dev');
    await passwordInput.fill('Abcdef1ế');
    await page.locator('#new-user-name').fill('New User');
    await page.getByRole('button', { name: 'Create user' }).click();

    await expect(passwordInput).toHaveAttribute(
      'aria-describedby',
      'new-user-password-error new-user-password-checklist',
    );
    await expect(checklist.locator('[data-criterion="special"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    expect(createdBodies).toHaveLength(0);

    await passwordInput.fill('MemberPass1!');
    await expect(checklist).toMatchAriaSnapshot(`
      - list "Password requirements":
        - listitem: /8\\+ chars\\s*, Met/
        - listitem: /Uppercase \\(A–Z\\)\\s*, Met/
        - listitem: /Lowercase \\(a–z\\)\\s*, Met/
        - listitem: /Number \\(0–9\\)\\s*, Met/
        - listitem: /Special char\\s*, Met/
    `);

    await page.getByRole('button', { name: 'Create user' }).click();
    await expect.poll(() => createdBodies.length).toBe(1);
    expect(createdBodies[0]).toMatchObject({
      email: 'new@flowcortex.dev',
      password: 'MemberPass1!',
      name: 'New User',
      role: 'MEMBER',
    });

    // Verify Vietnamese checklist wording on Admin Create User as well.
    await page.getByRole('button', { name: /^VI/ }).click();
    await page.getByRole('button', { name: 'Thêm người dùng' }).click();
    await page.locator('#new-user-password').focus();
    await expect(page.locator('#new-user-password-checklist')).toMatchAriaSnapshot(`
      - list "Yêu cầu mật khẩu":
        - listitem: /8\\+ ký tự\\s*, Chưa đạt/
        - listitem: /Chữ hoa \\(A–Z\\)\\s*, Chưa đạt/
        - listitem: /Chữ thường \\(a–z\\)\\s*, Chưa đạt/
        - listitem: /Số \\(0–9\\)\\s*, Chưa đạt/
        - listitem: /Ký tự đặc biệt\\s*, Chưa đạt/
    `);

    expect(diag.pageErrors).toEqual([]);
  });
});

test.describe('PR1-C23 — Optional Live Backend Password Policy Check', () => {
  test('POST /api/v1/auth/register rejects weak password with localized EN/VI problem details when backend is running', async ({
    request,
  }) => {
    let healthy = false;
    try {
      const probe = await request.get(`${BACKEND_BASE_URL}/readyz`, { timeout: 2000 });
      healthy = probe.ok();
    } catch {
      healthy = false;
    }
    test.skip(!healthy, `Backend ${BACKEND_BASE_URL} is not running; skipping live API check.`);

    const enRes = await request.post(`${BACKEND_BASE_URL}/api/v1/auth/register`, {
      headers: { 'Accept-Language': 'en' },
      data: {
        firstName: 'Weak',
        lastName: 'Check',
        email: `weak-en-${Date.now()}@example.com`,
        password: 'Abcdef1ế',
      },
    });
    expect(enRes.status()).toBe(400);
    const enBody = (await enRes.json()) as { errors?: Record<string, string> };
    expect(enBody.errors?.password).toContain('special character');

    const viRes = await request.post(`${BACKEND_BASE_URL}/api/v1/auth/register`, {
      headers: { 'Accept-Language': 'vi' },
      data: {
        firstName: 'Weak',
        lastName: 'Check',
        email: `weak-vi-${Date.now()}@example.com`,
        password: 'Abcdef1ế',
      },
    });
    expect(viRes.status()).toBe(400);
    const viBody = (await viRes.json()) as { errors?: Record<string, string> };
    expect(viBody.errors?.password).toContain('ký tự đặc biệt');
  });
});
