import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useLocation } from 'react-router-dom';
import { renderRoute, stubApi, type FakeReply } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { IntegrationsPage } from './IntegrationsPage';

const DIRECTORY = 'GET /api/v1/connectors/directory';
const LIST = 'GET /api/v1/connectors';
const USAGE = 'PATCH /api/v1/connectors/google';
const TELEGRAM_CONNECT = 'POST /api/v1/connectors/telegram/connect';
const TELEGRAM_READ = 'GET /api/v1/connectors/telegram';
const TELEGRAM_USAGE = 'PATCH /api/v1/connectors/telegram';

const ENTRIES = [
  { key: 'google', label: 'Google', auth: 'oauth2', state: 'available' },
  { key: 'telegram', label: 'Telegram', auth: 'bot_token', state: 'available' },
  { key: 'http', label: 'Custom API', auth: 'api_key', state: 'available' },
  { key: 'gmail', label: 'Gmail', state: 'coming_soon' },
];

const GOOGLE = {
  provider: 'google',
  kind: 'google',
  state: 'connected',
  account: 'mai@example.com',
  usageEnabled: true,
};

const TELEGRAM = {
  provider: 'telegram',
  kind: 'telegram',
  state: 'connected',
  account: 'nodi_bot',
  usageEnabled: true,
};

function Probe() {
  const location = useLocation();
  return <output data-testid="address">{location.pathname + location.search}</output>;
}

function renderPage(url = '/integrations') {
  return renderRoute(
    '/integrations',
    url,
    <>
      <IntegrationsPage />
      <Probe />
    </>,
  );
}

