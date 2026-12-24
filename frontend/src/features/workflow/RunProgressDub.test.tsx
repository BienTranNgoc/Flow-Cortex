import { setToken, type RunResponse, type RunStepResponse } from '@flow-cortex/api-client';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type Handler } from '../../test/fakeApi';
import { openInCurrentTab } from './browser';
import { RunProgressPage } from './RunProgressPage';

vi.mock('./browser', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openInCurrentTab: vi.fn(),
}));

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openEventStream: () => ({ close: () => {} }),
}));

const scrollIntoView = vi.fn();
const DUBBED_URL = '/api/v1/runs/r1/steps/8/outputs/dubbed.mp4/url';
const WORDING_PATH = '/api/v1/runs/r1/wording-suggestions';
const LINK = { url: 'http://localhost:9000/flowcortex-media/dubbed.mp4?sig=1', expiresAt: 'x' };
const TIMEOUT =
  'This step took longer than expected and was stopped. Try again later, or try a shorter part of the video.';
const DUB_STEPS: [string, 'remote' | 'inline'][] = [
  ['probe', 'remote'],
  ['extract_audio', 'remote'],
  ['transcribe', 'remote'],
  ['translate', 'inline'],
  ['APPROVAL_CHECKPOINT', 'inline'],
  ['separate_audio', 'remote'],
  ['tts', 'inline'],
  ['compose_sales_dub', 'remote'],
];
const OUTPUTS: Record<number, RunStepResponse['outputs']> = {
  2: [{ name: 'source-audio.wav', mime: 'audio/wav', bytes: 32044 }],
  6: [{ name: 'no_vocals.m4a', mime: 'audio/mp4', bytes: 1_900_000 }],
  8: [{ name: 'dubbed.mp4', mime: 'video/mp4', bytes: 2_400_000 }],
};

function step(overrides: Partial<RunStepResponse>): RunStepResponse {
  return {
    id: 's1',
    stepOrder: 1,
    type: 'probe',
    mode: 'remote',
    status: 'completed',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    pickedUpAt: '2026-10-01T10:00:01Z',
    ...overrides,
  };
}

function run(steps: RunStepResponse[], status: string): RunResponse {
  return {
    id: 'r1',
    workflowId: 'w1',
    status,
    input: 'clip.mp4',
    steps,
    insightPending: false,
  };
}

/** A dub run: every step before `failAt` completed, `failAt` in error, the rest pending. */
function dubRun(failAt?: { order: number; code: string; message?: string }): RunResponse {
  return run(
    DUB_STEPS.map(([type, mode], position) => {
      const order = position + 1;
      const state =
        failAt === undefined || order < failAt.order
          ? { status: 'completed', outputs: OUTPUTS[order] ?? [] }
          : order === failAt.order
            ? {
                status: 'error',
                errorCode: failAt.code,
                ...(failAt.message ? { errorMessage: failAt.message } : {}),
              }
            : { status: 'pending' };
      return step({ id: `d${order}`, stepOrder: order, type, mode, ...state });
    }),
    failAt ? 'error' : 'completed',
  );
}

const otherRun = () =>
  run([step({}), step({ id: 's2', stepOrder: 2, type: 'extract_audio' })], 'completed');

function renderRun(body: RunResponse, extra: Record<string, Handler> = {}) {
  const calls = stubApi({
    'GET /api/v1/runs/r1': { status: 200, body },
    'GET /api/v1/runs/r1/inputs': { status: 200, body: [] },
    ...extra,
  });
  const { queryClient } = renderRoute(
    '/workflows/:workflowId/runs/:runId',
    '/workflows/w1/runs/r1',
    <main>
      <RunProgressPage />
    </main>,
  );
  return { calls, queryClient };
}

