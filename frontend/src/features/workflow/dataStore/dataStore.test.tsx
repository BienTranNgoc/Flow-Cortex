import type { WorkflowResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type Handler } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { DataStorePanel } from './DataStorePanel';
import { isValidKey, toEntryText, toValueText } from './entryValue';

const WORKFLOW: WorkflowResponse = {
  id: 'w1',
  name: 'Captions',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  owned: true,
  bookmarked: false,
  forkCount: 0,
  startInput: 'text',
  inputFields: [],
  steps: [],
};
const DATA = '/api/v1/workflows/w1/data';
const T1 = '2026-12-23T01:00:00.000001Z';
const T2 = '2026-12-23T02:00:00.000002Z';
const summary = (key: string, readableByRunners = false) => ({
  key,
  dataType: 'text',
  sizeBytes: 5,
  readableByRunners,
  createdAt: T1,
  updatedAt: T1,
});
const entry = (value: string, updatedAt = T1) => ({
  ...summary('tone'),
  value,
  valueText: JSON.stringify(value),
  updatedAt,
});
const ok = (body: unknown) => ({ status: 200, body });
const list = (...entries: unknown[]) => ok({ entries, maxKeys: 3, maxValueBytes: 524288 });
const CONFLICT = {
  status: 409,
  body: { status: 409, code: 'DATA_STORE_CONFLICT', detail: 'Changed somewhere else' },
};

function open(routes: Record<string, Handler>, workflow = WORKFLOW, adVideo = false) {
  const calls = stubApi(routes);
  const { queryClient } = renderRoute(
    '/workflows/:id',
    '/workflows/w1',
    <DataStorePanel workflow={workflow} adVideo={adVideo} />,
  );
  return { calls, queryClient, user: userEvent.setup() };
}
const bodyOf = (calls: { method: string; body: unknown }[], method: string) =>
  calls.filter((call) => call.method === method).at(-1)?.body;

