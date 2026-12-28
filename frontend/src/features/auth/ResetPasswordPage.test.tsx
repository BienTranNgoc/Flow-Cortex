import { toast } from '@flow-cortex/ui-kit';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import i18n from '../../lib/i18n';
import viAuth from '../../locales/vi/auth.json';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { AuthLayout } from './AuthLayout';
import { ResetPasswordPage } from './ResetPasswordPage';

const FEATURES = {
  emailConfirmation: false,
  phoneVerification: false,
  uploadContentCheck: false,
  runCancellation: false,
  credits: false,
  passwordReset: true,
};

const RESET = 'POST /api/v1/auth/reset-password';

const NOTICE =
  'Password updated. Sign in with your new password. We signed you out on every device. A device that was already open may stay signed in for up to 15 minutes.';

function CurrentUrl() {
  const { pathname, hash } = useLocation();
  return <div data-testid="url">{pathname + hash}</div>;
}

function OpenLink({ to }: { to: string }) {
  const navigate = useNavigate();
  return (
    <button type="button" onClick={() => navigate(to)}>
      open link
    </button>
  );
}

function LoginProbe() {
  const { state } = useLocation();
  return <div data-testid="login-state">{JSON.stringify(state)}</div>;
}

function renderPage(routes: Record<string, Handler>, url = '/reset-password#token=abc') {
  const calls = stubApi({
    'GET /api/v1/features': { status: 200, body: FEATURES },
    ...routes,
  });
  renderRoute(
    '/reset-password',
    url,
    <>
      <ResetPasswordPage />
      <CurrentUrl />
    </>,
    <Route path="/login" element={<LoginProbe />} />,
  );
  return { calls, user: userEvent.setup() };
}

function resetCalls(calls: { path: string }[]) {
  return calls.filter((call) => call.path === '/api/v1/auth/reset-password');
}

async function choose(user: ReturnType<typeof userEvent.setup>, password: string, confirm: string) {
  await user.type(await screen.findByLabelText('New password'), password);
  await user.type(screen.getByLabelText('Confirm password'), confirm);
  const submitButton = screen.getByRole('button', { name: 'Set new password' });
  await user.click(submitButton);
  return submitButton;
}

