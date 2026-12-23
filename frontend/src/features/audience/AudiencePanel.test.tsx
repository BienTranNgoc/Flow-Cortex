import { setToken, type ViewerResponse } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  renderRoute,
  stubApi,
  type FakeReply,
  type Handler,
  type RecordedCall,
} from '../../test/fakeApi';
import { ApprovalPanel } from '../workflow/ApprovalPanel';

const TASKS = 'GET /api/v1/runs/r1/review-tasks';
const SIMULATE = 'POST /api/v1/review-tasks/t1/audience-simulations';
const APPROVE = 'POST /api/v1/review-tasks/t1/approve';

const DISCLAIMER = 'AI simulation, not a forecast of views.';
const INTRO = 'See where five kinds of viewers might stop watching, and why.';
const READING = 'Five virtual viewers are reading your lines… You can keep editing or approve.';
const OUTDATED = 'You edited lines after this simulation, so it may no longer fit.';
const FAILED =
  "The simulation didn't work this time. Your lines are unchanged and you can still approve.";
const UNUSABLE = "The AI's answer couldn't be used, so nothing is shown. You can still approve.";
const QUOTA = 'The free AI limit is used up for now. You can still edit and approve.';
const TOO_OFTEN =
  'You have asked many times just now. Wait a few minutes and try again; you can still approve.';
const TOO_LONG = 'This script is too long to simulate. You can still approve it.';
const HIDDEN = "Reason hidden: it didn't pass our check.";

const LINES = ['Câu một', 'Câu hai', 'Câu ba', 'Câu bốn', 'Câu năm'];

function task(lines: readonly string[] = LINES, extra: object = {}) {
  const segments = lines.map((vi, position) => ({
    // From 1, as real segments: a position sent instead must not pass.
    index: position + 1,
    startMs: position * 3000,
    endMs: position * 3000 + 2500,
    zh: '大家好',
    vi,
  }));
  return {
    id: 't1',
    runId: 'r1',
    runStepId: 's2',
    reviewType: 'APPROVAL_CHECKPOINT',
    status: 'pending',
    originalPayload: JSON.stringify({ segments, ...extra }),
  };
}

function viewer(
  key: ViewerResponse['viewer'],
  leavesAt: number | null,
  reason: string | null = 'Đoạn này hơi lan man',
): ViewerResponse {
  return { viewer: key, leavesAt, reason };
}

const VIEWERS = [
  viewer('fast_scroller', 2, 'Mở đầu chưa nói clip về gì'),
  viewer('story_follower', 5, 'Mạch bị đứt'),
  viewer('detail_seeker', 5, null),
  viewer('ad_skipper', null),
  viewer('half_listener', null),
];
const ALL_STAY = VIEWERS.map((entry) => ({ ...entry, leavesAt: null }));
const answer = (viewers: ViewerResponse[] = VIEWERS): FakeReply => ({
  status: 200,
  body: { viewers },
});
const refusal = (status: number, extra: object = {}): FakeReply => ({
  status,
  body: { status, ...extra },
});

/** A reply that arrives only when the test sends it. */
function late() {
  let arrive: (reply: FakeReply) => void = () => {};
  const reply = new Promise<FakeReply>((resolve) => {
    arrive = resolve;
  });
  return {
    handler: () => reply,
    send: (value: FakeReply) =>
      act(async () => {
        arrive(value);
        await new Promise((resolve) => setTimeout(resolve, 0));
      }),
  };
}

async function open(simulate: Handler, extra: Record<string, Handler> = {}, review = task()) {
  const user = userEvent.setup();
  const calls = stubApi({
    [TASKS]: { status: 200, body: [review] },
    [SIMULATE]: simulate,
    ...extra,
  });
  const view = renderRoute('/', '/', <ApprovalPanel runId="r1" />);
  await screen.findByRole('region', { name: 'Virtual viewers' });
  return { user, calls, view };
}