describe('workflow data store', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it.each([
    ['a member who does not own the workflow', { ...WORKFLOW, owned: false }, false],
    ['the Ad Video workflow', WORKFLOW, true],
  ])('shows and reads nothing for %s', async (_case, workflow, adVideo) => {
    const { calls, queryClient } = open({}, workflow, adVideo);
    await settled(queryClient);

    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('lists the entries with the limits and filters them by key', async () => {
    const { user } = open({ [`GET ${DATA}`]: list(summary('tone', true), summary('brand')) });

    expect(await screen.findByText(/2 of 3 entries used\. .* 512 KB/)).toBeInTheDocument();
    expect(screen.getByText("Others' runs can read it")).toBeInTheDocument();
    expect(screen.getByText('Only your runs can read it')).toBeInTheDocument();

    await user.type(screen.getByRole('searchbox', { name: 'Search by key' }), 'BRA');
    expect(screen.getAllByRole('listitem')).toHaveLength(1);
    await user.type(screen.getByRole('searchbox', { name: 'Search by key' }), 'zz');
    await user.click(screen.getByRole('button', { name: 'Clear search' }));
    expect(screen.getAllByRole('listitem')).toHaveLength(2);
  });

  it('offers a retry when the list cannot be read, then says the store is empty', async () => {
    let failing = true;
    const { user } = open({
      [`GET ${DATA}`]: () => (failing ? { status: 500, body: { status: 500 } } : list()),
    });

    expect(await screen.findByText('Could not load the data store.')).toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('No entries yet.')).toBeInTheDocument();
  });

  it('offers no new entry once the store is full', async () => {
    open({ [`GET ${DATA}`]: list(summary('a'), summary('b'), summary('c')) });

    expect(await screen.findByRole('button', { name: 'Add entry' })).toBeDisabled();
    expect(screen.getByText(/The store is full/)).toBeInTheDocument();
  });

  it('adds an entry only when no one has added that key meanwhile', async () => {
    const { calls, user } = open({
      [`GET ${DATA}`]: list(),
      [`PUT ${DATA}/tone`]: ok(entry('calm')),
    });
    await user.click(await screen.findByRole('button', { name: 'Add entry' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add an entry' });
    const readable = within(dialog).getByRole('switch', {
      name: 'Runs started by others may read this entry',
    });
    expect(readable).not.toBeChecked();

    await user.type(within(dialog).getByLabelText('Key'), 'a b');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(within(dialog).getByLabelText('Key')).toBeInvalid();
    expect(bodyOf(calls, 'PUT')).toBeUndefined();

    await user.clear(within(dialog).getByLabelText('Key'));
    await user.type(within(dialog).getByLabelText('Key'), 'tone');
    await user.type(within(dialog).getByLabelText('Value'), 'calm');
    await user.click(readable);
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Entry saved.')).toBeInTheDocument();
    expect(bodyOf(calls, 'PUT')).toEqual({
      valueText: '"calm"',
      dataType: 'text',
      readableByRunners: true,
      expectedUpdatedAt: null,
    });
  });

  it('refuses text that is not JSON for a JSON entry before sending it', async () => {
    const { calls, user } = open({ [`GET ${DATA}`]: list() });
    await user.click(await screen.findByRole('button', { name: 'Add entry' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add an entry' });

    await user.type(within(dialog).getByLabelText('Key'), 'k');
    await user.selectOptions(within(dialog).getByLabelText('Type'), 'json');
    await user.type(within(dialog).getByLabelText('Value'), 'not json');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(within(dialog).getByText(/This is not valid JSON/)).toBeInTheDocument();
    expect(within(dialog).getByLabelText('Value')).toHaveFocus();
    expect(bodyOf(calls, 'PUT')).toBeUndefined();
  });

  it('keeps the typed text on a conflict and saves over the current version only once it was loaded', async () => {
    let current = entry('old');
    let reply: { status: number; body: unknown } = CONFLICT;
    const { calls, user } = open({
      [`GET ${DATA}`]: list(summary('tone')),
      [`GET ${DATA}/tone`]: () => ok(current),
      [`PUT ${DATA}/tone`]: () => reply,
    });
    await user.click(await screen.findByRole('button', { name: 'Edit tone' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit tone' });
    const value = await within(dialog).findByLabelText('Value');
    expect(value).toHaveValue('old');
    expect(within(dialog).getByLabelText('Key')).toHaveAttribute('readonly');

    await user.clear(value);
    await user.type(value, 'mine');
    current = entry('theirs', T2);
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await within(dialog).findByText('Changed somewhere else')).toBeInTheDocument();
    expect(value).toHaveValue('mine');
    expect(bodyOf(calls, 'PUT')).toMatchObject({ expectedUpdatedAt: T1 });

    await user.click(within(dialog).getByRole('button', { name: 'Load the current version' }));
    await waitFor(() => expect(value).toHaveValue('theirs'));
    reply = ok(current);
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Entry saved.')).toBeInTheDocument();
    expect(bodyOf(calls, 'PUT')).toMatchObject({ valueText: '"theirs"', expectedUpdatedAt: T2 });
  });

  it('asks before a delete and sends the version it asked about', async () => {
    const { calls, user } = open({
      [`GET ${DATA}`]: list(summary('tone')),
      [`DELETE ${DATA}/tone`]: { status: 204 },
    });
    await user.click(await screen.findByRole('button', { name: 'Delete tone' }));
    expect(calls.some((call) => call.method === 'DELETE')).toBe(false);

    const dialog = screen.getByRole('dialog', { name: 'Delete tone?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete entry' }));

    expect(await screen.findByText('Entry deleted.')).toBeInTheDocument();
    const urls = vi.mocked(fetch).mock.calls.map(([url]) => String(url));
    expect(urls).toContain(`${DATA}/tone?expectedUpdatedAt=${encodeURIComponent(T1)}`);
  });

  it('keeps the question open with the reason when a delete is refused', async () => {
    const { user } = open({
      [`GET ${DATA}`]: list(summary('tone')),
      [`DELETE ${DATA}/tone`]: CONFLICT,
    });
    await user.click(await screen.findByRole('button', { name: 'Delete tone' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete tone?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete entry' }));

    expect(await within(dialog).findByText('Changed somewhere else')).toBeInTheDocument();
  });
});

describe('entry values', () => {
  const json = (valueText: string, dataType = 'json') => ({
    value: null,
    valueText,
    dataType,
    readableByRunners: false,
  });

  it('lays JSON out, unless that would change a number', () => {
    expect(toEntryText(json('{"a":1}'))).toEqual({ text: '{\n  "a": 1\n}', raw: false });
    const long = '{"v":1.00,"w":12345678901234567890}';
    expect(toEntryText(json(long))).toEqual({ text: long, raw: false });
    expect(toValueText({ text: long, raw: false })).toBe(long);
  });

  it('edits a text entry as plain text, and one that holds no string as JSON', () => {
    expect(toEntryText(json('"line\\ntwo"', 'text'))).toEqual({ text: 'line\ntwo', raw: true });
    expect(toEntryText(json('[1]', 'text')).raw).toBe(false);
    expect(toValueText({ text: '{', raw: false })).toBeNull();
  });

  it('knows the key rule', () => {
    expect(['a', 'a.b-c_9'].every(isValidKey)).toBe(true);
    expect(['', '.', '..', 'a b', 'é', 'k'.repeat(101)].some(isValidKey)).toBe(false);
  });
});
