import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { NotificationsPage } from './NotificationsPage';
import { NotificationPreferencesLayout } from './NotificationPreferencesLayout';
import { NotificationPreferencesPage } from './NotificationPreferencesPage';

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openEventStream: () => ({ close: () => undefined }),
}));

function items(from: number, to: number) {
  return Array.from({ length: to - from }, (_, index) => ({
    id: `n${from + index}`,
    type: 'tip',
    title: `Item ${from + index}`,
    body: '',
    read: true,
    createdAt: '2026-11-10T08:00:00Z',
  }));
}

function renderPage() {
  return renderRoute(
    '/notifications/*',
    '/notifications',
    <Routes>
      <Route element={<NotificationPreferencesLayout />}>
        <Route index element={<NotificationsPage />} />
        <Route path="preferences" element={<NotificationPreferencesPage />} />
      </Route>
    </Routes>,
  );
}

describe('NotificationsPage', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('uses the same three backend preferences in the inbox and the settings route', async () => {
    stubApi({
      'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 2 } },
      'GET /api/v1/notifications': { status: 200, body: { items: [], page: 0, size: 20, hasMore: false } },
      'GET /api/v1/notifications/preferences': {
        status: 200,
        body: { inApp: true, careEmail: false, marketingEmail: true },
      },
    });
    const user = userEvent.setup();
    renderPage();

    const quick = within(screen.getByRole('region', { name: 'Quick preferences' }));
    expect(await quick.findAllByRole('switch')).toHaveLength(3);
    expect(quick.getByRole('switch', { name: 'Tips and reminders by email' })).toHaveAttribute('aria-checked', 'false');
    expect(await screen.findByRole('tab', { name: 'Unread (2)' })).toBeInTheDocument();

    const tabs = within(screen.getByRole('navigation', { name: 'Notification sections' }));
    expect(tabs.getByRole('link', { name: 'Inbox' })).toHaveAttribute('aria-current', 'page');
    await user.click(tabs.getByRole('link', { name: 'Notification settings' }));
    expect(screen.getByRole('link', { name: 'Notification settings' })).toHaveAttribute('aria-current', 'page');
    expect(await screen.findAllByRole('switch')).toHaveLength(3);
  });

  it('preserves a pending preference and reports its failure after switching tabs', async () => {
    let completeSave: (reply: FakeReply) => void = () => undefined;
    const deferredSave = new Promise<FakeReply>((resolve) => {
      completeSave = resolve;
    });
    const calls = stubApi({
      'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 0 } },
      'GET /api/v1/notifications': { status: 200, body: { items: [], page: 0, size: 20, hasMore: false } },
      'GET /api/v1/notifications/preferences': {
        status: 200,
        body: { inApp: true, careEmail: true, marketingEmail: true },
      },
      'PATCH /api/v1/notifications/preferences': () => deferredSave,
    });
    const user = userEvent.setup();
    renderPage();

    const switchName = 'Tips and reminders by email';
    const quickSwitch = await screen.findByRole('switch', { name: switchName });
    await user.click(quickSwitch);
    await waitFor(() => expect(quickSwitch).toHaveAttribute('aria-checked', 'false'));

    await user.click(screen.getByRole('link', { name: 'Notification settings' }));
    const settingsSwitch = screen.getByRole('switch', { name: switchName });
    expect(settingsSwitch).toHaveAttribute('aria-checked', 'false');
    expect(calls.filter(({ method, path }) => method === 'GET' && path.endsWith('/preferences'))).toHaveLength(1);

    completeSave({ status: 500, body: { status: 500 } });
    expect(await screen.findByRole('alert')).toHaveTextContent('could not be saved');
    expect(settingsSwitch).toHaveAttribute('aria-checked', 'true');
  });

  it('loads 20 then 25 and drops "load more" once everything shows', async () => {
    let calls = 0;
    const reply = (): FakeReply => {
      calls += 1;
      return calls === 1
        ? { status: 200, body: { items: items(0, 20), page: 0, size: 20, hasMore: true, unreadCount: 0 } }
        : { status: 200, body: { items: items(20, 25), page: 1, size: 20, hasMore: false, unreadCount: 0 } };
    };
    stubApi({
      'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 0 } },
      'GET /api/v1/notifications': reply,
    });
    const user = userEvent.setup();

    renderPage();
    await screen.findByText('Item 0');
    expect(screen.getAllByText(/^Item /)).toHaveLength(20);

    await user.click(screen.getByRole('button', { name: 'Load more' }));

    await waitFor(() => expect(screen.getAllByText(/^Item /)).toHaveLength(25));
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('explains an empty Unread tab and switches tabs with the arrow keys', async () => {
    stubApi({
      'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 0 } },
      'GET /api/v1/notifications': {
        status: 200,
        body: { items: [], page: 0, size: 20, hasMore: false, unreadCount: 0 },
      },
    });
    const user = userEvent.setup();

    renderPage();
    const all = await screen.findByRole('tab', { name: 'All' });
    all.focus();
    await user.keyboard('{ArrowRight}');

    expect(screen.getByRole('tab', { name: 'Unread' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: 'Unread' })).toHaveFocus();
    expect(await screen.findByText('Nothing unread. You are all caught up.')).toBeInTheDocument();
  });
});
