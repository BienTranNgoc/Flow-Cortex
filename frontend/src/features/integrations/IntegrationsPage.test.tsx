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

  it('shows one card per catalogue entry, with coming soon cards offering no action', async () => {
    stubApi({
      [DIRECTORY]: { status: 200, body: ENTRIES },
      [LIST]: { status: 200, body: [GOOGLE] },
    });

    renderPage();

    const google = (await screen.findByRole('heading', { name: 'Google' })).closest('li');
    expect(google).not.toBeNull();
    expect(within(google as HTMLElement).getByText('mai@example.com')).toBeInTheDocument();
    expect(within(google as HTMLElement).getByRole('button', { name: 'Manage' })).toBeInTheDocument();
    const gmail = screen.getByRole('group', { name: 'Gmail' });
    expect(gmail).toHaveAttribute('aria-disabled', 'true');
    expect(within(gmail).queryByRole('button')).toBeNull();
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
});
