import { getToken, setToken } from '@flow-cortex/api-client';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { App } from '../../App';
import { ADMIN_ME, MEMBER_ME, settled, staffMe, stubApi, testQueryClient } from '../../test/fakeApi';
import { queryClient } from '../queryClient';
import { RequireAdminApp } from './RequireAdminApp';

const EMPTY_PAGE = { items: [], page: 0, size: 20, total: 0 };

afterEach(() => {
  setToken(null);
  queryClient.clear();
  vi.unstubAllGlobals();
});

describe('RequireAdminApp', () => {
  it('sends a signed-out visitor to /login and back to /runs after an ADMIN login', async () => {
    const calls = stubApi({
      'POST /api/v1/auth/refresh': { status: 401, body: { status: 401 } },
      'POST /api/v1/auth/login': {
        status: 200,
        body: { accessToken: 'admin-token', expiresIn: 900 },
      },
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
      'GET /api/v1/admin/runs': { status: 200, body: EMPTY_PAGE },
      'GET /api/v1/admin/support/requests/open-count': { status: 200, body: { count: 0 } },
    });
    window.history.pushState({}, '', '/runs');
    render(<App />);

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/login');

    await userEvent.type(screen.getByLabelText('Email'), ADMIN_ME.email);
    await userEvent.type(screen.getByLabelText('Password'), 'secret');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { name: 'Runs' })).toBeInTheDocument();
    expect(window.location.pathname).toBe('/runs');
    expect(calls.find((call) => call.path === '/api/v1/auth/login')?.body).toEqual({
      email: ADMIN_ME.email,
      password: 'secret',
      rememberMe: true,
    });
  });

  it('gets a token from the refresh cookie before sending a signed-out visitor to /login', async () => {
    const calls = stubApi({
      'POST /api/v1/auth/refresh': {
        status: 200,
        body: { accessToken: 'boot-token', expiresIn: 900 },
      },
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
    });
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <Routes>
            <Route
              path="/runs"
              element={
                <RequireAdminApp>
                  <p>admin content</p>
                </RequireAdminApp>
              }
            />
            <Route path="/login" element={<p>login page</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('admin content')).toBeInTheDocument();
    expect(calls.filter((call) => call.path === '/api/v1/auth/refresh')).toHaveLength(1);
  });

  it('announces the session check in a flat status region until the refresh answers', async () => {
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    stubApi({
      'POST /api/v1/auth/refresh': async () => {
        await gate;
        return { status: 401, body: { status: 401 } };
      },
    });
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <Routes>
            <Route
              path="/runs"
              element={
                <RequireAdminApp>
                  <p>admin content</p>
                </RequireAdminApp>
              }
            />
            <Route path="/login" element={<p>login page</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const status = screen.getByRole('status');
    expect(status).toHaveTextContent('Checking your session…');
    expect(status).toHaveClass('cortex-admin-session-status');
    release();
    expect(await screen.findByText('login page')).toBeInTheDocument();
  });

  it('announces the account check in a flat status region until /me answers', async () => {
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    stubApi({
      'GET /api/v1/auth/me': async () => {
        await gate;
        return { status: 200, body: ADMIN_ME };
      },
    });
    setToken('admin-token-pending', true);
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <RequireAdminApp>
            <p>admin content</p>
          </RequireAdminApp>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    const status = await screen.findByRole('status');
    expect(status).toHaveTextContent('Checking your account…');
    expect(status).toHaveClass('cortex-admin-session-status');
    release();
    expect(await screen.findByText('admin content')).toBeInTheDocument();
  });

  it('calls the logout endpoint on sign-out', async () => {
    const calls = stubApi({
      'GET /api/v1/auth/me': { status: 200, body: MEMBER_ME },
      'POST /api/v1/auth/logout': { status: 204 },
    });
    setToken('member-token-logout', true);
    window.history.pushState({}, '', '/runs');
    render(<App />);

    await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(calls.map((call) => `${call.method} ${call.path}`)).toContain(
      'POST /api/v1/auth/logout',
    );
  });

  it('shows an account holding no key "No access" with sign-out and makes no admin API call', async () => {
    const calls = stubApi({ 'GET /api/v1/auth/me': { status: 200, body: MEMBER_ME } });
    setToken('member-token', true);
    window.history.pushState({}, '', '/runs');
    render(<App />);

    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument();
    expect(screen.getByText(/has no admin permissions/)).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Admin navigation' })).not.toBeInTheDocument();
    await settled(queryClient);
    expect(calls.map((call) => call.path)).toEqual(['/api/v1/auth/me']);

    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('drops every cached admin result on sign-out', async () => {
    stubApi({
      'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME },
      'GET /api/v1/admin/runs': { status: 200, body: EMPTY_PAGE },
      'GET /api/v1/admin/support/requests/open-count': { status: 200, body: { count: 0 } },
    });
    setToken('admin-token-signout', true);
    window.history.pushState({}, '', '/runs');
    render(<App />);
    expect(await screen.findByText('No runs yet.')).toBeInTheDocument();
    expect(queryClient.getQueryCache().findAll({ queryKey: ['admin'] })).not.toHaveLength(0);

    await userEvent.click(screen.getByRole('button', { name: /account menu/i }));
    await userEvent.click(screen.getByRole('menuitem', { name: 'Sign out' }));
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().findAll({ queryKey: ['admin'] })).toHaveLength(0);
    expect(
      queryClient.getQueryCache().findAll({ queryKey: ['me', 'admin-token-signout'] }),
    ).toHaveLength(0);
  });

  it('shows a deactivated admin the "deactivated" screen with sign-out and makes no admin API call', async () => {
    const calls = stubApi({
      'GET /api/v1/auth/me': { status: 200, body: { ...ADMIN_ME, adminDisabled: true } },
      'POST /api/v1/auth/logout': { status: 204 },
    });
    setToken('admin-token-deactivated', true);
    window.history.pushState({}, '', '/runs');
    render(<App />);

    expect(
      await screen.findByRole('heading', { name: 'Your admin account is deactivated' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Admin navigation' })).not.toBeInTheDocument();
    await settled(queryClient);
    expect(calls.map((call) => call.path)).toEqual(['/api/v1/auth/me']);

    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('renders its children for a staff caller holding one key', async () => {
    stubApi({
      'GET /api/v1/auth/me': {
        status: 200,
        body: staffMe('CUSTOMER_SUPPORT', ['support.ticket.view']),
      },
    });
    setToken('staff-token-children', true);
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <RequireAdminApp>
            <p>admin content</p>
          </RequireAdminApp>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('admin content')).toBeInTheDocument();
  });

  it('renders its children for a super admin', async () => {
    stubApi({ 'GET /api/v1/auth/me': { status: 200, body: ADMIN_ME } });
    setToken('admin-token-children', true);
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <RequireAdminApp>
            <p>admin content</p>
          </RequireAdminApp>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('admin content')).toBeInTheDocument();
  });

  describe('second factor', () => {
    const SETUP = {
      secret: 'JBSWY3DPEHPK3PXP',
      otpauthUri: 'otpauth://totp/Nodi:admin@flowcortex.dev?secret=JBSWY3DPEHPK3PXP&issuer=Nodi',
      qrDataUrl: 'data:image/svg+xml;base64,PHN2Zy8+',
    };
    const RECOVERY_CODES = Array.from({ length: 10 }, (_, i) => `ABCDE-2345${i}`);
    const totp = (enabled: boolean, verified: boolean) => ({ enabled, required: true, verified });

    it('shows a console account that must enroll only the setup screen, then the console on the session that passed TOTP', async () => {
      let enrolled = false;
      const calls = stubApi({
        'GET /api/v1/auth/me': () => ({
          status: 200,
          body: { ...ADMIN_ME, totp: enrolled ? totp(true, true) : totp(false, false) },
        }),
        'POST /api/v1/me/step-up': {
          status: 200,
          body: { stepUpProof: 'proof', expiresAt: '2026-12-03T10:05:00Z' },
        },
        'POST /api/v1/auth/totp/setup': { status: 200, body: SETUP },
        'POST /api/v1/auth/totp/enable': () => {
          enrolled = true;
          return {
            status: 200,
            body: { recoveryCodes: RECOVERY_CODES, accessToken: 'enrolled-token', expiresIn: 900 },
          };
        },
        'GET /api/v1/admin/runs': { status: 200, body: EMPTY_PAGE },
        'GET /api/v1/admin/support/requests/open-count': { status: 200, body: { count: 0 } },
      });
      setToken('admin-token-setup', true);
      window.history.pushState({}, '', '/runs');
      render(<App />);

      expect(
        await screen.findByRole('heading', { name: 'Set up two-factor authentication' }),
      ).toBeInTheDocument();
      expect(
        screen.queryByRole('navigation', { name: 'Admin navigation' }),
      ).not.toBeInTheDocument();

      const user = userEvent.setup();
      await user.type(await screen.findByLabelText('Password'), 'correct horse');
      await user.click(screen.getByRole('button', { name: 'Continue' }));
      expect(await screen.findByRole('img', { name: /QR code/ })).toBeInTheDocument();
      await user.type(await screen.findByLabelText('6-digit code'), '123456');
      await user.click(screen.getByRole('button', { name: 'Turn on' }));
      expect(
        await screen.findByRole('heading', { name: 'Save your recovery codes' }),
      ).toBeInTheDocument();
      expect(getToken()).toBe('admin-token-setup');

      await user.click(screen.getByRole('button', { name: 'Continue to the console' }));

      expect(await screen.findByRole('heading', { name: 'Runs' })).toBeInTheDocument();
      expect(getToken()).toBe('enrolled-token');
      const firstAdminCall = calls.findIndex((call) => call.path.startsWith('/api/v1/admin/'));
      const enableCall = calls.findIndex((call) => call.path === '/api/v1/auth/totp/enable');
      expect(enableCall).toBeGreaterThan(-1);
      expect(firstAdminCall).toBeGreaterThan(enableCall);
    });

    it('signs an enrolled account whose session never passed a code out to the login page', async () => {
      const calls = stubApi({
        'GET /api/v1/auth/me': { status: 200, body: { ...ADMIN_ME, totp: totp(true, false) } },
        'POST /api/v1/auth/logout': { status: 204 },
      });
      setToken('admin-token-unverified', true);
      window.history.pushState({}, '', '/runs');
      render(<App />);

      expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
      expect(window.location.pathname).toBe('/login');
      expect(calls.map((call) => `${call.method} ${call.path}`)).toEqual([
        'GET /api/v1/auth/me',
        'POST /api/v1/auth/logout',
      ]);
    });

    it('opens the console for an enrolled account whose session passed a code', async () => {
      stubApi({
        'GET /api/v1/auth/me': { status: 200, body: { ...ADMIN_ME, totp: totp(true, true) } },
      });
      setToken('admin-token-verified', true);
      render(
        <QueryClientProvider client={testQueryClient()}>
          <MemoryRouter initialEntries={['/runs']}>
            <RequireAdminApp>
              <p>admin content</p>
            </RequireAdminApp>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      expect(await screen.findByText('admin content')).toBeInTheDocument();
    });

    it('tells a deactivated admin first, before any second-factor step', async () => {
      const calls = stubApi({
        'GET /api/v1/auth/me': {
          status: 200,
          body: { ...ADMIN_ME, adminDisabled: true, totp: totp(false, false) },
        },
      });
      setToken('admin-token-disabled-totp', true);
      window.history.pushState({}, '', '/runs');
      render(<App />);

      expect(
        await screen.findByRole('heading', { name: 'Your admin account is deactivated' }),
      ).toBeInTheDocument();
      expect(calls.map((call) => call.path)).toEqual(['/api/v1/auth/me']);
    });
  });

  it('shows a retryable error when the signed-in user cannot be loaded', async () => {
    stubApi({ 'GET /api/v1/auth/me': { status: 500, body: { status: 500, detail: 'boom' } } });
    setToken('admin-token-error', true);
    render(
      <QueryClientProvider client={testQueryClient()}>
        <MemoryRouter initialEntries={['/runs']}>
          <RequireAdminApp>
            <p>admin content</p>
          </RequireAdminApp>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not check your account.');
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByText('admin content')).not.toBeInTheDocument();
  });
});