describe('ResetPasswordPage', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('opens inside the auth shell, with the banner stage, the card mascot and one level-1 heading', async () => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: FEATURES } });
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/reset-password#token=abc']}>
          <Routes>
            <Route element={<AuthLayout />}>
              <Route path="/reset-password" element={<ResetPasswordPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByLabelText('New password')).toBeInTheDocument();
    expect(document.querySelector('.auth-shell__stage')).not.toBeNull();
    expect(document.querySelector('.auth-card svg.nodi-peek')).not.toBeNull();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Choose a new password');
  });

  it('refuses a password under 8 characters at its field', async () => {
    const { calls, user } = renderPage({});

    await choose(user, 'Short1', 'Short1');

    expect(await screen.findByText('Password must be at least 8 characters')).toHaveAttribute(
      'role',
      'alert',
    );
    expect(resetCalls(calls)).toEqual([]);
  });

  it('refuses a weak password, updates the checklist with aria-describedby, and notifies via toast', async () => {
    const errToast = vi.spyOn(toast, 'err');
    const { calls, user } = renderPage({});

    const passwordInput = await screen.findByLabelText('New password');
    const confirmInput = screen.getByLabelText('Confirm password');
    expect(screen.queryByRole('list', { name: 'Password requirements' })).not.toBeInTheDocument();
    expect(passwordInput).not.toHaveAttribute('aria-describedby');
    expect(confirmInput).not.toHaveAttribute('aria-describedby', 'reset-password-checklist');

    await user.click(passwordInput);
    expect(passwordInput).toHaveAttribute('aria-describedby', 'reset-password-checklist');

    await choose(user, 'password123', 'password123');

    expect(
      await screen.findByText(
        'Password must include uppercase, lowercase, a number, and a special character',
      ),
    ).toHaveAttribute('role', 'alert');
    expect(passwordInput).toHaveAttribute(
      'aria-describedby',
      'reset-password-password-error reset-password-checklist',
    );
    const checklist = screen.getByRole('list', { name: 'Password requirements' });
    expect(checklist.querySelector('[data-criterion="uppercase"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    expect(checklist.querySelector('[data-criterion="uppercase"]')).toHaveTextContent(
      'Missing requirement',
    );
    expect(errToast).toHaveBeenCalledWith(
      'Password must include uppercase, lowercase, a number, and a special character',
    );
    expect(resetCalls(calls)).toEqual([]);
  });

  it('ignores stale server password refusal and toast after the member edits the password', async () => {
    const errToast = vi.spyOn(toast, 'err');
    let releaseReply!: (reply: { status: number; body: unknown }) => void;
    const { user } = renderPage({
      [RESET]: () =>
        new Promise((resolve) => {
          releaseReply = resolve;
        }),
    });

    const submitButton = await choose(user, 'OldSecret8!', 'OldSecret8!');
    await waitFor(() => expect(submitButton).toHaveAttribute('aria-busy', 'true'));
    const passwordInput = screen.getByLabelText('New password');
    const confirmInput = screen.getByLabelText('Confirm password');
    await user.clear(passwordInput);
    await user.type(passwordInput, 'EditedPass9!');
    confirmInput.focus();

    expect(submitButton).toHaveAttribute('aria-busy', 'true');
    releaseReply({
      status: 400,
      body: {
        status: 400,
        detail: 'Validation failed',
        errors: { password: 'Password rejected by server' },
      },
    });
    await waitFor(() => expect(submitButton).toHaveAttribute('aria-busy', 'false'));

    expect(passwordInput).toHaveValue('EditedPass9!');
    expect(screen.queryByText('Password rejected by server')).not.toBeInTheDocument();
    expect(document.activeElement).toBe(confirmInput);
    expect(errToast).not.toHaveBeenCalled();
  });

  it('still transitions to invalid-link state and notifies on expired token even after editing', async () => {
    const errToast = vi.spyOn(toast, 'err');
    let releaseReply!: (reply: { status: number; body: unknown }) => void;
    const { user } = renderPage({
      [RESET]: () =>
        new Promise((resolve) => {
          releaseReply = resolve;
        }),
    });

    const submitButton = await choose(user, 'OldSecret8!', 'OldSecret8!');
    await waitFor(() => expect(submitButton).toHaveAttribute('aria-busy', 'true'));
    await user.type(screen.getByLabelText('New password'), 'x');

    expect(submitButton).toHaveAttribute('aria-busy', 'true');
    releaseReply({
      status: 422,
      body: {
        status: 422,
        detail: 'This reset link is no longer valid',
        code: 'RESET_LINK_INVALID',
      },
    });

    expect(await screen.findByText('This reset link is no longer valid')).toBeInTheDocument();
    expect(errToast).toHaveBeenCalledWith('This reset link is no longer valid');
  });

  it('refuses a confirmation that does not match without sending anything', async () => {
    const { calls, user } = renderPage({});

    await choose(user, 'NewSecret8!', 'NewSecret9!');

    expect(await screen.findByText('Passwords do not match')).toHaveAttribute('role', 'alert');
    expect(resetCalls(calls)).toEqual([]);
  });

  it('offers a new link when the server refuses the link', async () => {
    const { user } = renderPage({
      [RESET]: {
        status: 422,
        body: {
          status: 422,
          detail: 'This reset link is no longer valid',
          code: 'RESET_LINK_INVALID',
        },
      },
    });

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    expect(await screen.findByText('This reset link is no longer valid')).toHaveAttribute(
      'role',
      'alert',
    );
    expect(screen.getByLabelText('Email')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send a new link' })).toBeInTheDocument();
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
  });

  it('takes a newer link opened in the same tab after a refused one', async () => {
    let answered = 0;
    const calls = stubApi({
      'GET /api/v1/features': { status: 200, body: FEATURES },
      [RESET]: () =>
        answered++ === 0
          ? {
              status: 422,
              body: {
                status: 422,
                detail: 'This reset link is no longer valid',
                code: 'RESET_LINK_INVALID',
              },
            }
          : { status: 200, body: { status: 'password_reset', email: 'an@example.com' } },
    });
    renderRoute(
      '/reset-password',
      '/reset-password#token=older',
      <>
        <ResetPasswordPage />
        <OpenLink to="/reset-password#token=newer" />
      </>,
      <Route path="/login" element={<LoginProbe />} />,
    );
    const user = userEvent.setup();

    await choose(user, 'NewSecret8!', 'NewSecret8!');
    await screen.findByText('This reset link is no longer valid');
    await user.click(screen.getByRole('button', { name: 'open link' }));
    await choose(user, 'NewSecret8!', 'NewSecret8!');

    expect(await screen.findByTestId('login-state')).toBeInTheDocument();
    expect(
      calls
        .filter((call) => call.path === '/api/v1/auth/reset-password')
        .map((call) => (call.body as { token: string }).token),
    ).toEqual(['older', 'newer']);
  });

  it('moves focus to the invalid-link message when the server refuses the link', async () => {
    const { user } = renderPage({
      [RESET]: {
        status: 422,
        body: {
          status: 422,
          detail: 'This reset link is no longer valid',
          code: 'RESET_LINK_INVALID',
        },
      },
    });

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    const message = await screen.findByText('This reset link is no longer valid');
    expect(document.activeElement).toBe(message);
  });

  it('treats a page opened without a token as an invalid link, without calling the API', async () => {
    const { calls } = renderPage({}, '/reset-password');

    expect(await screen.findByText('This reset link is no longer valid')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send a new link' })).toBeInTheDocument();
    expect(resetCalls(calls)).toEqual([]);
  });

  it('removes the token from the address bar and still submits it', async () => {
    const { calls, user } = renderPage({
      [RESET]: { status: 200, body: { status: 'password_reset', email: 'an@example.com' } },
    });

    expect(await screen.findByTestId('url')).toHaveTextContent(/^\/reset-password$/);

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    await screen.findByTestId('login-state');
    expect(resetCalls(calls)).toEqual([
      {
        method: 'POST',
        path: '/api/v1/auth/reset-password',
        body: { token: 'abc', password: 'NewSecret8!' },
      },
    ]);
  });

  it('moves focus to "New password" and announces the error on an empty submit', async () => {
    const { user } = renderPage({});

    await user.click(await screen.findByRole('button', { name: 'Set new password' }));

    expect(screen.getByLabelText('New password')).toHaveFocus();
    expect(screen.getByText('Password must be at least 8 characters')).toHaveAttribute(
      'role',
      'alert',
    );
  });

  it('sends the member to sign in with the notice and the account email', async () => {
    const { user } = renderPage({
      [RESET]: { status: 200, body: { status: 'password_reset', email: 'an@example.com' } },
    });

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    expect(JSON.parse((await screen.findByTestId('login-state')).textContent ?? '')).toEqual({
      notice: NOTICE,
      email: 'an@example.com',
    });
  });

  it('shows the server password rule at its field and fires one error toast', async () => {
    const errToast = vi.spyOn(toast, 'err');
    const { user } = renderPage({
      [RESET]: {
        status: 400,
        body: {
          status: 400,
          detail: 'Validation failed',
          errors: { password: 'Password is too long' },
        },
      },
    });

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    expect(await screen.findByText('Password is too long')).toHaveAttribute('role', 'alert');
    expect(screen.getByLabelText('New password')).toHaveFocus();
    expect(errToast).toHaveBeenCalledTimes(1);
    expect(errToast).toHaveBeenCalledWith('Password is too long');
  });

  it.each([
    [1250, 'Too many reset requests. Try again in 21 minutes.'],
    [45, 'Too many reset requests. Try again in 1 minute.'],
  ])('shows the wait in minutes when submissions are rate limited (%is)', async (seconds, text) => {
    const { user } = renderPage({
      [RESET]: {
        status: 429,
        body: { status: 429, detail: 'Too many requests', retryAfterSeconds: seconds },
      },
    });

    await choose(user, 'NewSecret8!', 'NewSecret8!');

    expect(await screen.findByText(text)).toHaveAttribute('role', 'alert');
    expect(screen.getByLabelText('New password')).toBeInTheDocument();
  });

  it('says reset is unavailable while the switch is off', async () => {
    renderPage({
      'GET /api/v1/features': { status: 200, body: { ...FEATURES, passwordReset: false } },
    });

    expect(
      await screen.findByText('Password reset is not available right now'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveAttribute('href', '/login');
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('words the form, its field refusal and the sign-in notice in Vietnamese', async () => {
      const { user } = renderPage({
        [RESET]: { status: 200, body: { email: 'an@example.com' } },
      });

      const password = await screen.findByLabelText(viAuth.reset.password.passwordLabel);
      await user.type(password, 'short');
      await user.click(screen.getByRole('button', { name: viAuth.reset.password.submit }));
      expect(await screen.findByText(viAuth.validation.passwordTooShort)).toBeInTheDocument();

      await user.clear(password);
      await user.type(password, 'A-long-password1!');
      await user.type(
        screen.getByLabelText(viAuth.reset.password.confirmPasswordLabel),
        'A-long-password1!',
      );
      await user.click(screen.getByRole('button', { name: viAuth.reset.password.submit }));

      expect(JSON.parse((await screen.findByTestId('login-state')).textContent ?? '')).toEqual({
        notice: viAuth.reset.password.changedNotice,
        email: 'an@example.com',
      });
    });

    it('toggles visibility on both password fields and renders placeholders', async () => {
      const { user } = renderPage({});

      const password = await screen.findByLabelText(viAuth.reset.password.passwordLabel);
      const confirm = screen.getByLabelText(viAuth.reset.password.confirmPasswordLabel);
      expect(password).toHaveAttribute('placeholder', viAuth.reset.password.passwordPlaceholder);
      expect(confirm).toHaveAttribute(
        'placeholder',
        viAuth.reset.password.confirmPasswordPlaceholder,
      );
      const toggles = screen.getAllByRole('button', { name: viAuth.login.showPassword });
      expect(toggles).toHaveLength(2);

      await user.click(toggles[0]!);
      expect(password).toHaveAttribute('type', 'text');
      expect(confirm).toHaveAttribute('type', 'password');

      await user.click(toggles[1]!);
      expect(confirm).toHaveAttribute('type', 'text');
    });
  });
});
