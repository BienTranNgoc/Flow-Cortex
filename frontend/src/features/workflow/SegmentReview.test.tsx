import { setToken } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { ApprovalPanel } from './ApprovalPanel';

const APPROVE = 'POST /api/v1/review-tasks/t1/approve';
const REJECT = 'POST /api/v1/review-tasks/t1/reject';
const SEGMENTS = [
  { index: 1, startMs: 500, endMs: 3100, zh: '大家好', vi: 'Xin chào' },
  {
    index: 2,
    startMs: 5000,
    endMs: 9800,
    zh: '欢迎来到我的频道',
    vi: 'Chào mừng đến kênh của tôi',
  },
];
const DUB_TASK = {
  id: 't1',
  runId: 'r1',
  runStepId: 's2',
  reviewType: 'APPROVAL_CHECKPOINT',
  status: 'pending',
  originalPayload: JSON.stringify({ segments: SEGMENTS }),
};
const OVER_LIMIT = 'This line may be read faster or cut to fit its time.';
const CONFIRM_TEXT = "This ends the run. To dub this video again you'll upload it again.";

function refusal(status: number, detail: string, extra: Record<string, unknown> = {}) {
  return { status, body: { status, detail, ...extra } };
}

function renderDub(decisions: Record<string, Handler> = {}, task: object = DUB_TASK) {
  const calls = stubApi({
    'GET /api/v1/runs/r1/review-tasks': { status: 200, body: [task] },
    ...decisions,
  });
  const view = renderRoute('/', '/', <ApprovalPanel runId="r1" />);
  return { calls, view };
}

function approvals(calls: { path: string; body: unknown }[]) {
  return calls.filter((call) => call.path.endsWith('/approve'));
}