describe('RunProgressPage — a dub run', () => {
  beforeEach(() => {
    setToken('t', true);
    Object.assign(Element.prototype, { scrollIntoView });
  });
  afterEach(() => {
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    setToken(null);
    vi.unstubAllGlobals();
    vi.mocked(openInCurrentTab).mockClear();
  });

  it('shows the dubbed video first: a player and "Download video" above the folded details', async () => {
    const user = userEvent.setup();
    const { calls } = renderRun(dubRun(), { [`GET ${DUBBED_URL}`]: { status: 200, body: LINK } });

    const block = await screen.findByRole('region', { name: 'Your video' });
    await waitFor(() => expect(block.querySelector('video')).toHaveAttribute('src', LINK.url));
    expect(block.querySelector('video')).not.toHaveAttribute('autoplay');
    const main = screen.getByRole('main');
    expect(main.querySelectorAll('video')).toHaveLength(1);
    const details = within(main).getByRole('button', { name: 'Run details' });
    expect(details).toHaveAttribute('aria-expanded', 'false');
    expect(main.querySelector('.pipeline-item')).toBeNull();
    expect(within(main).queryByText('File: clip.mp4')).not.toBeInTheDocument();
    expect(within(main).queryByRole('button', { name: 'Retry run' })).not.toBeInTheDocument();
    await user.click(details);
    expect(within(main).getByText('File: clip.mp4')).toBeInTheDocument();
    expect(within(main).getByRole('button', { name: 'Retry run' })).toBeInTheDocument();
    const firstStep = main.querySelector('.pipeline-item');
    expect(
      block.compareDocumentPosition(firstStep!) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(within(main).getByText('Video (dubbed.mp4)')).toBeInTheDocument();

    const downloads = within(main)
      .getAllByRole('button')
      .filter((button) => button.textContent?.startsWith('Download'));
    expect(downloads[0]).toHaveTextContent('Download video');
    expect(within(block).getByRole('button', { name: 'Download video' })).toBe(downloads[0]);

    await user.click(downloads[0]!);
    await waitFor(() => expect(openInCurrentTab).toHaveBeenCalledWith(LINK.url));
    expect(calls.filter((call) => call.path === DUBBED_URL)).toHaveLength(2);
  });

  it('asks for one fresh link when the player cannot load, then says to download instead', async () => {
    const { calls } = renderRun(dubRun(), { [`GET ${DUBBED_URL}`]: { status: 200, body: LINK } });
    const block = await screen.findByRole('region', { name: 'Your video' });
    await waitFor(() => expect(block.querySelector('video')).toBeInTheDocument());

    fireEvent.error(block.querySelector('video')!);
    await waitFor(() => expect(calls.filter((call) => call.path === DUBBED_URL)).toHaveLength(2));
    expect(within(block).queryByRole('alert')).not.toBeInTheDocument();

    fireEvent.error(block.querySelector('video')!);
    expect(await within(block).findByRole('alert')).toHaveTextContent('Could not play the video.');
    expect(within(block).getByRole('button', { name: 'Download video' })).toBeInTheDocument();
  });

  it('offers the passport on a completed dub run, and keeps the video when it cannot be read', async () => {
    renderRun(dubRun(), {
      [`GET ${DUBBED_URL}`]: { status: 200, body: LINK },
      'GET /api/v1/runs/r1/passport': { status: 500, body: { status: 500 } },
    });

    const card = await screen.findByRole('region', { name: 'Video passport' });
    expect(await within(card).findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download video' })).toBeInTheDocument();
  });

  it.each([
    ['a failed dub run', () => dubRun({ order: 8, code: 'compose_failed' })],
    ['a dub run still going', () => ({ ...dubRun(), status: 'running' })],
    ['a completed run that is not a dub', otherRun],
  ])('offers no passport on %s', async (_, body) => {
    const { calls } = renderRun(body());

    await screen.findByText('File: clip.mp4');
    expect(screen.queryByRole('region', { name: 'Video passport' })).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/passport'))).toBe(false);
  });

  it('asks what to remember under the run details, without taking the focus', async () => {
    renderRun(dubRun(), {
      [`GET ${DUBBED_URL}`]: { status: 200, body: LINK },
      [`GET ${WORDING_PATH}`]: {
        status: 200,
        body: {
          status: 'ready',
          pairs: [{ zh: '家人们', vi: 'cả nhà ơi', current: null, declined: false }],
        },
      },
    });

    const card = await screen.findByRole('region', { name: 'Wording from your edits' });
    const details = screen.getByRole('button', { name: 'Run details' });
    expect(details.compareDocumentPosition(card) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(document.body).toHaveFocus();
  });

  it('keeps the video when the wording suggestions cannot be read', async () => {
    const { calls, queryClient } = renderRun(dubRun(), {
      [`GET ${DUBBED_URL}`]: { status: 200, body: LINK },
      [`GET ${WORDING_PATH}`]: { status: 500, body: { status: 500 } },
    });

    expect(await screen.findByRole('button', { name: 'Download video' })).toBeInTheDocument();
    await waitFor(() => expect(calls.some((call) => call.path === WORDING_PATH)).toBe(true));
    await settled(queryClient);
    expect(screen.getByRole('button', { name: 'Download video' })).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Wording from your edits' })).toBeNull();
  });

  it.each([
    ['a cancelled review', () => dubRun({ order: 5, code: 'APPROVAL_REJECTED' })],
    ['a run that never reached the review', () => dubRun({ order: 3, code: 'no_speech_detected' })],
    ['a run that is not a dub', otherRun],
  ])('asks for no wording suggestions after %s', async (_, body) => {
    const { calls, queryClient } = renderRun(body());

    await screen.findByText('File: clip.mp4');
    await settled(queryClient);
    expect(calls.some((call) => call.path === WORDING_PATH)).toBe(false);
  });

  it('shows no "Your video" block on a run that is not a dub', async () => {
    const { queryClient } = renderRun(otherRun());

    await screen.findByRole('button', { name: /Extract source audio/ });
    await settled(queryClient);
    expect(screen.queryByRole('region', { name: 'Your video' })).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Your video' })).not.toBeInTheDocument();
  });

  it.each([
    [
      1,
      'duration_exceeded',
      'This video is longer than 60 seconds. Trim it to 60 seconds or less and start again.',
    ],
    [1, 'no_audio_stream', 'This video has no sound to dub. Upload a video with speech.'],
    [3, 'no_speech_detected', "We couldn't hear any speech to dub in this video."],
    [
      4,
      'translation_invalid',
      "Couldn't produce a valid translation for this step. Try running again.",
    ],
    [6, 'separation_failed', "We couldn't separate the music from the voice in this video."],
    [8, 'compose_failed', "We couldn't build the final video. Try running again."],
    [
      8,
      'voice_alignment_failed',
      "We couldn't match the AI voice to the lines. Try running again.",
    ],
    [
      4,
      'dub_disabled',
      'Vietnamese dubbing was switched off while this video was being processed. Start again later.',
    ],
    [8, 'gpu_melted', 'This step stopped with an error.'],
  ])('step %i failing with %s shows its sentence', async (order, code, sentence) => {
    renderRun(dubRun({ order, code }));

    expect(await screen.findByRole('alert')).toHaveTextContent(sentence);
  });

  it('offers "Dub another video", opening the start form, on a failed dub run', async () => {
    renderRun(dubRun({ order: 8, code: 'compose_failed' }));

    expect(await screen.findByRole('link', { name: 'Dub another video' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
  });

  it.each([
    [6, 'a worker step'],
    [7, 'an inline step'],
  ])('reads a run_timeout on step %i (%s) with the dub timeout sentence', async (order) => {
    renderRun(dubRun({ order, code: 'run_timeout', message: 'Step exceeded its max run time' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(TIMEOUT);
    const main = screen.getByRole('main');
    expect(main).not.toHaveTextContent('Try a shorter file.');
    expect(main).not.toHaveTextContent('This step stopped before it finished.');
  });

  it('says "You cancelled this video." after a cancelled review', async () => {
    renderRun(dubRun({ order: 5, code: 'APPROVAL_REJECTED', message: 'Approval rejected' }));

    expect((await screen.findByRole('alert')).textContent).toBe('You cancelled this video.');
    expect(screen.getByRole('link', { name: 'Dub another video' })).toBeInTheDocument();
  });

  it('keeps the steps in view when a completed dub stored no video', async () => {
    const body = dubRun();
    const steps = (body.steps ?? []).map((entry, index, all) =>
      index === all.length - 1 ? { ...entry, outputs: [] } : entry,
    );
    renderRun({ ...body, steps });

    expect(await screen.findByRole('button', { name: /Extract source audio/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry run' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run details' })).not.toBeInTheDocument();
  });

  it('moves focus to the heading when completion folds the step that had it', async () => {
    const user = userEvent.setup();
    let body: RunResponse = { ...dubRun(), status: 'running' };
    const { queryClient } = renderRun(body, {
      'GET /api/v1/runs/r1': () => ({ status: 200, body }),
      [`GET ${DUBBED_URL}`]: { status: 200, body: LINK },
    });
    await user.click(await screen.findByRole('button', { name: /Extract source audio/ }));

    body = dubRun();
    await queryClient.invalidateQueries();
    const heading = await screen.findByRole('heading', { name: 'Run completed' });
    await waitFor(() => expect(heading).toHaveFocus());
  });

  it('leaves focus on the step when a run that is not a dub completes, then lists its origin last', async () => {
    const user = userEvent.setup();
    let body: RunResponse = { ...otherRun(), status: 'running' };
    const { queryClient } = renderRun(body, {
      'GET /api/v1/runs/r1': () => ({ status: 200, body }),
    });
    await user.click(await screen.findByRole('button', { name: /Extract source audio/ }));

    body = otherRun();
    await queryClient.invalidateQueries();
    await screen.findByRole('heading', { name: 'Run completed' });
    const step = screen.getByRole('button', { name: /Extract source audio/ });
    expect(step).toHaveFocus();
    const follows = (element: HTMLElement) =>
      step.compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING;
    expect(follows(screen.getByRole('button', { name: 'Retry run' }))).toBeTruthy();
    expect(follows(screen.getByText('File: clip.mp4'))).toBeTruthy();
  });

  it('keeps the way back and no dub link on a completed dub run', async () => {
    renderRun(dubRun(), { [`GET ${DUBBED_URL}`]: { status: 200, body: LINK } });

    await screen.findByRole('region', { name: 'Your video' });
    expect(screen.queryByRole('link', { name: 'Dub another video' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to workflow' })).toBeInTheDocument();
  });
});