const panel = () => screen.getByRole('region', { name: 'Virtual viewers' });
const button = (name: string) => screen.getByRole('button', { name });
const box = (line: number) => screen.getByLabelText<HTMLTextAreaElement>(`Vietnamese line ${line}`);
const press = (name = 'Ask 5 virtual viewers') => userEvent.click(button(name));
const simulations = (calls: RecordedCall[]) =>
  calls.filter((call) => call.path.endsWith('/audience-simulations'));
const itemsOf = (list: string) =>
  within(within(panel()).getByRole('list', { name: list })).getAllByRole('listitem');
const ready = () => screen.findByText(/^Simulation ready\./);

describe('AudiencePanel', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('asks nothing by itself and says what a press sends', async () => {
    const { calls } = await open(answer());

    expect(panel()).toHaveTextContent(DISCLAIMER);
    expect(panel()).toHaveTextContent(INTRO);
    expect(panel()).toHaveTextContent(
      'Sends your current lines to the AI service (Google Gemini by default).',
    );
    expect(simulations(calls)).toHaveLength(0);
  });

  it('sends the lines in the boxes once and shows five viewers', async () => {
    const { user, calls } = await open(answer());
    await user.type(box(3), ' mới');
    await user.dblClick(button('Ask 5 virtual viewers'));

    expect(await ready()).toHaveTextContent('Simulation ready. 2 of 5 watch to the end.');
    expect(simulations(calls)).toHaveLength(1);
    expect(simulations(calls)[0]?.body).toEqual({
      lines: LINES.map((vi, position) => ({
        index: position + 1,
        vi: position === 2 ? 'Câu ba mới' : vi,
      })),
    });

    const rows = itemsOf('What each viewer does');
    expect(rows).toHaveLength(5);
    expect(rows[0]).toHaveTextContent(
      'Fast scroller Decides in the first few lines.Leaves at Line 2 · 0:03.0',
    );
    expect(rows[0]).toHaveTextContent('Mở đầu chưa nói clip về gì');
    expect(rows[2]).toHaveTextContent(HIDDEN);
    expect(rows[3]).toHaveTextContent('Watches to the end');
    expect(itemsOf('Viewers still watching').map((item) => item.textContent)).toEqual([
      expect.stringMatching(/^Start\s+5 of 5$/),
      expect.stringMatching(/^After line 2\s+4 of 5$/),
      expect.stringMatching(/^After line 5\s+2 of 5$/),
      expect.stringMatching(/^End\s+2 of 5$/),
    ]);
    expect(panel()).toHaveTextContent(DISCLAIMER);
    expect(panel()).not.toHaveTextContent('%');
    expect(panel()).not.toHaveTextContent('Keep your price');
    expect(button('Run again')).toHaveAttribute('aria-disabled', 'true');
  });

  it('keeps the boxes open while it waits, and leaves the focus where the person types', async () => {
    const reply = late();
    const { user } = await open(reply.handler);
    await press();
    expect(await screen.findByText(READING)).toBeInTheDocument();
    expect(button('Ask 5 virtual viewers')).toHaveAttribute('aria-disabled', 'true');

    await user.type(box(4), '!');
    await reply.send(answer());

    expect(await ready()).toBeInTheDocument();
    expect(box(4)).toHaveFocus();
    expect(box(4)).toHaveValue('Câu bốn!');
    expect(screen.getByText(OUTDATED)).toBeInTheDocument();
  });

  it('says that real viewers may still leave when all stay', async () => {
    await open(answer(ALL_STAY));
    await press();

    expect(await ready()).toHaveTextContent('All five watch to the end.');
    expect(screen.getByText('Real viewers may still leave.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Go to line/ })).not.toBeInTheDocument();
  });

  it('reminds of the price and offer on a sales video', async () => {
    await open(answer(), {}, task(LINES, { sales: { price: '199 nghìn', priceMissing: false } }));
    await press();

    expect(await screen.findByText('Keep your price, offer and claims true.')).toBeInTheDocument();
  });

  it('goes to the end of the line by keyboard and back to the same viewer', async () => {
    const { user } = await open(answer());
    await press();
    const second = await screen.findByRole('button', {
      name: 'Go to line 5, 0:12.0. Detail seeker leaves here.',
    });

    second.focus();
    await user.keyboard('{Enter}');
    expect(box(5)).toHaveFocus();
    expect(box(5)).toHaveValue('Câu năm');
    expect(box(5).selectionStart).toBe('Câu năm'.length);
    expect(box(5).selectionEnd).toBe('Câu năm'.length);
    expect(box(5)).toHaveAccessibleDescription(/Story follower leaves here: Mạch bị đứt/);
    expect(box(5)).toHaveAccessibleDescription(/Detail seeker leaves here\. Reason hidden/);

    const lineItem = box(5).closest('li') as HTMLElement;
    await user.click(within(lineItem).getByRole('button', { name: 'Back to viewers' }));
    expect(second).toHaveFocus();
  });

  it('says when an edit outdates the result, and takes it back when the edit is undone', async () => {
    const { user, calls } = await open(answer());
    await press();
    await ready();
    expect(screen.queryByText(OUTDATED)).not.toBeInTheDocument();

    await user.type(box(2), '!');
    expect(screen.getByText(OUTDATED)).toBeInTheDocument();
    expect(box(2).closest('li')).toHaveTextContent('(before your edits)');
    expect(itemsOf('What each viewer does')).toHaveLength(5);
    expect(button('Run again')).toHaveAttribute('aria-disabled', 'false');

    await user.type(box(2), '{Backspace}');
    expect(screen.queryByText(OUTDATED)).not.toBeInTheDocument();
    expect(button('Run again')).toHaveAttribute('aria-disabled', 'true');
    expect(simulations(calls)).toHaveLength(1);
  });

  it('keeps the earlier result with its notice when running again fails', async () => {
    const second = late();
    const replies: Handler[] = [answer(), second.handler, answer(ALL_STAY)];
    const { user } = await open(() => {
      const next = replies.shift() ?? refusal(500);
      return typeof next === 'function' ? next() : next;
    });
    await press();
    await ready();
    await user.type(box(2), '!');
    await press('Run again');
    expect(
      await screen.findByText('Running again… Showing the previous result.'),
    ).toBeInTheDocument();
    expect(itemsOf('What each viewer does')).toHaveLength(5);

    await second.send(refusal(503, { code: 'provider_unavailable' }));
    expect(await screen.findByText(FAILED)).toBeInTheDocument();
    expect(screen.getByText(OUTDATED)).toBeInTheDocument();
    expect(screen.getByText('2 of 5 watch to the end.')).toBeInTheDocument();

    await user.type(box(2), '{Backspace}');
    expect(button('Try again')).toHaveAttribute('aria-disabled', 'true');
    await user.type(box(2), '!');

    await press('Try again');
    expect(await ready()).toHaveTextContent('All five watch to the end.');
    expect(screen.queryByText(FAILED)).not.toBeInTheDocument();
    expect(screen.queryByText(OUTDATED)).not.toBeInTheDocument();
  });

  it.each<[string, FakeReply, string]>([
    ['the AI fails', refusal(503, { code: 'provider_unavailable' }), FAILED],
    ['the answer is unusable', refusal(502, { code: 'answer_unusable' }), UNUSABLE],
    ['it was asked too often', refusal(429), TOO_OFTEN],
    ['a viewer is missing', answer(VIEWERS.slice(1)), UNUSABLE],
    ['a line does not exist', answer([viewer('fast_scroller', 30), ...VIEWERS.slice(1)]), UNUSABLE],
  ])('shows no viewer and offers another try when %s', async (_, reply, message) => {
    await open(reply);
    await press();

    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(within(panel()).queryByRole('list')).not.toBeInTheDocument();
    expect(button('Try again')).toHaveAttribute('aria-disabled', 'false');
    expect(button('Approve')).toHaveAttribute('aria-disabled', 'false');
  });

  it('offers no other try on a spent quota until a line is edited', async () => {
    const { user } = await open(refusal(503, { code: 'provider_quota_exceeded' }));
    await press();

    expect(await screen.findByText(QUOTA)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
    expect(button('Ask 5 virtual viewers')).toHaveAttribute('aria-disabled', 'true');

    await user.type(box(1), '!');
    expect(button('Ask 5 virtual viewers')).toHaveAttribute('aria-disabled', 'false');
  });

  it('reloads the review when it was decided elsewhere', async () => {
    const { calls } = await open(refusal(409));
    await press();
    expect(
      await screen.findByText('This video is no longer waiting for review.'),
    ).toBeInTheDocument();

    const loads = () => calls.filter((call) => call.path.endsWith('/review-tasks')).length;
    const before = loads();
    await press('Reload');
    await waitFor(() => expect(loads()).toBe(before + 1));
  });

  it('asks nothing for an empty script or one that is too long', async () => {
    const { calls, view } = await open(answer(), {}, task(['', ' ']));
    expect(screen.getByText('Add text to at least one line first.')).toBeInTheDocument();
    await press();
    expect(simulations(calls)).toHaveLength(0);
    view.unmount();

    await open(answer(), {}, task(['a'.repeat(20_001)]));
    expect(screen.getByText(TOO_LONG)).toBeInTheDocument();
    expect(within(panel()).queryByRole('button')).not.toBeInTheDocument();
    expect(button('Approve')).toHaveAttribute('aria-disabled', 'false');
  });

  it('approves at once while it waits and drops the late answer', async () => {
    const reply = late();
    const { user, calls } = await open(reply.handler, {
      [APPROVE]: refusal(400, { errors: { 'segments[2].vi': 'This line is too long.' } }),
    });
    await press();
    await screen.findByText(READING);
    await user.click(button('Approve'));

    expect(await screen.findByText('This line is too long.')).toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/approve'))).toHaveLength(1);
    await waitFor(() => expect(box(3)).toHaveFocus());

    await reply.send(answer());
    expect(screen.queryByText(/^Simulation ready/)).not.toBeInTheDocument();
    expect(screen.queryByText(READING)).not.toBeInTheDocument();
    expect(screen.getByText(INTRO)).toBeInTheDocument();
    expect(button('Ask 5 virtual viewers')).toHaveAttribute('aria-disabled', 'false');
    expect(box(3)).toHaveFocus();
  });

  it('announces no result when an approval drops the second run', async () => {
    const second = late();
    const replies: Handler[] = [answer(), second.handler];
    const { user } = await open(
      () => {
        const next = replies.shift() ?? refusal(500);
        return typeof next === 'function' ? next() : next;
      },
      { [APPROVE]: refusal(500) },
    );
    await press();
    await ready();
    await user.type(box(2), '!');
    await press('Run again');
    await user.click(button('Approve'));

    await waitFor(() => expect(button('Approve')).toHaveAttribute('aria-disabled', 'false'));
    expect(screen.queryByText(/^Simulation ready/)).not.toBeInTheDocument();
    expect(screen.getByText(OUTDATED)).toBeInTheDocument();
    await second.send(answer(ALL_STAY));
    expect(screen.queryByText('All five watch to the end.')).not.toBeInTheDocument();
  });

  it('is locked while the approval is being sent', async () => {
    const decision = late();
    const { user, calls } = await open(answer(), { [APPROVE]: decision.handler });
    await user.click(button('Approve'));
    await waitFor(() =>
      expect(button('Ask 5 virtual viewers')).toHaveAttribute('aria-disabled', 'true'),
    );

    await press();
    expect(simulations(calls)).toHaveLength(0);
    await decision.send(refusal(500));
  });
});