describe('ApprovalPanel — a dub review', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    setToken('t', true);
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows each segment as a time range, a read-only Chinese line and an editable Vietnamese line', async () => {
    renderDub();

    const first = await screen.findByLabelText('Vietnamese line 1');
    const second = screen.getByLabelText('Vietnamese line 2');
    expect(first).toHaveValue('Xin chào');
    expect(second).toHaveValue('Chào mừng đến kênh của tôi');

    const lines = screen.getAllByRole('listitem');
    expect(lines).toHaveLength(2);
    expect(lines[0]).toHaveTextContent('Line 1 · 0:00.5 – 0:03.1');
    expect(lines[1]).toHaveTextContent('Line 2 · 0:05.0 – 0:09.8');
    expect(within(lines[0]!).getByText('大家好').tagName).toBe('P');
    expect(within(lines[0]!).getAllByRole('textbox')).toEqual([first]);
    expect(first).toHaveAccessibleDescription(/0:00\.5 – 0:03\.1/);
    expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
    expect(screen.queryByText(/You entered/)).not.toBeInTheDocument();
  });

  it('keeps the pick list for a review that offers options, whatever its payload holds', async () => {
    renderDub({}, { ...DUB_TASK, pickOptions: [{ title: 'Hook A', body: 'A body' }] });

    expect(await screen.findByRole('radio', { name: /Hook A/ })).toBeInTheDocument();
    expect(screen.queryByLabelText('Vietnamese line 1')).not.toBeInTheDocument();
  });

  it('leaves lines without a translation to the plain form, where the Chinese can be corrected', async () => {
    const segments = SEGMENTS.map(({ index, startMs, endMs, zh }) => ({
      index,
      startMs,
      endMs,
      zh,
    }));
    renderDub({}, { ...DUB_TASK, originalPayload: JSON.stringify({ segments }) });

    expect(await screen.findByLabelText('Content to approve')).toBeInTheDocument();
    expect(screen.queryByLabelText('Vietnamese line 1')).not.toBeInTheDocument();
  });

  it('shows what the member entered for a sales video, and says when no line has the price', async () => {
    const task = (priceMissing: boolean) => ({
      ...DUB_TASK,
      originalPayload: JSON.stringify({
        segments: SEGMENTS,
        sales: { product: 'Quạt mini', price: '199 nghìn', priceMissing },
      }),
    });
    const { view } = renderDub({}, task(false));
    expect(await screen.findByText('Quạt mini · 199 nghìn')).toBeInTheDocument();
    expect(screen.queryByText(/No line says the price/)).not.toBeInTheDocument();
    view.unmount();

    renderDub({}, task(true));
    expect(await screen.findByText(/No line says the price/)).toHaveTextContent(
      'No line says the price 199 nghìn. Add it to a line before you approve.',
    );
    expect(screen.getByRole('button', { name: 'Approve' })).toHaveAttribute(
      'aria-disabled',
      'false',
    );
  });

  describe('with remembered wordings', () => {
    const RULE = { zh: '家人们', vi: 'cả nhà ơi' };
    const withLines = (...lines: { vi: string; rules?: unknown }[]) => ({
      ...DUB_TASK,
      originalPayload: JSON.stringify({
        segments: lines.map((line, position) => ({
          ...SEGMENTS[0],
          index: position + 1,
          ...line,
        })),
      }),
    });

    it('labels the lines that use one, says where it was not used and counts only the first', async () => {
      renderDub(
        {},
        withLines(
          { vi: 'Cả nhà ơi, xem này', rules: [RULE] },
          { vi: 'Mọi người ơi', rules: [RULE] },
          { vi: 'Tôi bán hàng', rules: [{ zh: '安全', vi: 'an' }] },
          { vi: 'Xin chào' },
        ),
      );

      const first = await screen.findByLabelText('Vietnamese line 1');
      const items = screen.getAllByRole('listitem');
      expect(items[0]).toHaveTextContent('From your memory: 家人们 → cả nhà ơi');
      expect(items[1]).toHaveTextContent('Not used here: 家人们 → cả nhà ơi');
      expect(items[2]).toHaveTextContent('Not used here: 安全 → an');
      expect(items[3]).not.toHaveTextContent(/From your memory|Not used here/);
      expect(first).toHaveAccessibleDescription(/From your memory: 家人们 → cả nhà ơi/);
      expect(screen.getByText('1 line uses your wording.', { exact: false })).toBeInTheDocument();
      const link = screen.getByRole('link', { name: 'Wording memory in a new tab' });
      expect(link).toHaveAttribute('href', '/wording-memory');
      expect(link).toHaveAttribute('target', '_blank');
    });

    it('changes the label and the count while the line is edited', async () => {
      const user = userEvent.setup();
      renderDub(
        {},
        withLines({ vi: 'cả nhà ơi', rules: [RULE] }, { vi: 'Cả nhà ơi!', rules: [RULE] }),
      );

      const first = await screen.findByLabelText('Vietnamese line 1');
      const item = screen.getAllByRole('listitem')[0]!;
      expect(screen.getByText('2 lines use your wording.', { exact: false })).toBeInTheDocument();

      await user.type(first, '{Backspace}');
      expect(item).toHaveTextContent('Not used here: 家人们 → cả nhà ơi');
      expect(item).not.toHaveTextContent('From your memory');
      expect(screen.getByText('1 line uses your wording.', { exact: false })).toBeInTheDocument();

      await user.type(first, 'i');
      expect(item).toHaveTextContent('From your memory: 家人们 → cả nhà ơi');
    });

    it('shows no label and no count without them, or when they cannot be read', async () => {
      renderDub({}, withLines({ vi: 'Cả nhà ơi' }, { vi: 'Cả nhà ơi', rules: 'broken' }));

      expect(await screen.findByLabelText('Vietnamese line 2')).toHaveValue('Cả nhà ơi');
      expect(screen.queryByText(/From your memory|Not used here|your wording/)).toBeNull();
    });
  });

  it('offers no control to add, remove or re-time a segment', async () => {
    renderDub();

    await screen.findByLabelText('Vietnamese line 1');
    expect(screen.getAllByRole('button').map((button) => button.textContent)).toEqual([
      'Ask 5 virtual viewers',
      'All 2',
      'Too long 0',
      'Edited 0',
      'Cancel this video',
      'Approve',
    ]);
    expect(screen.getAllByRole('textbox')).toHaveLength(2);
    expect(screen.queryByRole('spinbutton')).not.toBeInTheDocument();
  });

  it('warns about a line over its limit without blocking the approval', async () => {
    const user = userEvent.setup();
    const { calls } = renderDub({
      [APPROVE]: { status: 200, body: { ...DUB_TASK, status: 'approved' } },
    });

    const first = await screen.findByLabelText('Vietnamese line 1');
    expect(screen.queryByText(OVER_LIMIT)).not.toBeInTheDocument();
    // 2.6 s at 13 characters a second allows 33 characters.
    await user.clear(first);
    await user.type(first, 'x'.repeat(33));
    expect(screen.queryByText(OVER_LIMIT)).not.toBeInTheDocument();
    await user.type(first, 'y');
    expect(screen.getByText(OVER_LIMIT)).toBeInTheDocument();
    expect(first).toHaveAccessibleDescription(new RegExp(OVER_LIMIT.replace('.', '\\.')));

    await user.click(screen.getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(approvals(calls)).toHaveLength(1));
  });

  it('sends the edited lines, an emptied one included, with the original indexes, times and Chinese', async () => {
    const user = userEvent.setup();
    const { calls } = renderDub({
      [APPROVE]: { status: 200, body: { ...DUB_TASK, status: 'approved' } },
    });

    const second = await screen.findByLabelText('Vietnamese line 2');
    await user.clear(second);
    await user.type(second, 'Xin chào các bạn');
    await user.clear(screen.getByLabelText('Vietnamese line 1'));
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    await waitFor(() => expect(approvals(calls)).toHaveLength(1));
    const body = approvals(calls)[0]!.body as { reviewedPayload: string };
    expect(JSON.parse(body.reviewedPayload)).toEqual({
      segments: [
        { ...SEGMENTS[0], vi: '' },
        { ...SEGMENTS[1], vi: 'Xin chào các bạn' },
      ],
    });
  });

  it('approves an untouched review without a payload and never sends an edited flag', async () => {
    const user = userEvent.setup();
    const tagged = {
      ...DUB_TASK,
      originalPayload: JSON.stringify({ segments: SEGMENTS.map((s) => ({ ...s, edited: true })) }),
    };
    const { calls } = renderDub(
      { [APPROVE]: { status: 200, body: { ...tagged, status: 'approved' } } },
      tagged,
    );

    await screen.findByLabelText('Vietnamese line 1');
    await user.click(screen.getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(approvals(calls)).toHaveLength(1));
    expect(JSON.stringify(approvals(calls)[0]!.body ?? {})).not.toContain('reviewedPayload');

    await user.type(screen.getByLabelText('Vietnamese line 1'), '!');
    await user.click(screen.getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(approvals(calls)).toHaveLength(2));
    const sent = approvals(calls)[1]!.body as { reviewedPayload: string };
    expect(sent.reviewedPayload).not.toContain('edited');
  });

  it('shows a refused line beside that segment and moves focus to it', async () => {
    const user = userEvent.setup();
    renderDub({
      [APPROVE]: refusal(400, 'Validation failed', {
        errors: { 'segments[1].vi': 'This line is too long for its time.' },
      }),
    });

    const second = await screen.findByLabelText('Vietnamese line 2');
    await user.type(second, ' nữa');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    const lines = screen.getAllByRole('listitem');
    expect(
      await within(lines[1]!).findByText('This line is too long for its time.'),
    ).toBeInTheDocument();
    expect(within(lines[0]!).queryByRole('alert')).not.toBeInTheDocument();
    expect(second).toHaveAttribute('aria-invalid', 'true');
    expect(second).toHaveAccessibleDescription(/This line is too long for its time\./);
    await waitFor(() => expect(second).toHaveFocus());
  });

  it('shows a refusal of the whole segment list above the actions', async () => {
    const user = userEvent.setup();
    renderDub({
      [APPROVE]: refusal(400, 'Validation failed', {
        errors: { segments: 'The lines no longer match the review.' },
      }),
    });

    await user.type(await screen.findByLabelText('Vietnamese line 1'), '!');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The lines no longer match the review.',
    );
  });

  describe('with unsent edits', () => {
    const reload = () => renderRoute('/', '/', <ApprovalPanel runId="r1" />);

    it('brings them back after a reload of the tab and says how many are not sent', async () => {
      const user = userEvent.setup();
      const { view } = renderDub();
      const first = await screen.findByLabelText('Vietnamese line 1');
      expect(screen.getByText('No lines edited.')).toBeInTheDocument();
      await user.type(first, ' draft');
      view.unmount();

      reload();
      expect(await screen.findByLabelText('Vietnamese line 1')).toHaveValue('Xin chào draft');
      expect(screen.getByText('Lines edited, not sent: 1.')).toBeInTheDocument();
    });

    it('ignores a draft that no longer fits the lines, and one that cannot be read', async () => {
      for (const draft of ['["one line"]', '{broken']) {
        window.sessionStorage.setItem('flow-cortex:dub-draft::t1', draft);
        const { view } = renderDub();
        expect(await screen.findByLabelText('Vietnamese line 1')).toHaveValue('Xin chào');
        view.unmount();
      }
    });

    it('forgets them once the approval is accepted, and keeps them when it is not', async () => {
      const user = userEvent.setup();
      const answers: FakeReply[] = [
        refusal(500, 'boom'),
        { status: 200, body: { ...DUB_TASK, status: 'approved' } },
      ];
      const { calls } = renderDub({ [APPROVE]: () => answers.shift()! });
      await user.type(await screen.findByLabelText('Vietnamese line 1'), '!');

      await user.click(screen.getByRole('button', { name: 'Approve' }));
      expect(await screen.findByRole('alert')).toBeInTheDocument();
      expect(screen.getByLabelText('Vietnamese line 1')).toHaveValue('Xin chào!');
      expect(window.sessionStorage.getItem('flow-cortex:dub-draft::t1')).not.toBeNull();

      await user.click(screen.getByRole('button', { name: 'Approve' }));
      await waitFor(() => expect(approvals(calls)).toHaveLength(2));
      await waitFor(() =>
        expect(window.sessionStorage.getItem('flow-cortex:dub-draft::t1')).toBeNull(),
      );
    });

    it('sends other lines under a new key after a failed approval', async () => {
      const user = userEvent.setup();
      renderDub({ [APPROVE]: refusal(500, 'boom') });
      const first = await screen.findByLabelText('Vietnamese line 1');
      const approve = screen.getByRole('button', { name: 'Approve' });
      const keys = () =>
        vi
          .mocked(fetch)
          .mock.calls.filter(([path]) => String(path).endsWith('/approve'))
          .map(([, init]) => new Headers(init?.headers).get('Idempotency-Key'));

      await user.click(approve);
      await screen.findByRole('alert');
      await user.click(approve);
      await waitFor(() => expect(keys()).toHaveLength(2));
      expect(keys()[1]).toBe(keys()[0]);

      await screen.findByRole('alert');
      await user.type(first, '!');
      await user.click(approve);
      await waitFor(() => expect(keys()).toHaveLength(3));
      expect(keys()[2]).not.toBe(keys()[0]);
    });
  });

  it('counts each line against its limit and restores one edited line', async () => {
    const user = userEvent.setup();
    renderDub();
    const first = await screen.findByLabelText('Vietnamese line 1');
    const row = screen.getAllByRole('listitem')[0]!;
    expect(row).toHaveTextContent('8/33 characters');

    await user.clear(first);
    expect(row).toHaveTextContent("This line is empty, so it won't be voiced.");
    expect(screen.getByRole('button', { name: 'Edited 1' })).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: 'Restore original line 1' }));
    expect(first).toHaveValue('Xin chào');
    expect(first).toHaveFocus();
    expect(screen.getByRole('button', { name: 'Edited 0' })).toBeInTheDocument();
  });

  it('keeps the row being shortened until it is left, though it no longer fits the filter', async () => {
    const user = userEvent.setup();
    const long = { ...SEGMENTS[0], vi: 'x'.repeat(34) };
    renderDub({}, { ...DUB_TASK, originalPayload: JSON.stringify([long, SEGMENTS[1]]) });
    await user.click(await screen.findByRole('button', { name: 'Too long 1' }));
    expect(screen.queryByLabelText('Vietnamese line 2')).not.toBeInTheDocument();

    await user.type(screen.getByLabelText('Vietnamese line 1'), '{Backspace}');
    expect(screen.getByRole('button', { name: 'Too long 0' })).toBeInTheDocument();
    expect(screen.getByLabelText('Vietnamese line 1')).toHaveFocus();

    act(() => screen.getByRole('button', { name: 'Approve' }).focus());
    expect(screen.queryByLabelText('Vietnamese line 1')).not.toBeInTheDocument();
    expect(screen.getByText('No lines here.')).toBeInTheDocument();
  });

  it('brings a line reached by keyboard out from under the video, and leaves a pressed one', async () => {
    const user = userEvent.setup();
    const scrolled: string[] = [];
    Object.assign(Element.prototype, {
      scrollIntoView(this: Element) {
        scrolled.push(this.id);
      },
    });
    try {
      renderDub();
      const first = await screen.findByLabelText('Vietnamese line 1');
      await user.click(first);
      expect(scrolled).toEqual([]);

      await user.keyboard('{Control>}{Enter}{/Control}');
      const second = screen.getByLabelText('Vietnamese line 2');
      expect(second).toHaveFocus();
      expect(scrolled).toEqual([second.id]);
    } finally {
      Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    }
  });

  it('keeps the list still under a pressed button until its click has landed', async () => {
    const user = userEvent.setup();
    const long = { ...SEGMENTS[0], vi: 'x'.repeat(34) };
    renderDub({}, { ...DUB_TASK, originalPayload: JSON.stringify([long, SEGMENTS[1]]) });
    await user.click(await screen.findByRole('button', { name: 'Too long 1' }));
    await user.type(screen.getByLabelText('Vietnamese line 1'), '{Backspace}');

    await user.pointer({
      keys: '[MouseLeft>]',
      target: screen.getByRole('button', { name: 'Cancel this video' }),
    });
    expect(screen.getByLabelText('Vietnamese line 1')).toBeInTheDocument();
    expect(screen.getByLabelText('Vietnamese line 1')).not.toHaveFocus();

    await user.pointer({ keys: '[/MouseLeft]' });
    await waitFor(() =>
      expect(screen.queryByLabelText('Vietnamese line 1')).not.toBeInTheDocument(),
    );
  });

  it('lists a refused line the filter hides, and focuses it', async () => {
    const user = userEvent.setup();
    renderDub({
      [APPROVE]: refusal(422, 'Validation failed', { errors: { 'segments[1].vi': 'Too long.' } }),
    });
    await user.type(await screen.findByLabelText('Vietnamese line 1'), '!');
    await user.click(screen.getByRole('button', { name: 'Edited 1' }));
    expect(screen.queryByLabelText('Vietnamese line 2')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Approve' }));
    const second = await screen.findByLabelText('Vietnamese line 2');
    await waitFor(() => expect(second).toHaveFocus());
    expect(second).toHaveAccessibleDescription(/Too long\./);
  });

  it('keeps a line in one paragraph: Enter adds nothing, Ctrl+Enter goes on, breaks become spaces', async () => {
    const user = userEvent.setup();
    const { calls } = renderDub();
    const first = await screen.findByLabelText('Vietnamese line 1');
    await user.type(first, '{Enter}');
    expect(first).toHaveValue('Xin chào');

    fireEvent.change(first, { target: { value: 'Xin chào\r\ncả nhà' } });
    expect(first).toHaveValue('Xin chào cả nhà');

    // An input method confirms a syllable with Enter: the key is left to it.
    expect(fireEvent.keyDown(first, { key: 'Enter', isComposing: true })).toBe(true);
    await user.type(first, '{Control>}{Enter}{/Control}');
    expect(screen.getByLabelText('Vietnamese line 2')).toHaveFocus();
    expect(approvals(calls)).toHaveLength(0);
  });

  describe('beside the uploaded video', () => {
    const INPUTS = 'GET /api/v1/runs/r1/inputs';
    const input = (url: string, expiresAt: string) => ({
      status: 200,
      body: [{ bindingKey: 'video', kind: 'video', mimeType: 'video/mp4', url, expiresAt }],
    });
    const LATER = '2999-01-01T00:00:00Z';
    const player = async () => (await screen.findByLabelText('Original video')) as HTMLVideoElement;

    it('moves the video to a line and shows its text, as edited, as the caption', async () => {
      const user = userEvent.setup();
      renderDub({ [INPUTS]: input('http://media/a.mp4', LATER) });
      const video = await player();
      const caption = () => document.querySelector('.dub-source-caption')?.textContent;
      expect(caption()).toBeUndefined();

      await user.click(screen.getByRole('button', { name: /^Go in the video to Line 2/ }));
      expect(video.currentTime).toBe(5);
      expect(screen.getAllByRole('listitem')[1]).toHaveAttribute('aria-current', 'true');
      expect(caption()).toBe('Chào mừng đến kênh của tôi');

      await user.type(screen.getByLabelText('Vietnamese line 1'), '!');
      expect(video.currentTime).toBe(0.5);
      expect(caption()).toBe('Xin chào!');

      video.currentTime = 4;
      fireEvent.timeUpdate(video);
      expect(caption()).toBeUndefined();

      video.currentTime = 6;
      fireEvent.timeUpdate(video);
      expect(caption()).toBe('Chào mừng đến kênh của tôi');
      await user.click(screen.getByRole('checkbox', { name: 'Show the translation on the video' }));
      expect(caption()).toBeUndefined();
    });

    it('takes one new link when the old one has expired and goes on from the same place', async () => {
      const links = [
        input('http://media/a.mp4', '2020-01-01T00:00:00Z'),
        input('http://media/b.mp4', LATER),
      ];
      renderDub({ [INPUTS]: () => links.shift() ?? input('http://media/c.mp4', LATER) });
      const video = await player();
      const first = video.src;
      const play = vi.spyOn(video, 'play').mockResolvedValue();
      const paused = vi.spyOn(video, 'paused', 'get').mockReturnValue(false);
      video.currentTime = 7;
      fireEvent.error(video);
      await waitFor(() => expect(video.src).not.toBe(first));

      // The browser starts a new source at zero, paused.
      video.currentTime = 0;
      paused.mockReturnValue(true);
      fireEvent.loadedMetadata(video);
      expect(video.currentTime).toBe(7);
      expect(play).toHaveBeenCalledTimes(1);
    });

    it('says so when the video cannot be opened, and leaves the lines editable', async () => {
      renderDub({ [INPUTS]: input('http://media/a.mp4', LATER) });
      fireEvent.error(await player());

      expect(await screen.findByText(/^The original video can't be opened/)).toBeInTheDocument();
      expect(screen.getByLabelText('Vietnamese line 1')).toBeEnabled();
      expect(screen.queryByRole('button', { name: /^Go in the video/ })).not.toBeInTheDocument();
    });
  });

  it('asks before cancelling: Cancel keeps the task open, Confirm rejects it', async () => {
    const user = userEvent.setup();
    const { calls } = renderDub({
      [REJECT]: { status: 200, body: { ...DUB_TASK, status: 'rejected' } },
    });

    const opener = await screen.findByRole('button', { name: 'Cancel this video' });
    await user.click(opener);
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent(CONFIRM_TEXT);
    const keep = within(dialog).getByRole('button', { name: 'Cancel' });
    expect(keep).toHaveFocus();

    await user.click(keep);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener).toHaveFocus();
    expect(calls.some((call) => call.path.endsWith('/reject'))).toBe(false);
    expect(screen.getByLabelText('Vietnamese line 1')).toBeInTheDocument();

    await user.click(opener);
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/reject'))).toBe(false);

    await user.click(opener);
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Confirm' }));
    await waitFor(() =>
      expect(calls.filter((call) => call.path.endsWith('/reject'))).toHaveLength(1),
    );
  });

  it('drops a simulation that answers after the video was cancelled', async () => {
    const user = userEvent.setup();
    let arrive: () => void = () => {};
    renderDub({
      [REJECT]: refusal(500, 'boom'),
      'POST /api/v1/review-tasks/t1/audience-simulations': () =>
        new Promise<FakeReply>((resolve) => {
          arrive = () => resolve(refusal(500, 'boom'));
        }),
    });

    await user.click(await screen.findByRole('button', { name: 'Ask 5 virtual viewers' }));
    expect(await screen.findByText(/^Five virtual viewers are reading/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Cancel this video' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Confirm' }));
    expect(await screen.findByText(/^Couldn't cancel this video/)).toBeInTheDocument();
    expect(screen.queryByText(/^Five virtual viewers are reading/)).not.toBeInTheDocument();

    await act(async () => {
      arrive();
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    expect(screen.queryByText(/^The simulation didn't work/)).not.toBeInTheDocument();
  });
});
