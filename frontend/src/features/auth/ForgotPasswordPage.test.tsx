import { toast } from '@flow-cortex/ui-kit';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import i18n from '../../lib/i18n';
import viAuth from '../../locales/vi/auth.json';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { AuthLayout } from './AuthLayout';
import { ForgotPasswordPage } from './ForgotPasswordPage';

const FEATURES = {
  emailConfirmation: false,
  phoneVerification: false,
  uploadContentCheck: false,
  runCancellation: false,
  credits: false,
  passwordReset: true,
};

const FORGOT = 'POST /api/v1/auth/forgot-password';

function renderPage(routes: Record<string, Handler>) {
  const calls = stubApi({
    'GET /api/v1/features': { status: 200, body: FEATURES },
    ...routes,
  });
  renderRoute('/forgot-password', '/forgot-password', <ForgotPasswordPage />);
  return { calls, user: userEvent.setup() };
}

async function submit(user: ReturnType<typeof userEvent.setup>, email: string) {
  await user.type(await screen.findByLabelText('Email'), email);
  await user.click(screen.getByRole('button', { name: 'Send reset link' }));
}

describe('ForgotPasswordPage', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('opens inside the auth shell, with the banner stage, the card mascot and one level-1 heading', async () => {
    stubApi({ 'GET /api/v1/features': { status: 200, body: FEATURES } });
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/forgot-password']}>
          <Routes>
            <Route element={<AuthLayout />}>
              <Route path="/forgot-password" element={<ForgotPasswordPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByLabelText('Email')).toBeInTheDocument();
    expect(document.querySelector('.auth-shell__stage')).not.toBeNull();
    expect(document.querySelector('.auth-card svg.nodi-peek')).not.toBeNull();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Reset your password');
  });

  it('refuses a malformed email at its field without sending anything', async () => {
    const errToast = vi.spyOn(toast, 'err');
    const { calls, user } = renderPage({});

    await submit(user, 'an.example.com');

    expect(await screen.findByRole('alert')).toHaveTextContent('Enter a valid email address');
    expect(errToast).toHaveBeenCalledWith('Enter a valid email address');
    expect(screen.getByLabelText('Email')).toHaveFocus();
    expect(calls.filter((call) => call.path === '/api/v1/auth/forgot-password')).toEqual([]);
  });

  it.each(['an@example.com', 'nobody@example.com'])(
    'repeats the typed email %s in the same answer whatever the email belongs to',
    async (email) => {
      const { calls, user } = renderPage({
        [FORGOT]: { status: 202, body: { status: 'reset_requested' } },
      });

      await submit(user, email);

      expect(await screen.findByRole('status')).toHaveTextContent(
        `If an account exists for ${email}, we sent a reset link. Didn't get it? Check spam or try again.`,
      );
      expect(calls.filter((call) => call.path === '/api/v1/auth/forgot-password')).toEqual([
        { method: 'POST', path: '/api/v1/auth/forgot-password', body: { email } },
      ]);
    },
  );

  it('drops the previous answer when a malformed resubmit is refused at its field', async () => {
    const { calls, user } = renderPage({
      [FORGOT]: { status: 202, body: { status: 'reset_requested' } },
    });

    await submit(user, 'an@example.com');
    await screen.findByRole('status');
    await user.clear(screen.getByLabelText('Email'));
    await submit(user, 'an.example.com');

    expect(await screen.findByRole('alert')).toHaveTextContent('Enter a valid email address');
    expect(screen.queryByText(/If an account exists for/)).not.toBeInTheDocument();
    expect(calls.filter((call) => call.path === '/api/v1/auth/forgot-password')).toHaveLength(1);
  });

  it('shows the wait in whole minutes when rate limited', async () => {
    const errToast = vi.spyOn(toast, 'err');
    const { user } = renderPage({
      [FORGOT]: {
        status: 429,
        body: {
          status: 429,
          detail: 'Too many reset requests. Try again later.',
          retryAfterSeconds: 1250,
        },
      },
    });

    await submit(user, 'an@example.com');

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Too many reset requests. Try again in 21 minutes.',
    );
    expect(errToast).toHaveBeenCalledWith('Too many reset requests. Try again in 21 minutes.');
  });

  it('reads "Sending…" and stays disabled until the answer arrives', async () => {
    let answer: (reply: { status: number; body: unknown }) => void = () => {};
    const { user } = renderPage({
      [FORGOT]: () =>
        new Promise((resolve) => {
          answer = resolve;
        }),
    });

    await submit(user, 'an@example.com');

    expect(screen.getByRole('button', { name: 'Sending…' })).toBeDisabled();
    answer({ status: 202, body: { status: 'reset_requested' } });
    expect(await screen.findByRole('button', { name: 'Send reset link' })).toBeEnabled();
  });

  it.each<[string, Handler]>([
    ['switched off', { status: 200, body: { ...FEATURES, passwordReset: false } }],
    ['unreachable', { status: 500, body: { status: 500 } }],
  ])('says reset is unavailable while the switch is %s', async (_label, features) => {
    renderPage({ 'GET /api/v1/features': features });

    expect(
      await screen.findByText('Password reset is not available right now'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveAttribute('href', '/login');
    expect(screen.queryByLabelText('Email')).not.toBeInTheDocument();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('words the request form and its answer in Vietnamese', async () => {
      const { user } = renderPage({
        [FORGOT]: { status: 202, body: { status: 'reset_requested' } },
      });

      await user.type(
        await screen.findByLabelText(viAuth.reset.request.emailLabel),
        'an@example.com',
      );
      await user.click(screen.getByRole('button', { name: viAuth.reset.forgot.submit }));

      expect(await screen.findByRole('status')).toHaveTextContent(
        viAuth.reset.request.sent.replace('{{email}}', 'an@example.com'),
      );
      expect(screen.getByRole('heading', { name: viAuth.reset.forgot.title })).toBeInTheDocument();
      expect(screen.getByRole('link', { name: viAuth.reset.backToSignIn })).toBeInTheDocument();
      expect(screen.getByLabelText(viAuth.reset.request.emailLabel)).toHaveAttribute(
        'placeholder',
        viAuth.reset.request.emailPlaceholder,
      );
    });

    it('clears the field error on edit and drives the NodiPeek mascot pose', async () => {
      stubApi({
        'GET /api/v1/features': { status: 200, body: FEATURES },
        [FORGOT]: { status: 202, body: { status: 'reset_requested' } },
      });
      const user = userEvent.setup();
      render(
        <QueryClientProvider client={new QueryClient()}>
          <MemoryRouter initialEntries={['/forgot-password']}>
            <Routes>
              <Route element={<AuthLayout />}>
                <Route path="/forgot-password" element={<ForgotPasswordPage />} />
              </Route>
            </Routes>
          </MemoryRouter>
        </QueryClientProvider>,
      );

      const input = await screen.findByLabelText(viAuth.reset.request.emailLabel);
      const mascot = () => document.querySelector('svg.nodi-peek')?.getAttribute('data-pose');

      await user.click(input);
      expect(mascot()).toBe('look');

      await user.type(input, 'bad-email');
      await user.click(screen.getByRole('button', { name: viAuth.reset.forgot.submit }));
      expect(await screen.findByRole('alert')).toBeInTheDocument();
      expect(mascot()).toBe('worried');

      await user.type(input, '@example.com');
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
      expect(mascot()).toBe('look');

      await user.click(screen.getByRole('button', { name: viAuth.reset.forgot.submit }));
      expect(await screen.findByRole('status')).toBeInTheDocument();
      expect(mascot()).toBe('happy');
    });
  });
});
