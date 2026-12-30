import { getToken, setToken } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import {
  resetOnboardingSession,
  useOnboardingSession,
} from '../../features/onboarding/onboardingSession';
import i18n from '../../lib/i18n';
import { stubApi } from '../../test/fakeApi';
import { UserMenu } from './UserMenu';

function renderMenu(onSwitchLocale?: (locale: 'vi' | 'en') => void) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <UserMenu
          name="Member One"
          email="member1@flowcortex.dev"
          {...(onSwitchLocale ? { onSwitchLocale } : {})}
        />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function panelOf(trigger: HTMLElement): HTMLElement {
  const panel = document.getElementById(trigger.getAttribute('aria-controls') ?? '');
  if (!panel) throw new Error('the trigger controls no rendered panel');
  return panel;
}

describe('UserMenu', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('opens a disclosure panel on click; Escape closes it and returns focus to the trigger', async () => {
    const user = userEvent.setup();
    renderMenu();
    const trigger = screen.getByRole('button', { name: /open account menu/i });
    await user.click(trigger);
    const panel = panelOf(trigger);
    expect(trigger).toHaveAttribute('aria-expanded', 'true');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(within(panel).getByText('member1@flowcortex.dev')).toBeInTheDocument();
    expect(within(panel).getByText('Member One')).toBeInTheDocument();
    expect(within(panel).getByRole('link', { name: 'Account settings' })).toBeInTheDocument();
    expect(within(panel).getByRole('button', { name: 'Sign out' })).toBeInTheDocument();

    await user.tab();
    expect(within(panel).getByRole('link', { name: 'Account settings' })).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('link', { name: 'Account settings' })).not.toBeInTheDocument();
    expect(trigger).toHaveAttribute('aria-expanded', 'false');
    expect(trigger).toHaveFocus();
  });

  it('switches language inside the menu and notifies the caller', async () => {
    const user = userEvent.setup();
    const onSwitchLocale = vi.fn();
    renderMenu(onSwitchLocale);
    await user.click(screen.getByRole('button', { name: /open account menu/i }));
    await user.click(screen.getByRole('button', { name: /VI/ }));
    expect(onSwitchLocale).toHaveBeenCalledWith('vi');
    await i18n.changeLanguage('en');
  });

  it('links Billing & invoices and Notification preferences and closes the menu when chosen', async () => {
    const user = userEvent.setup();
    renderMenu();
    const trigger = screen.getByRole('button', { name: /open account menu/i });
    await user.click(trigger);

    const billing = screen.getByRole('link', { name: 'Billing & invoices' });
    expect(billing).toHaveAttribute('href', '/billing/transactions');
    expect(screen.getByRole('link', { name: 'Notification preferences' })).toHaveAttribute(
      'href',
      '/notifications/preferences',
    );
    await user.click(billing);

    expect(trigger).toHaveAttribute('aria-expanded', 'false');
  });

  it('links to the wording memory and closes once it is chosen', async () => {
    const user = userEvent.setup();
    renderMenu();
    await user.click(screen.getByRole('button', { name: /open account menu/i }));
    const link = screen.getByRole('link', { name: 'Wording memory' });
    expect(link).toHaveAttribute('href', '/wording-memory');
    await user.click(link);
    expect(screen.queryByRole('link', { name: 'Wording memory' })).not.toBeInTheDocument();
  });

  it('toggles the floating Help button switch and omits duplicate sidebar links', async () => {
    const user = userEvent.setup();
    renderMenu();
    await user.click(screen.getByRole('button', { name: /open account menu/i }));

    expect(screen.queryByRole('link', { name: 'Connected services' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Help & docs' })).not.toBeInTheDocument();

    const toggle = screen.getByRole('switch', { name: 'Help button' });
    expect(toggle).toHaveAttribute('aria-checked', 'true');
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-checked', 'false');
    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-checked', 'true');
  });

  it('shows the GPU and token quota when the account-stats flag is on', async () => {
    const user = userEvent.setup();
    vi.stubEnv('VITE_ACCOUNT_STATS_ENABLED', 'true');
    try {
      renderMenu();
      const trigger = screen.getByRole('button', { name: /open account menu/i });
      await user.click(trigger);
      const menu = panelOf(trigger);
      expect(within(menu).getByText('GPU minutes')).toBeInTheDocument();
      expect(within(menu).getByText('Token balance')).toBeInTheDocument();
    } finally {
      vi.unstubAllEnvs();
    }
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('labels the trigger and every item, and groups the quota the vi-VN way', async () => {
      const user = userEvent.setup();
      vi.stubEnv('VITE_ACCOUNT_STATS_ENABLED', 'true');
      vi.stubEnv('VITE_DEMO_PAGES_ENABLED', 'true');
      try {
        renderMenu();
        const trigger = screen.getByRole('button', {
          name: 'Mở menu tài khoản của member1@flowcortex.dev',
        });
        await user.click(trigger);
        const panel = panelOf(trigger);

        expect(within(panel).getByRole('link', { name: 'Cài đặt tài khoản' })).toBeInTheDocument();
        expect(within(panel).getByRole('link', { name: 'Thanh toán & Hóa đơn' })).toBeInTheDocument();
        expect(within(panel).getByRole('link', { name: 'Tùy chọn thông báo' })).toBeInTheDocument();
        expect(within(panel).getByRole('switch', { name: 'Nút Trợ giúp' })).toBeInTheDocument();
        expect(within(panel).getByRole('button', { name: 'Đăng xuất' })).toBeInTheDocument();
        expect(within(panel).getByText('Phút GPU')).toBeInTheDocument();
        expect(within(panel).getByText('84.500')).toBeInTheDocument();
      } finally {
        vi.unstubAllEnvs();
      }
    });
  });

  it('logs the user out when the Sign out item is clicked', async () => {
    const user = userEvent.setup();
    stubApi({ 'POST /api/v1/auth/logout': { status: 204, body: null } });
    renderMenu();
    window.sessionStorage.setItem('flow-cortex:dub-draft:a:t1', '["Xin chào"]');
    window.sessionStorage.setItem('flow-cortex:film-talk:a:f1', '[]');
    await user.click(screen.getByRole('button', { name: /open account menu/i }));
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    expect(getToken()).toBeNull();
    expect(window.sessionStorage.getItem('flow-cortex:dub-draft:a:t1')).toBeNull();
    expect(window.sessionStorage.getItem('flow-cortex:film-talk:a:f1')).toBeNull();
  });

  describe('Replay guide', () => {
    const FEATURES = {
      emailConfirmation: false,
      phoneVerification: false,
      uploadContentCheck: false,
      runCancellation: false,
      credits: false,
      passwordReset: false,
      supportWidget: false,
      supportAssistant: false,
      onboarding: true,
      schedules: false,
      telegramDelivery: false,
      emailDelivery: false,
      slackDelivery: false,
      simulatedTopups: false,
      cvStudio: false,
      filmStudio: false,
    };

    async function openMenu(entry: string | null) {
      const user = userEvent.setup();
      const calls = stubApi({
        'GET /api/v1/features': { status: 200, body: FEATURES },
        'GET /api/v1/onboarding/status': { status: 200, body: { entry, progress: {} } },
      });
      renderMenu();
      await waitFor(() =>
        expect(calls.some((call) => call.path === '/api/v1/onboarding/status')).toBe(true),
      );
      await new Promise((resolve) => setTimeout(resolve, 30));
      await user.click(screen.getByRole('button', { name: /open account menu/i }));
      return user;
    }

    it('is listed once the status has loaded with no entry, and starts a replay', async () => {
      const user = await openMenu(null);
      await user.click(await screen.findByRole('button', { name: 'Replay guide' }));
      expect(screen.queryByRole('button', { name: 'Replay guide' })).not.toBeInTheDocument();
      expect(renderHook(() => useOnboardingSession()).result.current.replayRequested).toBe(true);
      act(() => resetOnboardingSession());
    });

    it('is not listed while the first-time journey is due', async () => {
      await openMenu('first');
      expect(screen.queryByRole('button', { name: 'Replay guide' })).not.toBeInTheDocument();
    });
  });
});
