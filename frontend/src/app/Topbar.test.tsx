import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../lib/i18n';
import { renderRoute, settled, stubApi, type FakeReply } from '../test/fakeApi';
import { Topbar } from './Topbar';

const FEATURES = {
  emailConfirmation: false,
  phoneVerification: false,
  uploadContentCheck: false,
  runCancellation: false,
  credits: true,
};

const ME = {
  status: 200,
  body: { id: 'u1', email: 'member1@flowcortex.dev', name: 'Member One', role: 'MEMBER' },
};

function stubWithMe(routes: Parameters<typeof stubApi>[0]) {
  return stubApi({ 'GET /api/v1/auth/me': ME, ...routes });
}

interface RenderOptions {
  showMenuButton?: boolean;
  drawerOpen?: boolean;
  onOpenMenu?: () => void;
}

function renderTopbar({
  showMenuButton = false,
  drawerOpen = false,
  onOpenMenu = () => {},
}: RenderOptions = {}) {
  return renderRoute(
    '/',
    '/',
    <Topbar
      showMenuButton={showMenuButton}
      drawerOpen={drawerOpen}
      onOpenMenu={onOpenMenu}
      theme="light"
      onToggleTheme={() => {}}
    />,
  );
}

function balanceCalls(calls: { path: string }[]) {
  return calls.filter((call) => call.path === '/api/v1/credits/balance');
}

describe('Topbar', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('holds the language and theme toggles in the wide header, and no second language choice in the menu', async () => {
    const user = userEvent.setup();
    stubApi({});

    renderTopbar();

    const banner = screen.getByRole('banner');
    expect(within(banner).getByRole('group', { name: 'Language' })).toBeInTheDocument();
    expect(
      within(banner).getByRole('button', { name: /^Switch to (dark|light) theme$/ }),
    ).toBeInTheDocument();
    const menuTrigger = within(banner).getByRole('button', { name: /open account menu/i });
    await user.click(menuTrigger);
    expect(within(banner).getAllByRole('group', { name: 'Language' })).toHaveLength(1);
  });

  it('keeps the language choice in the account menu where the header is narrow', async () => {
    const user = userEvent.setup();
    stubApi({});

    renderTopbar({ showMenuButton: true });

    expect(screen.queryByRole('group', { name: 'Language' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /open account menu/i }));
    expect(screen.getByRole('group', { name: 'Language' })).toBeInTheDocument();
  });

  it('switches the language from the header and saves it to the account', async () => {
    const user = userEvent.setup();
    setToken('t', true);
    const calls = stubWithMe({});

    renderTopbar();
    await user.click(screen.getByRole('button', { name: 'VI Tiếng Việt' }));

    expect(screen.getByRole('group', { name: 'Ngôn ngữ' })).toBeInTheDocument();
    await waitFor(() =>
      expect(calls.map((call) => call.path)).toContain('/api/v1/auth/profile/preferences/locale'),
    );
    await act(() => i18n.changeLanguage('en'));
    setToken(null);
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('labels the theme switch, the account menu and the language group', async () => {
      const user = userEvent.setup();
      stubApi({});

      renderTopbar();

      expect(
        screen.getByRole('button', { name: /^Chuyển sang giao diện (tối|sáng)$/ }),
      ).toBeInTheDocument();
      const trigger = screen.getByRole('button', { name: 'Mở menu tài khoản' });
      await user.click(trigger);
      expect(screen.getByRole('group', { name: 'Ngôn ngữ' })).toBeInTheDocument();
    });

    it('names the menu button in Vietnamese', () => {
      stubApi({});

      renderTopbar({ showMenuButton: true });

      expect(screen.getByRole('button', { name: 'Mở menu' })).toBeInTheDocument();
    });
  });
});

describe('Topbar menu button', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('is absent while the sidebar is pinned or a rail', () => {
    stubApi({});

    renderTopbar({ showMenuButton: false });

    expect(screen.queryByRole('button', { name: 'Open menu' })).not.toBeInTheDocument();
  });

  it('is named, hides its icon from assistive technology and opens the drawer', async () => {
    stubApi({});
    const onOpenMenu = vi.fn();
    const user = userEvent.setup();

    renderTopbar({ showMenuButton: true, onOpenMenu });

    const button = screen.getByRole('button', { name: 'Open menu' });
    expect(button.querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
    expect(button).toHaveAttribute('aria-expanded', 'false');
    await user.click(button);
    expect(onOpenMenu).toHaveBeenCalledTimes(1);
  });

  it('reports the open drawer through aria-expanded', () => {
    stubApi({});

    renderTopbar({ showMenuButton: true, drawerOpen: true });

    expect(screen.getByRole('button', { name: 'Open menu' })).toHaveAttribute(
      'aria-expanded',
      'true',
    );
  });
});