describe('IntegrationsPage', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
    setToken('t', true);
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('describes coming soon cards by their availability and offers no action', async () => {
    stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [GOOGLE] },
    });

    renderPage();

    const google = (await screen.findByRole('heading', { name: 'Google' })).closest('li');
    expect(google).not.toBeNull();
    expect(within(google as HTMLElement).getByText('mai@example.com')).toBeInTheDocument();
    expect(within(google as HTMLElement).getByRole('button', { name: 'Manage' })).toBeInTheDocument();
    const gmail = screen.getByRole('article', { name: 'Gmail' });
    expect(gmail).toHaveAccessibleDescription('Coming soon');
    expect(within(gmail).queryByRole('button')).toBeNull();
    expect(screen.getByRole('button', { name: 'All (4)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Connected (1)' })).toBeInTheDocument();
    await userEvent.type(screen.getByRole('searchbox'), 'gmail');
    expect(screen.getByRole('button', { name: 'All (1)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Connected (0)' })).toBeInTheDocument();
  });

  it('reads the Google result once and clears it from the address', async () => {
    stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [GOOGLE] },
    });

    renderPage('/integrations?connector=google&result=connected');

    expect(await screen.findByText('Google is connected.')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByTestId('address')).toHaveTextContent(/^\/integrations$/));
  });

  it('puts the usage switch back when the server refuses the change', async () => {
    let usage: FakeReply = { status: 503, body: { status: 503, detail: 'Google is turned off.' } };
    const calls = stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [GOOGLE] },
      [USAGE]: () => usage,
    });
    const user = userEvent.setup();

    renderPage();
    const toggle = await screen.findByRole('switch', { name: 'Use Google in runs' });
    expect(toggle).toHaveAttribute('aria-checked', 'true');
    await user.click(toggle);

    expect(await screen.findByText('Google is turned off.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PATCH')?.body).toEqual({ usageEnabled: false });
    await waitFor(() =>
      expect(screen.getByRole('switch', { name: 'Use Google in runs' })).toHaveAttribute(
        'aria-checked',
        'true',
      ),
    );
    usage = { status: 200, body: { ...GOOGLE, usageEnabled: false } };
  });

  it('says the connections could not load and retries only that read', async () => {
    let list: FakeReply = { status: 500, body: { status: 500, detail: 'boom' } };
    const calls = stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: () => list,
    });
    const user = userEvent.setup();

    renderPage();
    expect(await screen.findByText('Your connections could not be loaded.')).toBeInTheDocument();
    list = { status: 200, body: [] };
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('heading', { name: 'Telegram' })).toBeInTheDocument();
    expect(calls.filter((call) => call.path === '/api/v1/connectors/directory')).toHaveLength(1);
  });

  it('offers the placeholder chat while the server sends a null default chat', async () => {
    stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [TELEGRAM] },
      [TELEGRAM_READ]: {
        status: 200,
        body: {
          state: 'awaiting_chat',
          botUsername: 'nodi_bot',
          chats: [{ id: 42, title: 'Team' }],
          defaultChatId: null,
        },
      },
    });
    const user = userEvent.setup();

    renderPage();
    const telegram = (await screen.findByRole('heading', { name: 'Telegram' })).closest('li');
    await user.click(within(telegram as HTMLElement).getByRole('button', { name: 'Manage' }));

    const select = await screen.findByRole('combobox', { name: 'Default chat' });
    expect(within(select).getByRole('option', { name: 'Choose a chat' })).toBeInTheDocument();
    expect(select).toHaveValue('');
  });

  it('closes the Telegram dialog when its bot is removed elsewhere', async () => {
    let list: FakeReply = { status: 200, body: [TELEGRAM] };
    stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: () => list,
      [TELEGRAM_READ]: {
        status: 200,
        body: { state: 'ready', botUsername: 'nodi_bot', chats: [], defaultChatId: null },
      },
      [TELEGRAM_USAGE]: () => {
        list = { status: 200, body: [] };
        return { status: 404, body: { status: 404, detail: 'Not connected.' } };
      },
    });
    const user = userEvent.setup();

    renderPage();
    const telegram = (await screen.findByRole('heading', { name: 'Telegram' })).closest('li');
    await user.click(within(telegram as HTMLElement).getByRole('button', { name: 'Manage' }));
    const dialog = await screen.findByRole('dialog', { name: 'Telegram', hidden: true });
    await user.click(await within(dialog).findByRole('switch', { name: 'Use Telegram in runs' }));

    await waitFor(() => expect(screen.queryAllByRole('switch', { name: 'Use Telegram in runs' })).toHaveLength(0));
    expect(screen.queryByLabelText('Bot token')).toBeNull();
  });

  it('sends the Telegram token once and leaves the field empty', async () => {
    const calls = stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [] },
      [TELEGRAM_CONNECT]: { status: 400, body: { status: 400, detail: 'The token was rejected.' } },
    });
    const user = userEvent.setup();

    renderPage();
    const telegram = (await screen.findByRole('heading', { name: 'Telegram' })).closest('li');
    await user.click(within(telegram as HTMLElement).getByRole('button', { name: 'Connect' }));
    const field = await screen.findByLabelText('Bot token');
    await user.type(field, '123:secret');
    await user.click(screen.getByRole('button', { name: 'Connect bot' }));

    expect(await screen.findByText('The token was rejected.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ botToken: '123:secret' });
    expect(screen.getByLabelText('Bot token')).toHaveValue('');
  });

  describe('Slack', () => {
    const SLACK_ENTRY = { key: 'slack', label: 'Slack', auth: 'webhook', state: 'available' };
    const SLACK = {
      provider: 'slack',
      kind: 'slack',
      state: 'connected',
      account: '#ops',
      usageEnabled: true,
    };
    const CONNECT = 'POST /api/v1/connectors/slack/connect';
    const WEBHOOK = 'https://hooks.slack.com/services/T0/B0/notReal';

    async function openForm(user: ReturnType<typeof userEvent.setup>) {
      renderPage();
      const slack = (await screen.findByRole('heading', { name: 'Slack' })).closest('li');
      await user.click(within(slack as HTMLElement).getByRole('button', { name: 'Connect' }));
      await user.type(await screen.findByLabelText('Webhook address'), WEBHOOK);
      await user.type(screen.getByLabelText('Name (optional)'), '#ops');
      await user.click(screen.getByRole('button', { name: 'Connect Slack' }));
    }

    it('sends the webhook once, then shows only the name and a way to disconnect', async () => {
      let list: FakeReply = { status: 200, body: [] };
      const calls = stubApi({
        [DIRECTORY]: { status: 200, body: [SLACK_ENTRY] },
        [LIST]: () => list,
        [CONNECT]: () => {
          list = { status: 200, body: [SLACK] };
          return { status: 200, body: { provider: 'slack', label: '#ops', usageEnabled: true } };
        },
      });
      const user = userEvent.setup();

      await openForm(user);

      const dialog = await screen.findByRole('dialog', { name: 'Slack', hidden: true });
      expect(await within(dialog).findByText('#ops')).toBeInTheDocument();
      expect(within(dialog).queryByLabelText('Webhook address')).toBeNull();
      expect(within(dialog).getByRole('button', { name: /Disconnect/ })).toBeInTheDocument();
      expect(document.body).not.toHaveTextContent('hooks.slack.com');
      expect(calls.filter((call) => call.method === 'POST').map((call) => call.body)).toEqual([
        { webhookUrl: WEBHOOK, label: '#ops' },
      ]);
    });

    it('shows the refusal and leaves the address field empty', async () => {
      stubApi({
        [DIRECTORY]: { status: 200, body: [SLACK_ENTRY] },
        [LIST]: { status: 200, body: [] },
        [CONNECT]: { status: 400, body: { status: 400, detail: 'Not a Slack webhook.' } },
      });
      const user = userEvent.setup();

      await openForm(user);

      expect(await screen.findByText('Not a Slack webhook.')).toBeInTheDocument();
      expect(screen.getByLabelText('Webhook address')).toHaveValue('');
    });
  });
});
