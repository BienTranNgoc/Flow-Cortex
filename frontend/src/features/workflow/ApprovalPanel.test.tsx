import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { ApprovalPanel } from './ApprovalPanel';

const APPROVE = 'POST /api/v1/review-tasks/t1/approve';
const REJECT = 'POST /api/v1/review-tasks/t1/reject';
const TASK = {
  id: 't1',
  runId: 'r1',
  runStepId: 's2',
  reviewType: 'APPROVAL_CHECKPOINT',
  status: 'pending',
  originalPayload: 'Script v1',
};

function renderPanel(decisions: Record<string, Handler> = {}) {
  const calls = stubApi({
    'GET /api/v1/runs/r1/review-tasks': { status: 200, body: [TASK] },
    ...decisions,
  });
  renderRoute('/', '/', <ApprovalPanel runId="r1" />);
  return calls;
}

function refusal(status: number, detail: string, extra: Record<string, unknown> = {}) {
  return { status, body: { status, detail, ...extra } };
}

describe('ApprovalPanel', () => {
  beforeEach(() => {
    setToken('t', true);
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('refuses a cleared text box at the field without sending anything', async () => {
    const user = userEvent.setup();
    const calls = renderPanel({
      [APPROVE]: { status: 200, body: { ...TASK, status: 'approved' } },
    });

    const content = await screen.findByLabelText('Content to approve');
    await user.clear(content);
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByText("Content can't be empty")).toBeInTheDocument();
    expect(content).toHaveAttribute('aria-invalid', 'true');
    expect(content).toHaveAccessibleDescription("Content can't be empty");
    expect(calls.some((call) => call.path.endsWith('/approve'))).toBe(false);
  });

  it('approves an empty original as is, since only an edit can be empty', async () => {
    const user = userEvent.setup();
    const calls = stubApi({
      'GET /api/v1/runs/r1/review-tasks': { status: 200, body: [{ ...TASK, originalPayload: '' }] },
      [APPROVE]: { status: 200, body: { ...TASK, originalPayload: '', status: 'approved' } },
    });
    renderRoute('/', '/', <ApprovalPanel runId="r1" />);

    await screen.findByLabelText('Content to approve');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    await waitFor(() => expect(calls.some((call) => call.path.endsWith('/approve'))).toBe(true));
    expect(screen.queryByText("Content can't be empty")).not.toBeInTheDocument();
  });

  it('refuses text that is only whitespace, and drops the message once the text changes', async () => {
    const user = userEvent.setup();
    const calls = renderPanel();

    const content = await screen.findByLabelText('Content to approve');
    await user.clear(content);
    await user.type(content, '   ');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByText("Content can't be empty")).toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/approve'))).toBe(false);

    await user.type(content, 'Script v2');
    expect(screen.queryByText("Content can't be empty")).not.toBeInTheDocument();
    expect(content).not.toHaveAttribute('aria-invalid');
  });

  it('shows the server field message when the server refuses the edited content', async () => {
    const user = userEvent.setup();
    renderPanel({
      [APPROVE]: refusal(422, 'Validation failed', {
        errors: { reviewedPayload: "Content can't be empty" },
      }),
    });

    const content = await screen.findByLabelText('Content to approve');
    await user.type(content, ' v2');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByText("Content can't be empty")).toBeInTheDocument();
    expect(content).toHaveAttribute('aria-invalid', 'true');
  });

  it('says the member cannot decide when the server answers 403', async () => {
    const user = userEvent.setup();
    renderPanel({ [APPROVE]: refusal(403, "You can't decide on this run") });

    await screen.findByLabelText('Content to approve');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByRole('alert')).toHaveTextContent("You can't decide on this run");
  });

  it('says the run is being stopped when the server refuses a stopping run', async () => {
    const user = userEvent.setup();
    renderPanel({
      [APPROVE]: refusal(422, 'This run is being stopped', { code: 'RUN_STOPPING' }),
    });

    await screen.findByLabelText('Content to approve');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This run is being stopped');
  });

  it('says the step is no longer waiting when another decision won', async () => {
    const user = userEvent.setup();
    renderPanel({ [APPROVE]: refusal(409, 'This step is no longer waiting for review') });

    await screen.findByLabelText('Content to approve');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This step is no longer waiting for review',
    );
    expect(screen.getByRole('button', { name: 'Approve' })).toHaveAttribute('aria-busy', 'false');
  });

  it('shows the server reason for a refused rejection and falls back when there is none', async () => {
    const user = userEvent.setup();
    let reply = refusal(403, "You can't decide on this run");
    const calls = renderPanel({ [REJECT]: () => reply });

    await screen.findByLabelText('Content to approve');
    await user.click(screen.getByRole('button', { name: 'Reject' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("You can't decide on this run");

    reply = { status: 500, body: { status: 500, detail: 'boom' } };
    await user.click(screen.getByRole('button', { name: 'Reject' }));
    await waitFor(() =>
      expect(calls.filter((call) => call.path.endsWith('/reject'))).toHaveLength(2),
    );
    expect(await screen.findByText('Could not reject this step')).toBeInTheDocument();
  });
});

/**
 * jsdom has no `showModal`/`close`; these mirror the browser closely enough for the dialog's own
 * logic, and Escape fires `cancel` the way a browser does for an open modal dialog.
 */
function stubModalDialog() {
  const proto = HTMLDialogElement.prototype as unknown as Record<string, unknown>;
  Object.defineProperties(proto, {
    showModal: {
      configurable: true,
      value(this: HTMLDialogElement) {
        this.setAttribute('open', '');
      },
    },
    close: {
      configurable: true,
      value(this: HTMLDialogElement) {
        if (!this.hasAttribute('open')) return;
        this.removeAttribute('open');
        this.dispatchEvent(new Event('close'));
      },
    },
  });
  const onEscape = (event: KeyboardEvent) => {
    const open = document.querySelector('dialog[open]');
    if (event.key === 'Escape' && open instanceof HTMLDialogElement) {
      if (open.dispatchEvent(new Event('cancel', { cancelable: true }))) open.close();
    }
  };
  document.addEventListener('keydown', onEscape);
  return () => {
    document.removeEventListener('keydown', onEscape);
    delete proto.showModal;
    delete proto.close;
  };
}

describe('ApprovalPanel — a dub review', () => {
  const SEGMENTS = [
    { index: 0, startMs: 500, endMs: 3100, zh: '大家好', vi: 'Xin chào' },
    {
      index: 1,
      startMs: 5000,
      endMs: 9800,
      zh: '欢迎来到我的频道',
      vi: 'Chào mừng đến kênh của tôi',
    },
  ];
  const DUB_TASK = { ...TASK, originalPayload: JSON.stringify({ segments: SEGMENTS }) };
  const OVER_LIMIT = 'This line may be read faster or cut to fit its time.';
  const CONFIRM_TEXT = "This ends the run. To dub this video again you'll upload it again.";
  let restoreDialog: () => void;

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
        segments: lines.map((line, index) => ({ ...SEGMENTS[0], index, ...line })),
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
      'Approve',
      'Cancel this video',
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
    expect(approvals(calls)[0]!.body).toBeUndefined();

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

  it('loads the open task from the server again on a reload, not an earlier draft', async () => {
    const user = userEvent.setup();
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    const { calls, view } = renderDub();

    await user.type(await screen.findByLabelText('Vietnamese line 1'), ' draft');
    view.unmount();

    const reloaded = renderRoute('/', '/', <ApprovalPanel runId="r1" />);
    expect(await reloaded.findByLabelText('Vietnamese line 1')).toHaveValue('Xin chào');
    expect(calls.filter((call) => call.path.endsWith('/review-tasks'))).toHaveLength(2);
    expect(setItem).not.toHaveBeenCalled();
    setItem.mockRestore();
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
