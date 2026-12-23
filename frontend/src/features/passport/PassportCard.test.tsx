import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { PassportCard } from './PassportCard';

const PATH = '/api/v1/runs/r1/passport';
const URL = 'https://calm-river.trycloudflare.com/p/abc';
const NONE: FakeReply = { status: 404, body: { status: 404 } };

function owner(overrides: object = {}): FakeReply {
  return {
    status: 200,
    body: {
      code: 'abc',
      url: URL,
      qr: 'data:image/svg+xml;base64,PHN2Zy8+',
      enabled: true,
      showLines: false,
      createdAt: '2026-12-23T12:42:00Z',
      ...overrides,
    },
  };
}

/** jsdom has no `showModal`/`close`; Escape fires `cancel` as a browser does for a modal dialog. */
function stubModalDialog() {
  const proto = HTMLDialogElement.prototype as unknown as Record<string, unknown>;
  proto.showModal = function (this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  proto.close = function (this: HTMLDialogElement) {
    this.removeAttribute('open');
    this.dispatchEvent(new Event('close'));
  };
  const onEscape = (event: KeyboardEvent) => {
    if (event.key === 'Escape') {
      document
        .querySelector('dialog[open]')
        ?.dispatchEvent(new Event('cancel', { cancelable: true }));
    }
  };
  document.addEventListener('keydown', onEscape);
  return () => {
    document.removeEventListener('keydown', onEscape);
    delete proto.showModal;
    delete proto.close;
  };
}

function open(routes: Record<string, Handler>) {
  const calls = stubApi(
    Object.fromEntries(
      Object.entries(routes).map(([method, reply]) => [`${method} ${PATH}`, reply]),
    ),
  );
  renderRoute('/', '/', <PassportCard runId="r1" />);
  return calls;
}

const button = (name: string) => screen.getByRole('button', { name });

describe('PassportCard', () => {
  let restore: () => void;
  beforeEach(() => {
    setToken('t', true);
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('says what others will see, keeps the lines private by default and creates one passport', async () => {
    const user = userEvent.setup();
    let answer: (reply: FakeReply) => void = () => {};
    const calls = open({
      GET: NONE,
      POST: () => new Promise<FakeReply>((resolve) => (answer = resolve)),
    });

    await user.click(await screen.findByRole('button', { name: 'Create passport' }));
    const dialog = screen.getByRole('dialog', { name: 'Create a passport?' });
    expect(dialog).toHaveTextContent(
      'Anyone with the link can see how many lines kept the AI draft and how many were changed, the voice, the length and the export time.',
    );
    expect(within(dialog).getByRole('checkbox', { name: /show every line/ })).not.toBeChecked();
    expect(button('Cancel')).toHaveFocus();
    await user.dblClick(button('Create'));
    expect(button('Creating…')).toHaveAttribute('aria-busy', 'true');
    answer(owner());

    expect(await screen.findByText(URL)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('The passport is ready.');
    expect(screen.getByRole('heading', { name: 'Video passport' })).toHaveFocus();
    expect(calls.filter((call) => call.method === 'POST')).toEqual([
      { method: 'POST', path: PATH, body: { showLines: false } },
    ]);
    const init = vi.mocked(fetch).mock.calls.at(-1)?.[1];
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer t');
  });

  it('sends the choice to show the lines', async () => {
    const user = userEvent.setup();
    const calls = open({ GET: NONE, POST: owner({ showLines: true }) });

    await user.click(await screen.findByRole('button', { name: 'Create passport' }));
    await user.click(screen.getByRole('checkbox'));
    await user.click(button('Create'));

    expect(await screen.findByText(/Lines: shown to viewers/)).toBeInTheDocument();
    expect(calls.at(-1)?.body).toEqual({ showLines: true });
  });

  it.each([
    [{ enabled: false }, 'This video already has a passport, and it is off.'],
    [{ showLines: true }, 'This video already has a passport. Its lines are shown to viewers.'],
  ])('says what an existing passport with %j is like', async (settings, message) => {
    const user = userEvent.setup();
    open({ GET: NONE, POST: owner(settings) });

    await user.click(await screen.findByRole('button', { name: 'Create passport' }));
    await user.click(button('Create'));

    expect(await screen.findByText(message)).toBe(screen.getByRole('status'));
  });

  it('closes on Escape without creating and gives focus back', async () => {
    const user = userEvent.setup();
    const calls = open({ GET: NONE });

    await user.click(await screen.findByRole('button', { name: 'Create passport' }));
    await user.keyboard('{Escape}');

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(button('Create passport')).toHaveFocus();
    expect(calls).toHaveLength(1);
  });

  it.each<[string, FakeReply, string]>([
    [
      'a server fault',
      { status: 500, body: { status: 500, detail: 'boom' } },
      'The passport could not be created. Your video is not affected.',
    ],
    [
      'a missing file',
      { status: 409, body: { status: 409, detail: 'The exported file is no longer available.' } },
      'The exported file is no longer available.',
    ],
  ])(
    'says why nothing was created after %s and lets the owner try again',
    async (_, reply, text) => {
      const user = userEvent.setup();
      open({ GET: NONE, POST: reply });

      await user.click(await screen.findByRole('button', { name: 'Create passport' }));
      await user.click(button('Create'));

      expect(await screen.findByRole('alert')).toHaveTextContent(text);
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(button('Create passport')).toHaveFocus();
    },
  );

  it('shows the QR code with a text alternative, copies the link and opens it', async () => {
    const user = userEvent.setup();
    open({ GET: owner() });

    expect(
      await screen.findByRole('img', { name: "QR code that opens this video's passport" }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open passport in a new tab' })).toHaveAttribute(
      'href',
      URL,
    );
    expect(screen.queryByText(/opens only on this computer/)).not.toBeInTheDocument();

    await user.click(button('Copy link'));
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Link copied.'));
    expect(await navigator.clipboard.readText()).toBe(URL);
  });

  it('says so when the browser refuses to copy', async () => {
    const user = userEvent.setup();
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'));
    open({ GET: owner() });

    await user.click(await screen.findByRole('button', { name: 'Copy link' }));

    await waitFor(() =>
      expect(screen.getByRole('status')).toHaveTextContent("Couldn't copy the link."),
    );
  });

  it('warns about a link that only this computer or network can open', async () => {
    open({ GET: owner({ url: 'http://192.168.1.5:5173/p/abc' }) });

    expect(await screen.findByText(/opens only on this computer or this network/)).toBeVisible();
  });

  it('says there is no link while no public address is set', async () => {
    open({ GET: owner({ url: null, qr: null }) });

    expect(await screen.findByText(/There is no link yet/)).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Copy link' })).not.toBeInTheDocument();
  });

  it('shows and hides the lines', async () => {
    const user = userEvent.setup();
    let showLines = false;
    const calls = open({
      GET: owner(),
      PATCH: () => {
        showLines = !showLines;
        return owner({ showLines });
      },
    });

    await user.click(await screen.findByRole('button', { name: 'Show lines' }));
    await user.click(await screen.findByRole('button', { name: 'Hide lines' }));

    expect(await screen.findByRole('button', { name: 'Show lines' })).toHaveFocus();
    expect(calls.filter((call) => call.method === 'PATCH').map((call) => call.body)).toEqual([
      { showLines: true },
      { showLines: false },
    ]);
  });

  it('switches off only after a confirmation, and on again', async () => {
    const user = userEvent.setup();
    let enabled = true;
    const calls = open({
      GET: owner(),
      PATCH: () => {
        enabled = !enabled;
        return owner({ enabled });
      },
    });

    await user.click(await screen.findByRole('button', { name: 'Switch off' }));
    const dialog = screen.getByRole('dialog', { name: 'Switch off this passport?' });
    expect(dialog).toHaveTextContent('keep what they saw');
    expect(button('Keep it on')).toHaveFocus();
    expect(calls).toHaveLength(1);
    await user.click(within(dialog).getByRole('button', { name: 'Switch off' }));

    expect(await screen.findByText('Off.')).toBeInTheDocument();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Video passport' })).toHaveFocus();

    await user.click(button('Switch on'));
    expect(await screen.findByRole('img')).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'PATCH').map((call) => call.body)).toEqual([
      { enabled: false },
      { enabled: true },
    ]);
  });

  it('keeps the passport as it was when a change fails', async () => {
    const user = userEvent.setup();
    open({ GET: owner(), PATCH: { status: 500, body: { status: 500 } } });

    await user.click(await screen.findByRole('button', { name: 'Show lines' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not change the passport.');
    expect(screen.getByText(/Lines: hidden/)).toBeInTheDocument();
  });

  it('offers another try when the passport cannot be read', async () => {
    const user = userEvent.setup();
    let reply: FakeReply = { status: 500, body: { status: 500 } };
    open({ GET: () => reply });

    expect(await screen.findByRole('alert')).toHaveTextContent('Your video is not affected.');
    reply = NONE;
    await user.click(button('Try again'));
    expect(await screen.findByRole('button', { name: 'Create passport' })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('heading', { name: 'Video passport' })).toHaveFocus(),
    );
  });
});