describe('Topbar credits', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
    vi.unstubAllEnvs();
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('groups the balance the vi-VN way', async () => {
      stubWithMe({
        'GET /api/v1/features': { status: 200, body: FEATURES },
        'GET /api/v1/credits/balance': { status: 200, body: { balance: 1000, granted: 1000 } },
      });

      renderTopbar();

      expect(await screen.findByText('1.000 Điểm')).toBeInTheDocument();
    });

    it('truncates large balances while keeping the exact amount in aria-label and title', async () => {
      stubWithMe({
        'GET /api/v1/features': { status: 200, body: FEATURES },
        'GET /api/v1/credits/balance': {
          status: 200,
          body: { balance: 9_999_979_754, granted: 10_000_000_000 },
        },
      });

      renderTopbar();

      expect(await screen.findByText('9,99 tỷ Điểm')).toBeInTheDocument();
      const badge = screen.getByRole('link', { name: /^9\.999\.979\.754 Điểm/ });
      expect(badge).toHaveAttribute('title', 'Đã dùng 20.246 / 10.000.000.000 Điểm');
    });
  });

  it('shows no credits and never asks for the balance when credits are off', async () => {
    vi.stubEnv('VITE_ACCOUNT_STATS_ENABLED', 'true');
    const calls = stubWithMe({
      'GET /api/v1/features': { status: 200, body: { ...FEATURES, credits: false } },
      'GET /api/v1/credits/balance': { status: 200, body: { balance: 1000, granted: 1000 } },
    });

    const { queryClient } = renderTopbar();
    await waitFor(() => expect(calls.some((call) => call.path === '/api/v1/features')).toBe(true));
    await settled(queryClient);

    expect(screen.queryByText(/credit/i)).not.toBeInTheDocument();
    expect(balanceCalls(calls)).toHaveLength(0);
  });

  it('shows no credits when the balance request fails', async () => {
    const calls = stubWithMe({
      'GET /api/v1/features': { status: 200, body: FEATURES },
      'GET /api/v1/credits/balance': {
        status: 503,
        body: { status: 503, detail: 'Credits are switched off' },
      },
    });

    const { queryClient } = renderTopbar();
    await waitFor(() => expect(balanceCalls(calls)).toHaveLength(1));
    await settled(queryClient);

    expect(screen.queryByText(/credit/i)).not.toBeInTheDocument();
  });

  it('keeps the last balance when a later poll fails', async () => {
    let reply: FakeReply = { status: 200, body: { balance: 1000, granted: 1000 } };
    const calls = stubWithMe({
      'GET /api/v1/features': { status: 200, body: FEATURES },
      'GET /api/v1/credits/balance': () => reply,
    });

    const { queryClient } = renderTopbar();
    const badge = await screen.findByRole('link', { name: /^1,000 credits, balance healthy/ });
    expect(badge).toHaveAttribute('href', '/profile');
    expect(badge).toHaveAttribute('title', '0 of 1,000 credits used');

    reply = { status: 500, body: { status: 500, detail: 'boom' } };
    await act(() => queryClient.invalidateQueries({ queryKey: ['credits', 'balance'] }));
    await waitFor(() => expect(balanceCalls(calls)).toHaveLength(2));
    await settled(queryClient);

    expect(screen.getByText('1,000 credits')).toBeInTheDocument();
  });

  it('reloads the balance once a run on screen reaches a terminal status', async () => {
    let reply: FakeReply = { status: 200, body: { balance: 1000, granted: 1000 } };
    const calls = stubWithMe({
      'GET /api/v1/features': { status: 200, body: FEATURES },
      'GET /api/v1/credits/balance': () => reply,
    });

    const { queryClient } = renderTopbar();
    expect(await screen.findByText('1,000 credits')).toBeInTheDocument();

    act(() => queryClient.setQueryData(['runs', 'r1'], { id: 'r1', status: 'running' }));
    await settled(queryClient);
    expect(balanceCalls(calls)).toHaveLength(1);

    reply = { status: 200, body: { balance: 150, granted: 1000 } };
    act(() => queryClient.setQueryData(['runs', 'r1'], { id: 'r1', status: 'completed' }));

    expect(await screen.findByText('150 credits')).toBeInTheDocument();
    expect(balanceCalls(calls)).toHaveLength(2);
    expect(screen.getByRole('link', { name: /150 credits, balance low/ })).toHaveAttribute(
      'title',
      '850 of 1,000 credits used',
    );
  });
});
