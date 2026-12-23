import { setToken, type DubRuleResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { WordingMemoryPage } from './WordingMemoryPage';

const LIST = 'GET /api/v1/dub-rules';
const SAVE = 'POST /api/v1/dub-rules';
const EMPTY = 'Nothing remembered yet. Edit a line, approve the video, and choose Remember.';

function rule(id: string, zh: string, vi: string, declined = false): DubRuleResponse {
  return { id, zh, vi, declined, createdAt: '2026-12-23T12:00:00Z' };
}

const FAMILY = rule('d1', '家人们', 'cả nhà ơi');
const GOODS = rule('d2', '东西', 'món đồ');
const FRIEND = rule('d3', '闺蜜', 'chị đẹp', true);

const list = (...rules: DubRuleResponse[]): FakeReply => ({ status: 200, body: rules });
const refusal = (status: number, extra: object = {}): FakeReply => ({
  status,
  body: { status, ...extra },
});

/** jsdom has no `showModal`/`close`. */
function stubModalDialog() {
  const proto = HTMLDialogElement.prototype as unknown as Record<string, unknown>;
  proto.showModal = function (this: HTMLDialogElement) {
    this.setAttribute('open', '');
  };
  proto.close = function (this: HTMLDialogElement) {
    this.removeAttribute('open');
    this.dispatchEvent(new Event('close'));
  };
  return () => {
    delete proto.showModal;
    delete proto.close;
  };
}

function open(routes: Record<string, Handler>) {
  const calls = stubApi(routes);
  renderRoute('/', '/', <WordingMemoryPage />);
  return calls;
}

const button = (name: string) => screen.getByRole('button', { name });
const deleteButton = ({ zh, vi }: DubRuleResponse) => button(`Delete ${zh} → ${vi}`);
const heading = () => screen.getByRole('heading', { name: 'Wording memory' });

async function fillIn(user: ReturnType<typeof userEvent.setup>, zh: string, vi: string) {
  await user.click(await screen.findByRole('button', { name: 'Add wording' }));
  expect(screen.getByLabelText('Chinese phrase')).toHaveFocus();
  if (zh) await user.type(screen.getByLabelText('Chinese phrase'), zh);
  if (vi) await user.type(screen.getByLabelText('Your wording'), vi);
}

describe('WordingMemoryPage', () => {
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

  it('says it is loading, then that nothing is remembered yet', async () => {
    open({ [LIST]: list() });

    expect(screen.getByText('Loading your wording…')).toBeInTheDocument();
    expect(await screen.findByText(EMPTY)).toBeInTheDocument();
    expect(screen.queryByText('Loading your wording…')).not.toBeInTheDocument();
    expect(button('Add wording')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Not suggested again' })).toBeNull();
  });

  it('lists what is remembered apart from what was declined', async () => {
    open({ [LIST]: list(FAMILY, FRIEND) });

    const remembered = await screen.findByRole('list', { name: 'Remembered wording' });
    expect(within(remembered).getAllByRole('listitem')).toHaveLength(1);
    expect(remembered).toHaveTextContent('家人们');
    expect(remembered).toHaveTextContent('cả nhà ơi');
    expect(remembered.querySelector('time')).toHaveAttribute('datetime', FAMILY.createdAt);
    const declined = screen.getByRole('list', { name: 'Not suggested again' });
    expect(declined).toHaveTextContent('chị đẹp');
    expect(screen.queryByText(EMPTY)).not.toBeInTheDocument();
  });

  it('offers another try when the list cannot be read', async () => {
    const user = userEvent.setup();
    let reply = refusal(500);
    open({ [LIST]: () => reply });

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't load your wording.");
    reply = list(FAMILY);
    await user.click(button('Try again'));

    expect(await screen.findByRole('listitem')).toHaveTextContent('cả nhà ơi');
    await waitFor(() => expect(heading()).toHaveFocus());
  });

  it('adds a wording and gives the focus back', async () => {
    const user = userEvent.setup();
    const calls = open({ [LIST]: list(GOODS), [SAVE]: { status: 200, body: FAMILY } });

    await fillIn(user, ' 家人们 ', 'cả nhà ơi');
    expect(screen.getByLabelText('Your wording')).toHaveAccessibleDescription(
      "Don't save prices, product names or offers.",
    );
    await user.click(button('Save'));

    expect(
      await screen.findByText('Remembered. Used in videos you start from now on.'),
    ).toHaveAttribute('role', 'status');
    expect(
      screen.getAllByRole('listitem').map((item) => item.querySelector('dd')?.textContent),
    ).toEqual(['家人们', '东西']);
    expect(button('Add wording')).toHaveFocus();
    expect(calls.at(-1)?.body).toEqual({ zh: '家人们', vi: 'cả nhà ơi' });
  });

  it('closes the form on Cancel without saving', async () => {
    const user = userEvent.setup();
    const calls = open({ [LIST]: list() });

    await fillIn(user, '家人们', '');
    await user.click(button('Cancel'));

    expect(screen.queryByLabelText('Chinese phrase')).not.toBeInTheDocument();
    expect(button('Add wording')).toHaveFocus();
    expect(calls).toHaveLength(1);
  });

  it('asks before replacing the wording of a phrase, and keeps one entry for it', async () => {
    const user = userEvent.setup();
    const replies = [
      refusal(409, { detail: 'Already remembered as "cả nhà ơi".' }),
      { status: 200, body: rule('d9', '家人们', 'mọi người ơi') },
    ];
    const calls = open({ [LIST]: list(FAMILY), [SAVE]: () => replies.shift() ?? refusal(500) });

    await fillIn(user, '家人们', 'mọi người ơi');
    await user.click(button('Save'));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Already remembered as "cả nhà ơi".',
    );
    await user.click(button('Replace'));

    expect(
      await screen.findByText('Replaced. Used in videos you start from now on.'),
    ).toBeInTheDocument();
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    expect(screen.getByRole('listitem')).toHaveTextContent('mọi người ơi');
    expect(calls.at(-1)?.body).toEqual({ zh: '家人们', vi: 'mọi người ơi', replace: true });
  });

  it('asks again after the wording was changed instead of replacing', async () => {
    const user = userEvent.setup();
    open({ [LIST]: list(FAMILY), [SAVE]: refusal(409, { detail: 'Already remembered.' }) });

    await fillIn(user, '家人们', 'mọi người');
    await user.click(button('Save'));
    await screen.findByRole('button', { name: 'Replace' });
    await user.type(screen.getByLabelText('Your wording'), ' ơi');

    expect(button('Save')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it.each<[string, string, string]>([
    [
      'WORDING_NOT_ALLOWED',
      "This looks like a price, number or name. Those change between videos, so they can't be saved.",
      'Your wording',
    ],
    [
      'WORDING_LENGTH',
      'Use a Chinese phrase of 2 to 12 characters and wording of up to 40 characters.',
      'Chinese phrase',
    ],
  ])('explains %s at the field and leaves the list as it was', async (code, text, field) => {
    const user = userEvent.setup();
    open({ [LIST]: list(FAMILY), [SAVE]: refusal(422, { code }) });

    await fillIn(user, '这款锅', '199k');
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    const input = screen.getByLabelText(field);
    expect(input).toHaveFocus();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAccessibleDescription(expect.stringContaining(text));
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
  });

  it.each<[string, FakeReply, string, string]>([
    [
      'the memory is full',
      refusal(422, { code: 'MEMORY_FULL' }),
      'Your memory is full (200). Delete one to add another.',
      'Save',
    ],
    ['the server fails', refusal(500), "Couldn't save. Nothing was remembered.", 'Try again'],
  ])('keeps what was typed when %s', async (_, reply, text, label) => {
    const user = userEvent.setup();
    open({ [LIST]: list(FAMILY), [SAVE]: reply });

    await fillIn(user, '东西', 'món đồ');
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(button(label)).toHaveFocus();
    expect(screen.getByLabelText('Your wording')).toHaveValue('món đồ');
  });

  it('refuses an empty field without asking the server', async () => {
    const user = userEvent.setup();
    const calls = open({ [LIST]: list() });

    await fillIn(user, '家人们', '');
    await user.click(button('Save'));

    expect(screen.getByRole('alert')).toHaveTextContent('Use a Chinese phrase of 2 to 12');
    expect(screen.getByLabelText('Your wording')).toHaveFocus();
    expect(calls).toHaveLength(1);
  });

  it('deletes by keyboard after a confirmation and moves to the next entry, then to the heading', async () => {
    const user = userEvent.setup();
    const calls = open({
      [LIST]: list(FAMILY, FRIEND),
      'DELETE /api/v1/dub-rules/d1': { status: 204 },
      'DELETE /api/v1/dub-rules/d3': { status: 204 },
    });

    await screen.findByRole('list', { name: 'Remembered wording' });
    deleteButton(FAMILY).focus();
    await user.keyboard('{Enter}');
    const dialog = screen.getByRole('dialog', { name: 'Delete this wording?' });
    expect(dialog).toHaveTextContent('家人们 → cả nhà ơi');
    expect(dialog).toHaveTextContent("Videos you already made won't change.");
    expect(within(dialog).getByRole('button', { name: 'Cancel' })).toHaveFocus();
    await user.tab();
    await user.keyboard('{Enter}');

    expect(await screen.findByText('Deleted.')).toHaveAttribute('role', 'status');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(deleteButton(FRIEND)).toHaveFocus());
    expect(screen.getAllByRole('listitem')).toHaveLength(1);

    await user.click(deleteButton(FRIEND));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(heading()).toHaveFocus());
    expect(screen.queryByRole('listitem')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'DELETE')).toHaveLength(2);
  });

  it('keeps the entry on Cancel', async () => {
    const user = userEvent.setup();
    const calls = open({ [LIST]: list(FAMILY) });

    await screen.findByRole('list', { name: 'Remembered wording' });
    await user.click(deleteButton(FAMILY));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));

    expect(deleteButton(FAMILY)).toHaveFocus();
    expect(calls).toHaveLength(1);
  });

  it('counts an entry that is already gone as deleted, and says when a deletion failed', async () => {
    const user = userEvent.setup();
    let reply = refusal(500);
    open({ [LIST]: list(FAMILY), 'DELETE /api/v1/dub-rules/d1': () => reply });
    const confirm = async () => {
      await user.click(deleteButton(FAMILY));
      await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete' }));
    };

    await screen.findByRole('list', { name: 'Remembered wording' });
    await confirm();
    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't delete this wording.");
    expect(screen.getByRole('listitem')).toBeInTheDocument();

    reply = refusal(404);
    await confirm();
    expect(await screen.findByText('Deleted.')).toBeInTheDocument();
    expect(await screen.findByText(EMPTY)).toBeInTheDocument();
  });
});
