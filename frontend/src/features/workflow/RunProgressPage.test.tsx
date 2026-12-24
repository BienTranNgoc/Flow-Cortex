import {
  setToken,
  type EventStreamOptions,
  type RunResponse,
  type RunStepResponse,
  type ScriptRevisionResponse,
} from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { onTestFinished } from 'vitest';
import i18n from '../../lib/i18n';
import enWorkflow from '../../locales/en/workflow.json';
import viWorkflow from '../../locales/vi/workflow.json';
import {
  renderRoute as renderRouteBare,
  settled,
  stubApi as stubApiWithoutInputs,
  type FakeReply,
  type Handler,
} from '../../test/fakeApi';
import { stubMatchMedia } from '../../test/matchMedia';
import { stubModalDialog } from '../../test/modalDialog';
import { AD_VIDEO_FILM_WORKFLOW_ID } from './ad-video/adVideoSchemas';
import { openInCurrentTab } from './browser';
import { RunProgressPage } from './RunProgressPage';

vi.mock('./browser', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openInCurrentTab: vi.fn(),
}));

interface FakeStream {
  options: EventStreamOptions;
  closed: boolean;
}

const streams = vi.hoisted(() => ({ opened: [] as FakeStream[] }));

vi.mock('@flow-cortex/api-client', async (importOriginal) => ({
  ...(await importOriginal<object>()),
  openEventStream: (options: EventStreamOptions) => {
    const stream: FakeStream = { options, closed: false };
    streams.opened.push(stream);
    return {
      close: () => {
        stream.closed = true;
      },
    };
  },
}));

/** The streams the page holds open right now. */
function openStreams(): FakeStream[] {
  return streams.opened.filter((stream) => !stream.closed);
}

/** The server pushes an event on the page's open stream. */
function push(event = 'run.updated') {
  const stream = openStreams().at(-1);
  if (!stream) {
    throw new Error('the page holds no open stream');
  }
  act(() => stream.options.onEvent({ id: null, event, data: '{"runId":"r1"}' }));
}

/** The workflow the capabilities name as Ad Video; a suite of Ad Video runs sets it. */
let adVideoWorkflowId: string | undefined;

/** Every run here has no uploaded files unless a test says otherwise. */
function stubApi(routes: Record<string, Handler>) {
  return stubApiWithoutInputs({
    'GET /api/v1/runs/r1/inputs': { status: 200, body: [] },
    'GET /api/v1/runs/R1/inputs': { status: 200, body: [] },
    ...(adVideoWorkflowId && {
      'GET /api/v1/capabilities': { status: 200, body: { adVideoWorkflowId } },
    }),
    ...routes,
  });
}

function runReads(calls: Array<{ path: string }>): number {
  return calls.filter((call) => call.path === '/api/v1/runs/r1').length;
}

const ENGINE_WORDS = ['lease', 'executor', 'heartbeat', 'dispatch', 'capability'];
const MEMBER_PATH_WORDS = ['probe', 'engine', 'capability'];
const PROBE_OUTPUT =
  '{"container":"mov,mp4,m4a,3gp,3g2,mj2","durationMs":1000,"width":320,"height":240,"videoCodec":"h264","audioCodec":"aac"}';
const DETAILS = { name: 'video-details.json', mime: 'application/json', bytes: 4200 };
const AUDIO = { name: 'source-audio.wav', mime: 'audio/wav', bytes: 32044 };
const URL_PATH = '/api/v1/runs/r1/steps/1/outputs/video-details.json/url';
const AUDIO_URL_PATH = '/api/v1/runs/r1/steps/2/outputs/source-audio.wav/url';

function step(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  return {
    id: 's1',
    stepOrder: 1,
    type: 'probe',
    mode: 'remote',
    status: 'running',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    ...overrides,
  };
}

function run(steps: RunStepResponse[], overrides: Partial<RunResponse> = {}): RunResponse {
  return {
    id: 'r1',
    workflowId: 'w1',
    status: 'running',
    input: 'holiday clip.mp4',
    steps,
    insightPending: false,
    ...overrides,
  };
}

function completedCheck(output = PROBE_OUTPUT): RunResponse {
  return run(
    [
      step({
        status: 'completed',
        pickedUpAt: '2026-10-01T10:00:01Z',
        progressPercent: 100,
        output,
        outputs: [DETAILS],
      }),
    ],
    { status: 'completed' },
  );
}

function completedPipeline(): RunResponse {
  return run(
    [
      step({
        status: 'completed',
        pickedUpAt: '2026-10-01T10:00:01Z',
        progressPercent: 100,
        output: PROBE_OUTPUT,
        outputs: [DETAILS],
      }),
      step({
        id: 's2',
        stepOrder: 2,
        type: 'extract_audio',
        status: 'completed',
        pickedUpAt: '2026-10-01T10:00:02Z',
        progressPercent: 100,
        output: '{"sampleRate":16000,"channels":1,"codec":"pcm_s16le","timelineOriginMs":0}',
        outputs: [AUDIO],
      }),
    ],
    { status: 'completed' },
  );
}

/** The page renders inside the shell's single `main`, so the harness supplies it. */
function renderRoute(...[path, url, element, extra]: Parameters<typeof renderRouteBare>) {
  return renderRouteBare(path, url, <main>{element}</main>, extra);
}

/** Only the run is served: the page must not need the workflow to show it. */
function renderRun(body: RunResponse, extra: Record<string, Handler> = {}) {
  const calls = stubApi({
    'GET /api/v1/runs/r1': { status: 200, body },
    ...extra,
  });
  const { queryClient } = renderRoute(
    '/workflows/:workflowId/runs/:runId',
    '/workflows/w1/runs/r1',
    <RunProgressPage />,
  );
  return { calls, queryClient };
}

/** The page's main text shown to members. */
function memberText(): string {
  return screen.getByRole('main').textContent ?? '';
}

/** jsdom's Blob has no `text()`. */
function readBlob(blob: Blob): Promise<string> {
  return new Promise((resolve) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.readAsText(blob);
  });
}

function occurrences(text: string, part: string): number {
  return text.split(part).length - 1;
}

/** React Flow measures nodes through ResizeObserver and element sizes, which jsdom lacks. */
function stubFlowEnvironment() {
  class Observer {
    constructor(private readonly callback: ResizeObserverCallback) {}
    observe(target: Element) {
      this.callback(
        [{ target, contentRect: { width: 1000, height: 600 } } as ResizeObserverEntry],
        this as unknown as ResizeObserver,
      );
    }
    unobserve() {}
    disconnect() {}
  }
  vi.stubGlobal('ResizeObserver', Observer);
  vi.stubGlobal(
    'DOMMatrixReadOnly',
    class {
      m22 = 1;
    },
  );
  vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockReturnValue(240);
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(80);
  Object.assign(SVGElement.prototype, { getBBox: () => ({ x: 0, y: 0, width: 0, height: 0 }) });
}

describe('RunProgressPage', () => {
  // jsdom has no layout, so it has no scrollIntoView either.
  const scrollIntoView = vi.fn();
  beforeEach(() => {
    setToken('t', true);
    streams.opened.length = 0;
    scrollIntoView.mockClear();
    Object.assign(Element.prototype, { scrollIntoView });
  });
  afterEach(() => {
    adVideoWorkflowId = undefined;
    Reflect.deleteProperty(Element.prototype, 'scrollIntoView');
    setToken(null);
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("shows each step's charge beside its estimate and the new charge after the next read", async () => {
    const llmStep = (overrides: Partial<RunStepResponse>) =>
      step({ type: 'llm.text', mode: 'inline', estimatedCredits: 25, ...overrides });
    let body = run([llmStep({ status: 'running', chargedCredits: 0 })]);
    const calls = stubApi({ 'GET /api/v1/runs/r1': () => ({ status: 200, body }) });
    renderRoute('/workflows/:workflowId/runs/:runId', '/workflows/w1/runs/r1', <RunProgressPage />);

    expect(await screen.findAllByText('Charged 0 / estimate 25 credits')).not.toHaveLength(0);

    body = run([llmStep({ status: 'completed', chargedCredits: 25 })]);
    const reads = runReads(calls);
    push();
    await waitFor(() => expect(runReads(calls)).toBeGreaterThan(reads));

    expect(await screen.findAllByText('Charged 25 / estimate 25 credits')).not.toHaveLength(0);
    expect(screen.queryByText('Charged 0 / estimate 25 credits')).not.toBeInTheDocument();
  });

  it('sends a check recorded by the CV Checker page back to the run history', async () => {
    stubApi({
      'GET /api/v1/runs/r1': {
        status: 200,
        body: run([step({ id: 'r1', type: 'evaluate_cv', status: 'completed' })], {
          status: 'completed',
        }),
      },
    });
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/workflows/w1/runs/r1']}>
          <Routes>
            <Route path="/workflows/:workflowId/runs/:runId" element={<RunProgressPage />} />
            <Route path="/runs" element={<p>history</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    );

    expect(await screen.findByText('history')).toBeInTheDocument();
  });

  it("shows a run of a member's own workflow that only evaluates a CV", async () => {
    renderRun(
      run([step({ type: 'evaluate_cv', status: 'completed' })], { status: 'completed' }),
    );

    expect(await screen.findByRole('heading', { level: 1 })).toBeInTheDocument();
  });

  it('shows placeholders in a busy region, with the loading label, while the run loads', () => {
    stubApi({ 'GET /api/v1/runs/r1': () => new Promise<FakeReply>(() => {}) });
    const { container } = renderRoute(
      '/workflows/:workflowId/runs/:runId',
      '/workflows/w1/runs/r1',
      <RunProgressPage />,
    );

    const busy = container.querySelector('[aria-busy="true"]');
    expect(busy).not.toBeNull();
    expect(within(busy as HTMLElement).getByText('Loading run…')).toHaveClass('visually-hidden');
    expect(container.querySelector('.skeleton-card')).not.toBeNull();
  });

  it('shows an error block for a server error, and Retry asks for the run again', async () => {
    let answered = 0;
    const calls = stubApi({
      'GET /api/v1/runs/r1': () => {
        answered += 1;
        return answered === 1
          ? { status: 500, body: { status: 500 } }
          : { status: 200, body: run([step()]) };
      },
    });
    renderRoute('/workflows/:workflowId/runs/:runId', '/workflows/w1/runs/r1', <RunProgressPage />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Could not load this run');
    await userEvent.click(within(alert).getByRole('button', { name: 'Retry' }));

    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
    expect(calls.filter((call) => call.path === '/api/v1/runs/r1')).toHaveLength(2);
  });

  it('shows a persistent 404 as an error with a link back to the runs, and no Retry', async () => {
    const calls = stubApi({
      'GET /api/v1/runs/r1': { status: 404, body: { status: 404 } },
    });
    renderRoute('/workflows/:workflowId/runs/:runId', '/workflows/w1/runs/r1', <RunProgressPage />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('This run does not exist or is no longer available.');
    expect(within(alert).queryByRole('button')).not.toBeInTheDocument();
    expect(within(alert).getByRole('link', { name: 'Back to runs' })).toHaveAttribute(
      'href',
      '/runs',
    );
    expect(calls.filter((call) => call.path === '/api/v1/runs/r1')).toHaveLength(1);
  });

  it('names the checked file as text', async () => {
    renderRun(run([step()], { input: '<img src=x onerror=alert(1)>holiday clip.mp4' }));

    expect(
      await screen.findByText('File: <img src=x onerror=alert(1)>holiday clip.mp4'),
    ).toBeInTheDocument();
    expect(screen.getByRole('main').querySelector('img')).toBeNull();
  });

  it('shows "File: holiday clip.mp4" for a run whose first step is remote', async () => {
    renderRun(run([step()]));

    expect(await screen.findByText('File: holiday clip.mp4')).toBeInTheDocument();
  });

  it("takes each step's mode from the run itself and never loads the workflow, which may have changed since", async () => {
    const { calls, queryClient } = renderRun(
      run(
        [
          step({
            status: 'error',
            errorCode: 'queue_timeout',
            errorMessage: 'Not picked up in time',
          }),
        ],
        {
          status: 'error',
        },
      ),
    );

    expect(await screen.findByText('File: holiday clip.mp4')).toBeInTheDocument();
    expect(
      screen.getByText('The media engine was too busy to start this in time. Try running again.'),
    ).toBeInTheDocument();
    await settled(queryClient);
    expect(calls.map((call) => call.path).sort()).toEqual([
      '/api/v1/capabilities',
      '/api/v1/runs/r1',
      '/api/v1/runs/r1/inputs',
    ]);
  });

  it('shows no file line for a run whose first step is inline', async () => {
    const { queryClient } = renderRun(
      run([step({ type: 'echo', mode: 'inline' })], { input: 'hello' }),
    );

    await screen.findByText('Step 1');
    await settled(queryClient);
    expect(screen.queryByText(/^File:/)).not.toBeInTheDocument();
  });

  it('shows "Waiting to start…" for a running step that was not picked up yet', async () => {
    renderRun(run([step()]));

    expect(await screen.findByText('Waiting to start…')).toBeInTheDocument();
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
  });

  it('labels a running step that was not picked up yet "Waiting", and "Running" once it was', async () => {
    renderRun(
      run([
        step(),
        step({ id: 's2', stepOrder: 2, pickedUpAt: '2026-10-01T10:00:01Z', progressPercent: 10 }),
      ]),
    );

    await screen.findByText('Waiting to start…');
    const pills = [
      ...screen.getByRole('main').querySelectorAll('.pipeline-node .run-step-status'),
    ].map((pill) => pill.textContent);
    expect(pills).toEqual(['Waiting', 'Running']);
  });

  it('shows the progress once the step was picked up', async () => {
    renderRun(run([step({ pickedUpAt: '2026-10-01T10:00:01Z', progressPercent: 40 })]));

    const bar = await screen.findByRole('progressbar');
    expect(bar).toHaveAttribute('value', '40');
    expect(screen.getByText('40 %')).toBeInTheDocument();
    expect(screen.queryByText('Waiting to start…')).not.toBeInTheDocument();
  });

  it('notes a redelivered job as "Retried N×" and says nothing for a first delivery', async () => {
    renderRun(
      run([
        step({ pickedUpAt: '2026-10-01T10:00:01Z', deliveryCount: 2 }),
        step({
          id: 's2',
          stepOrder: 2,
          type: 'echo',
          mode: 'inline',
          status: 'pending',
          deliveryCount: 0,
        }),
      ]),
    );

    expect(await screen.findByText('Retried 2×')).toBeInTheDocument();
    expect(screen.getAllByText(/Retried/)).toHaveLength(1);
  });

  const engineMessage = 'Lease expired: executor heartbeat lost after dispatch (capability probe)';

  describe.each<[string | null, string | null, string]>([
    ['input_rejected', engineMessage, "We couldn't use that uploaded file. Upload it again."],
    [
      'probe_failed',
      engineMessage,
      "We couldn't read that file as audio or video. Upload a video or audio file (for example .mp4).",
    ],
    ['lease_expired', engineMessage, 'The media engine stopped responding. Try running again.'],
    [
      'queue_timeout',
      engineMessage,
      'The media engine was too busy to start this in time. Try running again.',
    ],
    [
      'run_timeout',
      engineMessage,
      'This file took too long to process and was stopped. Try a shorter file.',
    ],
    ['media_disabled', engineMessage, 'The media engine is switched off right now.'],
    ['contract_violation', engineMessage, 'The media engine rejected this job. Try again later.'],
    [
      'provider_request_failed',
      'transient retry budget exhausted after 3 redeliveries: upstream_temporarily_unavailable',
      'The AI service is temporarily unavailable and could not finish this step. Try running again in a few minutes.',
    ],
    [null, 'Unsupported step type: resize', 'This step stopped with an error.'],
    ['thumbnail_failed', 'The thumbnail could not be made.', 'This step stopped with an error.'],
    [null, null, 'This step stopped with an error.'],
  ])('a remote step that ended in error with code %s and message %s', (code, message, sentence) => {
    beforeEach(() => {
      renderRun(
        run(
          [
            step({
              status: 'error',
              pickedUpAt: '2026-10-01T10:00:01Z',
              ...(code === null ? {} : { errorCode: code }),
              ...(message === null ? {} : { errorMessage: message }),
            }),
          ],
          { status: 'error', errorMessage: engineMessage },
        ),
      );
    });

    it('shows the member sentence once, never the engine message', async () => {
      await screen.findByText(sentence);
      const text = memberText();

      expect(occurrences(text, sentence)).toBe(1);
      expect(text).not.toContain(engineMessage);
      if (message !== null) {
        expect(text).not.toContain(message);
      }
      for (const word of ENGINE_WORDS) {
        expect(text.toLowerCase()).not.toContain(word);
      }
    });

    it('hides technical error codes from members and keeps the way back to the workflow', async () => {
      await screen.findByText(sentence);
      const codes = screen.getByRole('main').querySelectorAll('.run-step-code');

      expect(codes).toHaveLength(0);
      if (code !== null) {
        expect(memberText()).not.toContain(code);
      }
      expect(screen.getByRole('link', { name: 'Back to workflow' })).toHaveAttribute(
        'href',
        '/workflows/w1',
      );
    });
  });

  it.each(['queue_timeout', 'lease_expired', 'run_timeout'])(
    'says an inline step closed with %s stopped before it finished, without naming the media engine',
    async (code) => {
      renderRun(
        run(
          [
            step({
              type: 'echo',
              mode: 'inline',
              status: 'error',
              errorCode: code,
              errorMessage: engineMessage,
            }),
          ],
          { status: 'error', input: 'hello' },
        ),
      );

      expect(
        await screen.findByText('This step stopped before it finished. Try running again.'),
      ).toBeInTheDocument();
      expect(memberText().toLowerCase()).not.toContain('media engine');
      expect(screen.getByRole('main').querySelector('.run-step-code')).toBeNull();
    },
  );

  it('uses AI-step timeout wording rather than file wording when generate_script hits run_timeout', async () => {
    renderRun(
      run(
        [
          step({
            type: 'generate_script',
            mode: 'remote',
            status: 'error',
            pickedUpAt: '2026-10-01T10:00:01Z',
            errorCode: 'run_timeout',
            errorMessage: 'run deadline exceeded',
          }),
        ],
        { status: 'error', errorMessage: 'run deadline exceeded' },
      ),
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('This step took too long and was stopped. Try running again.');
    expect(alert.textContent?.toLowerCase()).not.toContain('file');
    expect(screen.getByRole('main').querySelector('.run-step-code')).toBeNull();
  });

  it('announces the retry advice with the sentence of a retryable failure', async () => {
    renderRun(
      run(
        [
          step({
            type: 'probe',
            mode: 'remote',
            status: 'error',
            pickedUpAt: '2026-10-01T10:00:01Z',
            errorCode: 'lease_expired',
            errorMessage: engineMessage,
            failure: { category: 'timeout', source: 'system', retryable: true, recovery: 'retry' },
          }),
        ],
        { status: 'error', errorMessage: engineMessage },
      ),
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(enWorkflow.stepError.lease_expired);
    expect(alert).toHaveTextContent('You can run this step again.');
  });

  it('reads the category sentence and its advice for a code without its own sentence', async () => {
    renderRun(
      run(
        [
          step({
            type: 'probe',
            mode: 'remote',
            status: 'error',
            pickedUpAt: '2026-10-01T10:00:01Z',
            errorCode: 'iterate_source_not_list',
            errorMessage: engineMessage,
            failure: { category: 'handoff', source: 'system', retryable: false, recovery: 'edit_workflow' },
          }),
        ],
        { status: 'error', errorMessage: engineMessage },
      ),
    );

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(enWorkflow.stepError.category.handoff);
    expect(alert).toHaveTextContent('Fix this step in the workflow, then start a new run.');
    expect(alert.textContent).not.toContain(engineMessage);
  });

  it('explains a run that failed with no failing step', async () => {
    renderRun(
      run([step({ status: 'completed', pickedUpAt: '2026-10-01T10:00:01Z', output: 'hello' })], {
        status: 'error',
        errorMessage: engineMessage,
      }),
    );

    expect(await screen.findByRole('alert')).toHaveTextContent('This step stopped with an error.');
    expect(memberText()).not.toContain(engineMessage);
    expect(screen.getByRole('button', { name: /Inspect the file/ })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
  });

  it('shows a completed step whose output the API sends as null as one without a result', async () => {
    const nothing = { output: null, editedOutput: null } as unknown as Partial<RunStepResponse>;
    renderRun(
      run([step({ type: 'echo', mode: 'inline', status: 'completed', ...nothing })], {
        status: 'completed',
        input: '',
      }),
    );

    expect(await screen.findByText('This step finished without a result.')).toBeInTheDocument();
  });

  it('renders a structured output as labelled fields with the technical ones hidden', async () => {
    renderRun(completedCheck());

    await screen.findByText('Duration');
    const fields = screen.getByRole('main').querySelector('dl');
    expect(fields).not.toBeNull();
    const pairs = [...fields!.querySelectorAll('dt')].map((term) => [
      term.textContent,
      term.nextElementSibling?.textContent,
    ]);
    expect(pairs).toEqual([
      ['Duration', '1.0 s'],
      ['Dimensions', '320 × 240'],
      ['Video codec', 'h264'],
      ['Audio codec', 'aac'],
    ]);
    expect(screen.getByRole('main').textContent).not.toContain('{');
    expect(screen.getByRole('main').textContent).not.toContain('mov,mp4');
  });

  it('reveals the full JSON, container included, under "Show raw"', async () => {
    const user = userEvent.setup();
    renderRun(completedCheck());

    await user.click(await screen.findByRole('button', { name: 'Show raw' }));

    expect(screen.getByRole('main').textContent).toContain(
      '"container": "mov,mp4,m4a,3gp,3g2,mj2"',
    );
  });

  it('leaves out absent fields of an audio-only file', async () => {
    renderRun(
      completedCheck(
        '{"container":"mov,mp4,m4a","durationMs":61234,"width":null,"height":null,"videoCodec":null,"audioCodec":"aac"}',
      ),
    );

    await screen.findByText('Audio codec');
    const terms = [...screen.getByRole('main').querySelectorAll('dt')].map(
      (term) => term.textContent,
    );
    expect(terms).toEqual(['Duration', 'Audio codec']);
    expect(screen.getByText('61.2 s')).toBeInTheDocument();
    expect(screen.getByRole('main').textContent).not.toContain('null');
  });

  it('leaves out a labelled field whose value is not a plain value', async () => {
    renderRun(
      completedCheck('{"durationMs":1000,"videoCodec":{"name":"h264"},"audioCodec":"aac"}'),
    );

    await screen.findByText('Audio codec');
    const terms = [...screen.getByRole('main').querySelectorAll('dt')].map(
      (term) => term.textContent,
    );
    expect(terms).toEqual(['Duration', 'Audio codec']);
    expect(screen.getByRole('main').textContent).not.toContain('[object Object]');
  });

  it('shows a plain output as text', async () => {
    renderRun(
      run(
        [
          step({
            type: 'echo',
            mode: 'inline',
            status: 'completed',
            pickedUpAt: '2026-10-01T10:00:01Z',
            output: 'hello',
          }),
        ],
        { status: 'completed', input: 'hello' },
      ),
    );

    expect(await screen.findByText('hello')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show raw' })).not.toBeInTheDocument();
    expect(screen.getByRole('main').querySelector('dl')).toBeNull();
  });

  it('offers the summary first, then the technical details', async () => {
    renderRun(completedCheck());

    await screen.findByRole('button', { name: 'Download summary (.txt)' });
    const names = within(screen.getByRole('main'))
      .getAllByRole('button')
      .map((button) => button.textContent)
      .filter((name) => name?.startsWith('Download'));
    expect(names).toEqual(['Download summary (.txt)', 'Download technical details (JSON file)']);
  });

  it('saves video-summary.txt built from the same labelled fields, in the current tab', async () => {
    const user = userEvent.setup();
    const blobs: Blob[] = [];
    // jsdom implements neither, so they are defined for this test only, then removed again.
    Object.assign(URL, {
      createObjectURL: (blob: Blob) => {
        blobs.push(blob);
        return 'blob:summary';
      },
      revokeObjectURL: () => {},
    });
    onTestFinished(() => {
      Reflect.deleteProperty(URL, 'createObjectURL');
      Reflect.deleteProperty(URL, 'revokeObjectURL');
    });
    const clicked: HTMLAnchorElement[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      clicked.push(this);
    });
    const open = vi.spyOn(window, 'open').mockImplementation(() => null);
    renderRun(completedCheck());

    await user.click(await screen.findByRole('button', { name: 'Download summary (.txt)' }));

    expect(clicked).toHaveLength(1);
    expect(clicked[0]!.getAttribute('download')).toBe('video-summary.txt');
    expect(clicked[0]!.getAttribute('href')).toBe('blob:summary');
    expect(clicked[0]!.target).toBe('');
    expect(open).not.toHaveBeenCalled();
    expect(blobs[0]!.type).toBe('text/plain;charset=utf-8');
    expect(await readBlob(blobs[0]!)).toBe(
      'File: holiday clip.mp4\nDuration: 1.0 s\nDimensions: 320 × 240\nVideo codec: h264\nAudio codec: aac\n',
    );
  });

  it('requests the technical details URL on demand and opens it in the current tab', async () => {
    const user = userEvent.setup();
    let answer!: (reply: FakeReply) => void;
    const reply = new Promise<FakeReply>((resolve) => (answer = resolve));
    const open = vi.spyOn(window, 'open').mockImplementation(() => null);
    const { calls } = renderRun(completedCheck(), { [`GET ${URL_PATH}`]: () => reply });

    await user.click(
      await screen.findByRole('button', { name: 'Download technical details (JSON file)' }),
    );

    const busy = await screen.findByRole('button', { name: 'Getting the file…' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    expect(busy).toBeEnabled();
    busy.focus();
    expect(busy).toHaveFocus();
    await user.click(busy);
    answer({
      status: 200,
      body: {
        url: 'http://localhost:9000/flowcortex-media/x?sig=1',
        expiresAt: '2026-10-01T10:15:00Z',
      },
    });

    await waitFor(() =>
      expect(openInCurrentTab).toHaveBeenCalledWith(
        'http://localhost:9000/flowcortex-media/x?sig=1',
      ),
    );
    expect(calls.filter((call) => call.path === URL_PATH)).toHaveLength(1);
    expect(open).not.toHaveBeenCalled();
  });

  it('says "Could not get download link" inline and re-enables the action when the request fails', async () => {
    const user = userEvent.setup();
    renderRun(completedCheck(), { [`GET ${URL_PATH}`]: { status: 404, body: { status: 404 } } });

    await user.click(
      await screen.findByRole('button', { name: 'Download technical details (JSON file)' }),
    );

    expect(await screen.findByText('Could not get download link')).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: 'Download technical details (JSON file)' }),
    ).not.toHaveAttribute('aria-disabled', 'true');
  });

  it('renders metadata and WAV download button for a completed extract_audio step', async () => {
    const user = userEvent.setup();
    renderRun(completedPipeline());

    await screen.findByText('Sample rate');
    const panel = within(screen.getByRole('region', { name: 'Extract source audio' }));
    expect(panel.getByText('16000')).toBeInTheDocument();
    expect(panel.getByText('1')).toBeInTheDocument();
    expect(panel.getByText('pcm_s16le')).toBeInTheDocument();

    expect(
      screen.getByRole('button', { name: 'Download extracted audio (WAV)' }),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Inspect the file/ }));
    expect(screen.getByRole('button', { name: 'Download summary (.txt)' })).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: 'Download technical details (JSON file)' }),
    ).toBeInTheDocument();
  });

  it('requests the extracted audio WAV URL on demand and opens it in the current tab', async () => {
    const user = userEvent.setup();
    let answer!: (reply: FakeReply) => void;
    const reply = new Promise<FakeReply>((resolve) => (answer = resolve));
    const open = vi.spyOn(window, 'open').mockImplementation(() => null);
    const { calls } = renderRun(completedPipeline(), { [`GET ${AUDIO_URL_PATH}`]: () => reply });

    await user.click(await screen.findByRole('button', { name: 'Download extracted audio (WAV)' }));

    const busy = await screen.findByRole('button', { name: 'Getting the file…' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    expect(busy).toBeEnabled();
    busy.focus();
    expect(busy).toHaveFocus();
    await user.click(busy);
    answer({
      status: 200,
      body: {
        url: 'http://localhost:9000/flowcortex-media/wav?sig=2',
        expiresAt: '2026-10-01T10:15:00Z',
      },
    });

    await waitFor(() =>
      expect(openInCurrentTab).toHaveBeenCalledWith(
        'http://localhost:9000/flowcortex-media/wav?sig=2',
      ),
    );
    expect(calls.filter((call) => call.path === AUDIO_URL_PATH)).toHaveLength(1);
    expect(open).not.toHaveBeenCalled();
  });

  it('says "Could not get download link" inline and re-enables the WAV download action when the request fails', async () => {
    const user = userEvent.setup();
    renderRun(completedPipeline(), {
      [`GET ${AUDIO_URL_PATH}`]: { status: 404, body: { status: 404 } },
    });

    await user.click(await screen.findByRole('button', { name: 'Download extracted audio (WAV)' }));

    expect(await screen.findByText('Could not get download link')).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: 'Download extracted audio (WAV)' }),
    ).not.toHaveAttribute('aria-disabled', 'true');
  });

  it('uses no probe, engine or capability word in a label, link or file name', async () => {
    renderRun(completedCheck());

    await screen.findByRole('button', { name: 'Download summary (.txt)' });
    const main = screen.getByRole('main');
    const labels = [
      ...[...main.querySelectorAll('button, a, dt, label, h1, h2')].map(
        (element) => element.textContent ?? '',
      ),
      'video-summary.txt',
      DETAILS.name,
    ];
    for (const label of labels) {
      for (const word of MEMBER_PATH_WORDS) {
        expect(label.toLowerCase()).not.toContain(word);
      }
    }
  });

  describe('a run waiting for approval', () => {
    const TASKS_PATH = '/api/v1/runs/r1/review-tasks';
    const APPROVE = 'POST /api/v1/review-tasks/t1/approve';
    const REJECT = 'POST /api/v1/review-tasks/t1/reject';
    const TASK = {
      id: 't1',
      runId: 'r1',
      runStepId: 's2',
      reviewType: 'APPROVAL_CHECKPOINT',
      status: 'pending',
      originalPayload: 'Draft caption',
    };

    function waiting(): RunResponse {
      return run(
        [
          step({ type: 'echo', mode: 'inline', status: 'completed', output: 'Draft caption' }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'APPROVAL_CHECKPOINT',
            mode: 'inline',
            status: 'pending',
          }),
        ],
        { status: 'waiting_approval', input: 'Draft caption' },
      );
    }

    /** Serves the paused run until a decision succeeds, then the run as it continues. */
    function renderWaiting(decisions: Record<string, Handler> = {}) {
      let decided = false;
      const decide = (handler: Handler) => async () => {
        const reply = typeof handler === 'function' ? await handler() : handler;
        decided = reply.status < 400;
        return reply;
      };
      const calls = stubApi({
        'GET /api/v1/runs/r1': () => ({
          status: 200,
          body: decided ? { ...waiting(), status: 'running' } : waiting(),
        }),
        [`GET ${TASKS_PATH}`]: {
          status: 200,
          body: [{ ...TASK, status: 'approved', id: 't0' }, TASK],
        },
        ...Object.fromEntries(
          Object.entries(decisions).map(([route, handler]) => [route, decide(handler)]),
        ),
      });
      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );
      return calls;
    }

    it('says it is waiting, refetches on a pushed update, and shows the pending content with Approve and Reject', async () => {
      const calls = renderWaiting();

      expect(
        await screen.findByRole('heading', { name: 'Waiting for your approval' }),
      ).toBeInTheDocument();
      expect(await screen.findByLabelText('Content to approve')).toHaveValue('Draft caption');
      expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Reject' })).toBeInTheDocument();
      const review = screen.getByRole('button', { name: /Review/ });
      expect(review).toHaveTextContent('Needs you');
      expect(review).toHaveAttribute('aria-pressed', 'true');
      expect(openStreams().map((stream) => stream.options.topics)).toEqual([['run:r1']]);
      const reads = runReads(calls);
      push();
      await waitFor(() => expect(runReads(calls)).toBeGreaterThan(reads));
    });

    it('approves the edited content and moves on with the run', async () => {
      const user = userEvent.setup();
      const calls = renderWaiting({
        [APPROVE]: { status: 200, body: { ...TASK, status: 'approved' } },
      });

      const content = await screen.findByLabelText('Content to approve');
      await user.clear(content);
      await user.type(content, 'Final caption');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/approve',
          body: { reviewedPayload: 'Final caption' },
        }),
      );
      expect(await screen.findByRole('heading', { name: 'Run in progress' })).toBeInTheDocument();
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
    });

    it('approves without a body when the content was not changed', async () => {
      const user = userEvent.setup();
      const calls = renderWaiting({
        [APPROVE]: { status: 200, body: { ...TASK, status: 'approved' } },
      });

      await screen.findByLabelText('Content to approve');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/approve',
          body: undefined,
        }),
      );
    });

    it('rejects the pending content', async () => {
      const user = userEvent.setup();
      const calls = renderWaiting({
        [REJECT]: { status: 200, body: { ...TASK, status: 'rejected' } },
      });

      await screen.findByLabelText('Content to approve');
      await user.click(screen.getByRole('button', { name: 'Reject' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/reject',
          body: undefined,
        }),
      );
      expect(calls.some((call) => call.path.endsWith('/approve'))).toBe(false);
    });

    it('says the approval failed when the request itself broke', async () => {
      const user = userEvent.setup();
      renderWaiting({
        [APPROVE]: { status: 500, body: { status: 500, detail: 'boom' } },
      });

      await screen.findByLabelText('Content to approve');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      expect(await screen.findByRole('alert')).toHaveTextContent('Could not approve this step');
      expect(screen.getByRole('button', { name: 'Approve' })).toHaveAttribute('aria-busy', 'false');
    });

    it('says the step was already decided when the approval loses the race', async () => {
      const user = userEvent.setup();
      renderWaiting({
        [APPROVE]: {
          status: 409,
          body: { status: 409, detail: 'This step is no longer waiting for review' },
        },
      });

      await screen.findByLabelText('Content to approve');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      expect(await screen.findByRole('alert')).toHaveTextContent(
        'This step is no longer waiting for review',
      );
    });

    it('shows no review for a finished run', async () => {
      const { calls, queryClient } = renderRun(completedCheck());

      await screen.findByRole('heading', { name: 'Run completed' });
      await settled(queryClient);
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
      expect(calls.some((call) => call.path === TASKS_PATH)).toBe(false);
    });
  });

  describe('a ad video script checkpoint', () => {
    const REVISIONS = '/api/v1/review-tasks/t1/revisions';
    const APPROVE = 'POST /api/v1/review-tasks/t1/approve';
    const SCRIPT_TASK = {
      id: 't1',
      runId: 'r1',
      runStepId: 's2',
      reviewType: 'APPROVAL_CHECKPOINT',
      status: 'pending',
      originalPayload: 'Draft caption',
      version: 3,
      currentRevisionId: 'rev1',
    };
    const REVISION = {
      id: 'rev1',
      runId: 'r1',
      reviewTaskId: 't1',
      revisionNumber: 1,
      content: 'Draft caption',
      createdBy: 'u1',
      createdAt: '2026-10-11T00:00:00Z',
    };

    /** Serves a script checkpoint whose revisions the test can grow as the reviewer edits. */
    function renderScript(
      revisions: ScriptRevisionResponse[],
      extra: Record<string, Handler> = {},
    ) {
      const calls = stubApi({
        'GET /api/v1/runs/r1': {
          status: 200,
          body: run(
            [
              step({
                type: 'generate_script',
                mode: 'remote',
                status: 'completed',
                output: 'Draft caption',
              }),
              step({
                id: 's2',
                stepOrder: 2,
                type: 'APPROVAL_CHECKPOINT',
                mode: 'inline',
                status: 'pending',
              }),
            ],
            { status: 'waiting_approval', input: 'Draft caption' },
          ),
        },
        'GET /api/v1/runs/r1/review-tasks': () => ({
          status: 200,
          body: [
            {
              ...SCRIPT_TASK,
              currentRevisionId: revisions.at(-1)?.id,
              version: 2 + revisions.length,
            },
          ],
        }),
        [`GET ${REVISIONS}`]: { status: 200, body: revisions },
        ...extra,
      });
      const { queryClient } = renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );
      return { calls, queryClient };
    }

    it('lists the revisions and edits into a new one instead of a local draft', async () => {
      const user = userEvent.setup();
      const { calls } = renderScript([REVISION], {
        [`POST ${REVISIONS}`]: {
          status: 200,
          body: {
            ...REVISION,
            id: 'rev2',
            revisionNumber: 2,
            content: 'Kịch bản mới',
            reviewTaskVersion: 4,
          },
        },
      });

      expect(await screen.findByLabelText('Script to approve')).toHaveValue('Draft caption');
      expect(screen.getByRole('combobox', { name: 'Script revisions' })).toHaveValue('rev1');

      await user.clear(screen.getByLabelText('Script to approve'));
      await user.type(screen.getByLabelText('Script to approve'), 'Kịch bản mới');
      await user.click(screen.getByRole('button', { name: 'Save revision' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: REVISIONS,
          body: { content: 'Kịch bản mới', expectedVersion: 3 },
        }),
      );
      await waitFor(() =>
        expect(screen.queryByRole('button', { name: 'Restore saved revision' })).not.toBeInTheDocument(),
      );
    });

    it('refreshes the run after a revision save without refetching the uploaded files', async () => {
      const user = userEvent.setup();
      const { calls } = renderScript([REVISION], {
        [`POST ${REVISIONS}`]: {
          status: 200,
          body: { ...REVISION, id: 'rev2', revisionNumber: 2, content: 'Edited', reviewTaskVersion: 4 },
        },
      });
      const reads = (path: string) => calls.filter((call) => call.path === path).length;

      await user.clear(await screen.findByLabelText('Script to approve'));
      await waitFor(() => expect(reads('/api/v1/runs/r1/inputs')).toBe(1));
      await user.type(screen.getByLabelText('Script to approve'), 'Edited');
      await user.click(screen.getByRole('button', { name: 'Save revision' }));

      await waitFor(() => expect(reads('/api/v1/runs/r1')).toBeGreaterThan(1));
      expect(reads('/api/v1/runs/r1/inputs')).toBe(1);
    });

    it('approves the revision it is showing, not the text in the box', async () => {
      const user = userEvent.setup();
      const { calls } = renderScript([REVISION], {
        [APPROVE]: {
          status: 200,
          body: { ...SCRIPT_TASK, status: 'approved', approvedRevisionId: 'rev1' },
        },
      });

      await screen.findByLabelText('Script to approve');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/approve',
          body: { revisionId: 'rev1', expectedVersion: 3 },
        }),
      );
    });

    it('says the script moved on when a stale tab loses the approval', async () => {
      const user = userEvent.setup();
      renderScript([REVISION], {
        [APPROVE]: { status: 409, body: { status: 409, detail: 'Revision is no longer current' } },
      });

      await screen.findByLabelText('Script to approve');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      expect(await screen.findByRole('alert')).toHaveTextContent(
        'This script moved on in another tab.',
      );
    });

    it('marks an unsaved edit and keeps the save button live only while dirty', async () => {
      const user = userEvent.setup();
      renderScript([REVISION]);

      await screen.findByLabelText('Script to approve');
      expect(screen.queryByText(enWorkflow.script.unsavedBadge)).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Save revision' })).toBeDisabled();

      await user.type(screen.getByLabelText('Script to approve'), '!');

      expect(await screen.findByText(enWorkflow.script.unsavedBadge)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Save revision' })).toBeEnabled();
    });

    it('does not create a duplicate revision when save is clicked without changes', async () => {
      const user = userEvent.setup();
      const { calls } = renderScript([REVISION]);

      await screen.findByLabelText('Script to approve');
      await user.click(screen.getByRole('button', { name: 'Save revision' }));

      expect(calls.some((call) => call.method === 'POST' && call.path === REVISIONS)).toBe(false);
    });

    it('retries approval of the saved draft without creating another revision', async () => {
      const user = userEvent.setup();
      const revisions = [REVISION];
      let approvalAttempts = 0;
      const { calls } = renderScript(revisions, {
        [`POST ${REVISIONS}`]: () => {
          const created = { ...REVISION, id: 'rev2', revisionNumber: 2, content: 'Draft caption!' };
          revisions.push(created);
          return { status: 200, body: { ...created, reviewTaskVersion: 4 } };
        },
        [APPROVE]: () => {
          approvalAttempts += 1;
          return { status: 503, body: { detail: 'Temporary error' } };
        },
      });

      await user.type(await screen.findByLabelText('Script to approve'), '!');
      await user.click(screen.getByRole('button', { name: 'Save & Approve' }));
      await waitFor(() => expect(approvalAttempts).toBe(1));
      const approve = await screen.findByRole('button', { name: 'Approve' });
      await waitFor(() => expect(approve).toHaveAttribute('aria-disabled', 'false'));
      await user.click(approve);
      await waitFor(() => expect(approvalAttempts).toBe(2));

      expect(calls.filter((call) => call.method === 'POST')).toEqual([
        {
          method: 'POST',
          path: REVISIONS,
          body: { content: 'Draft caption!', expectedVersion: 3 },
        },
        ...Array.from({ length: 2 }, () => ({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/approve',
          body: { revisionId: 'rev2', expectedVersion: 4 },
        })),
      ]);
    });

    it('keeps text typed while a manual save is pending', async () => {
      const user = userEvent.setup();
      const revisions = [REVISION];
      let finishSave!: (reply: FakeReply) => void;
      const pending = new Promise<FakeReply>((resolve) => {
        finishSave = resolve;
      });
      const { calls } = renderScript(revisions, { [`POST ${REVISIONS}`]: () => pending });
      const editor = await screen.findByLabelText('Script to approve');
      await user.type(editor, ' first');
      await user.click(screen.getByRole('button', { name: 'Save revision' }));
      await user.type(editor, ' second');

      const created = {
        ...REVISION,
        id: 'rev2',
        revisionNumber: 2,
        content: 'Draft caption first',
      };
      revisions.push(created);
      finishSave({ status: 200, body: { ...created, reviewTaskVersion: 4 } });
      await waitFor(() =>
        expect(screen.getByRole('button', { name: 'Save revision' })).toBeEnabled(),
      );

      expect(editor).toHaveValue('Draft caption first second');
      expect(screen.getByRole('combobox', { name: 'Script revisions' })).toHaveValue('rev2');
      expect(calls).toContainEqual({
        method: 'POST',
        path: REVISIONS,
        body: { content: 'Draft caption first', expectedVersion: 3 },
      });
    });

    it('warns before leaving the page while an edit is unsaved', async () => {
      const user = userEvent.setup();
      renderScript([REVISION]);

      await screen.findByLabelText('Script to approve');
      await user.type(screen.getByLabelText('Script to approve'), '!');

      const leaving = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(leaving);
      expect(leaving.defaultPrevented).toBe(true);
    });

    it('warns while editing when the script is likely longer than the 10-second video', async () => {
      const user = userEvent.setup();
      renderScript([{ ...REVISION, content: Array(30).fill('từ').join(' ') }]);

      await screen.findByLabelText('Script to approve');
      expect(screen.queryByText(/longer than the 10-second video/)).not.toBeInTheDocument();

      await user.type(screen.getByLabelText('Script to approve'), ' thêm');

      const warning = await screen.findByText(/longer than the 10-second video/);
      expect(warning.closest('[aria-live="polite"]')).not.toBeNull();
      expect(screen.getByLabelText('Script to approve')).toHaveAccessibleDescription(
        warning.textContent ?? '',
      );
    });

    it('lets a long saved script be approved while the warning shows', async () => {
      const user = userEvent.setup();
      const { calls } = renderScript([{ ...REVISION, content: Array(31).fill('từ').join(' ') }], {
        [APPROVE]: {
          status: 200,
          body: { ...SCRIPT_TASK, status: 'approved', approvedRevisionId: 'rev1' },
        },
      });

      expect(await screen.findByText(/longer than the 10-second video/)).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      await waitFor(() =>
        expect(calls).toContainEqual({
          method: 'POST',
          path: '/api/v1/review-tasks/t1/approve',
          body: { revisionId: 'rev1', expectedVersion: 3 },
        }),
      );
    });

    it('keeps the reviewer on the page when an internal link would discard unsaved changes', async () => {
      const user = userEvent.setup();
      const confirm = vi.fn(() => false);
      vi.stubGlobal('confirm', confirm);
      renderScript([REVISION]);

      await screen.findByLabelText('Script to approve');
      await user.type(screen.getByLabelText('Script to approve'), '!');
      await user.click(screen.getByRole('link', { name: 'Back to workflow' }));

      expect(confirm).toHaveBeenCalledOnce();
      expect(screen.getByLabelText('Script to approve')).toBeInTheDocument();
    });

    describe('loading a saved revision', () => {
      const SECOND = {
        ...REVISION,
        id: 'rev2',
        revisionNumber: 2,
        content: 'Newer saved line.',
      };

      beforeEach(() => {
        onTestFinished(stubModalDialog());
      });

      function publishFromAnotherTab(queryClient: QueryClient) {
        act(() => {
          queryClient.setQueryData(['review-tasks', 't1', 'revisions'], [REVISION, SECOND]);
          queryClient.setQueryData(
            ['runs', 'r1', 'review-tasks'],
            [{ ...SCRIPT_TASK, currentRevisionId: SECOND.id, version: 4 }],
          );
        });
      }

      it('follows a newer revision from another tab when the editor is clean', async () => {
        const { queryClient } = renderScript([REVISION]);
        const editor = await screen.findByLabelText('Script to approve');
        expect(editor).toHaveValue('Draft caption');

        publishFromAnotherTab(queryClient);

        await waitFor(() => expect(editor).toHaveValue(SECOND.content));
        expect(screen.getByRole('combobox', { name: 'Script revisions' })).toHaveValue('rev2');
        // ScriptEditor reports its blocked state to ApprovalPanel via an effect, so it lands a render later.
        await waitFor(() =>
          expect(screen.getByRole('button', { name: 'Approve' })).toHaveAttribute(
            'aria-disabled',
            'false',
          ),
        );
        expect(screen.queryByRole('button', { name: 'Save & Approve' })).not.toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Load latest revision' })).not.toBeInTheDocument();
      });

      it('retains a local draft and blocks publishing it over a new revision from another tab', async () => {
        const user = userEvent.setup();
        const { calls, queryClient } = renderScript([REVISION]);
        const editor = await screen.findByLabelText('Script to approve');
        await user.type(editor, ' local');

        publishFromAnotherTab(queryClient);

        const restore = await screen.findByRole('button', { name: 'Load latest revision' });
        expect(editor).toHaveValue('Draft caption local');
        expect(screen.getByRole('button', { name: 'Save revision' })).toBeDisabled();
        const approve = screen.getByRole('button', { name: 'Save & Approve' });
        expect(approve).toHaveAttribute('aria-disabled', 'true');
        await user.click(approve);
        expect(calls.some((call) => call.method === 'POST')).toBe(false);

        await user.click(restore);
        const dialog = screen.getByRole('dialog', { name: 'Replace unsaved edits?' });
        await user.click(within(dialog).getByRole('button', { name: 'Replace' }));
        expect(editor).toHaveValue(SECOND.content);
        expect(editor).toHaveFocus();
        expect(restore).not.toBeInTheDocument();
      });

      it('only offers restore while edits differ from the saved revision', async () => {
        const user = userEvent.setup();
        renderScript([REVISION]);
        const editor = await screen.findByLabelText('Script to approve');
        const name = 'Restore saved revision';
        expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();

        await user.type(editor, '!');
        const restore = screen.getByRole('button', { name });
        await user.click(restore);
        const dialog = screen.getByRole('dialog', { name: 'Replace unsaved edits?' });
        await user.click(within(dialog).getByRole('button', { name: 'Keep editing' }));
        expect(restore).toHaveFocus();
        expect(editor).toHaveValue('Draft caption!');

        await user.type(editor, '{End}{Backspace}');
        expect(editor).toHaveValue('Draft caption');
        expect(restore).not.toBeInTheDocument();
      });

      it('keeps the unsaved edit when the reviewer declines to replace it', async () => {
        const user = userEvent.setup();
        renderScript([REVISION, SECOND]);

        const editor = await screen.findByLabelText('Script to approve');
        const revision = screen.getByRole('combobox', { name: 'Script revisions' });
        await user.type(editor, ' extra');
        await user.selectOptions(revision, 'rev1');
        const dialog = screen.getByRole('dialog', { name: 'Replace unsaved edits?' });
        const keepEditing = within(dialog).getByRole('button', { name: 'Keep editing' });
        expect(keepEditing).toHaveFocus();
        await user.click(keepEditing);

        expect(dialog).not.toHaveAttribute('open');
        expect(revision).toHaveFocus();
        expect(revision).toHaveValue('rev2');
        expect(editor).toHaveValue('Newer saved line. extra');
      });

      it.each(
        [[REVISION], [REVISION, SECOND]].map((revisions) => ({
          revisions,
          count: revisions.length,
        })),
      )(
        'restores the first saved revision after confirmation with $count saved revisions',
        async ({ revisions, count }) => {
          const user = userEvent.setup();
          const { calls } = renderScript(revisions);

          const editor = await screen.findByLabelText('Script to approve');
          const revision = screen.getByRole('combobox', { name: 'Script revisions' });
          await user.type(editor, ' extra');
          if (count === 1) {
            await user.click(screen.getByRole('button', { name: 'Restore saved revision' }));
          } else {
            await user.selectOptions(revision, 'rev1');
          }
          const dialog = screen.getByRole('dialog', { name: 'Replace unsaved edits?' });
          await user.click(within(dialog).getByRole('button', { name: 'Replace' }));

          expect(dialog).not.toHaveAttribute('open');
          expect(revision).toHaveValue('rev1');
          expect(editor).toHaveValue('Draft caption');
          if (count === 1) expect(editor).toHaveFocus();
          expect(screen.getByRole('button', { name: 'Save revision' })).toBeDisabled();
          expect(calls.some((call) => call.method === 'POST' && call.path === REVISIONS)).toBe(
            false,
          );
        },
      );

      it('loads a revision without asking when nothing is unsaved', async () => {
        const user = userEvent.setup();
        renderScript([REVISION, SECOND]);

        const editor = await screen.findByLabelText('Script to approve');
        await user.selectOptions(
          screen.getByRole('combobox', { name: 'Script revisions' }),
          'rev1',
        );

        expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
        expect(editor).toHaveValue('Draft caption');
      });
    });
  });

  describe('a running run followed by push', () => {
    function renderFollowed() {
      let current = run([step()]);
      const calls = stubApi({ 'GET /api/v1/runs/r1': () => ({ status: 200, body: current }) });
      const view = renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );
      return {
        calls,
        view,
        finish: (finished: RunResponse) => {
          current = finished;
        },
      };
    }

    it('closes the stream and reads no more once a pushed update shows the run finished', async () => {
      const { calls, finish } = renderFollowed();
      await screen.findByRole('heading', { name: 'Run in progress' });
      expect(openStreams()).toHaveLength(1);

      finish(completedCheck());
      push();

      await screen.findByRole('heading', { name: 'Run completed' });
      expect(openStreams()).toHaveLength(0);
      expect(streams.opened).toHaveLength(1);
      const reads = runReads(calls);
      await new Promise((resolve) => setTimeout(resolve, 50));
      expect(runReads(calls)).toBe(reads);
    });

    it('subscribes to the lowercase topic when the route carries an uppercase run id', async () => {
      stubApi({ 'GET /api/v1/runs/R1': { status: 200, body: run([step()]) } });
      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/R1',
        <RunProgressPage />,
      );
      await screen.findByRole('heading', { name: 'Run in progress' });

      expect(openStreams().map((stream) => stream.options.topics)).toEqual([['run:r1']]);
    });

    it('closes the stream when the page goes away', async () => {
      const { view } = renderFollowed();
      await screen.findByRole('heading', { name: 'Run in progress' });

      view.unmount();

      expect(openStreams()).toHaveLength(0);
    });

    it('reads the run again on every (re)connect and on a resync', async () => {
      const { calls } = renderFollowed();
      await screen.findByRole('heading', { name: 'Run in progress' });
      const stream = openStreams()[0];
      const reads = runReads(calls);

      act(() => stream?.options.onOpen?.());
      await waitFor(() => expect(runReads(calls)).toBe(reads + 1));
      push('resync');
      await waitFor(() => expect(runReads(calls)).toBe(reads + 2));
    });
  });

  describe('a run saved earlier', () => {
    it('keeps the queue_timeout sentence after the cause is gone and opens no stream for a finished run', async () => {
      const { calls, queryClient } = renderRun(
        run(
          [
            step({
              status: 'error',
              errorCode: 'queue_timeout',
              errorMessage: 'Not picked up in time',
            }),
          ],
          {
            status: 'error',
          },
        ),
      );

      expect(
        await screen.findByText(
          'The media engine was too busy to start this in time. Try running again.',
        ),
      ).toBeInTheDocument();
      await settled(queryClient);
      expect(streams.opened).toHaveLength(0);
      expect(runReads(calls)).toBe(1);
    });

    it('still offers the downloads of a finished run and no start or re-upload action', async () => {
      renderRun(completedCheck());

      await screen.findByRole('button', { name: 'Download technical details (JSON file)' });
      const actions = [...screen.getByRole('main').querySelectorAll('button, a')].map(
        (element) => element.textContent ?? '',
      );
      expect(actions.filter((name) => /start|upload/i.test(name))).toEqual([]);
    });

    it('renders a run written before pickup, retries and outputs were recorded', async () => {
      const older = {
        id: 's1',
        stepOrder: 1,
        type: 'probe',
        status: 'completed',
        output: '{"durationMs":1000}',
        attempt: 1,
      } as unknown as RunStepResponse;
      const { queryClient } = renderRun(
        run([older], {
          status: 'completed',
          input: '{"key":"source","bucket":"flowcortex-uploads","objectKey":"owner/upload"}',
        }),
      );

      expect(await screen.findByText('1.0 s')).toBeInTheDocument();
      await settled(queryClient);
      expect(screen.queryByText(/Retried/)).not.toBeInTheDocument();
      expect(screen.queryByText(/^File:/)).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /Download/ })).not.toBeInTheDocument();
    });
  });

  describe('the pipeline and its detail panel', () => {
    const TASKS_PATH = '/api/v1/runs/r1/review-tasks';
    const APPROVED_CONTENT = 'https://www.douyin.com/video/7123456789';
    const node = (name: RegExp) => screen.getByRole('button', { name });

    function checkpointRun(
      checkpoint: Partial<RunStepResponse>,
      overrides: Partial<RunResponse>,
    ): RunResponse {
      return run(
        [
          step({ type: 'echo', mode: 'inline', status: 'completed', output: 'Draft caption' }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'APPROVAL_CHECKPOINT',
            mode: 'inline',
            ...checkpoint,
          }),
        ],
        overrides,
      );
    }

    it('opens a finished run on its last step and shows another step after one activation', async () => {
      const user = userEvent.setup();
      renderRun(completedPipeline());

      await screen.findByRole('region', { name: 'Extract source audio' });
      expect(node(/Extract source audio/)).toHaveAttribute('aria-pressed', 'true');
      expect(
        within(screen.getByRole('region', { name: 'Extract source audio' })).getByText(
          'Sample rate',
        ),
      ).toBeInTheDocument();
      expect(screen.getByText('Select a step to see its result.')).toBeInTheDocument();

      await user.click(node(/Inspect the file/));

      const panel = screen.getByRole('region', { name: 'Inspect the file' });
      expect(node(/Inspect the file/)).toHaveAttribute('aria-pressed', 'true');
      expect(node(/Extract source audio/)).toHaveAttribute('aria-pressed', 'false');
      expect(within(panel).getByText('Duration')).toBeInTheDocument();
      expect(within(panel).getByRole('button', { name: 'Show raw' })).toBeInTheDocument();
      expect(
        within(panel).getByRole('button', { name: 'Download summary (.txt)' }),
      ).toBeInTheDocument();
      expect(
        within(panel).getByRole('button', { name: 'Download technical details (JSON file)' }),
      ).toBeInTheDocument();
    });

    it('reads a rejected run later: the checkpoint in error, the sentence and the code, no form', async () => {
      renderRun(
        checkpointRun(
          { status: 'error', errorCode: 'APPROVAL_REJECTED', errorMessage: 'Approval rejected' },
          { status: 'error' },
        ),
      );

      const panel = await screen.findByRole('region', { name: 'Review' });
      expect(node(/Review/)).toHaveTextContent('Error');
      expect(node(/Review/)).toHaveAttribute('aria-pressed', 'true');
      expect(within(panel).getByRole('alert')).toHaveTextContent(
        'You rejected this content, so the run stopped.',
      );
      expect(panel.querySelector('.run-step-code')).toBeNull();
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
    });

    it('reads an approved run later: the checkpoint completed and its content as text', async () => {
      const user = userEvent.setup();
      renderRun(
        checkpointRun({ status: 'completed', output: APPROVED_CONTENT }, { status: 'completed' }),
      );

      await user.click(await screen.findByRole('button', { name: /Review/ }));

      expect(node(/Review/)).toHaveTextContent('Completed');
      expect(
        within(screen.getByRole('region', { name: 'Review' })).getByText(APPROVED_CONTENT),
      ).toBeInTheDocument();
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
    });

    it('says in the panel when the content to approve cannot be loaded', async () => {
      renderRun(checkpointRun({ status: 'pending' }, { status: 'waiting_approval' }), {
        [`GET ${TASKS_PATH}`]: { status: 500, body: { status: 500 } },
      });

      const panel = await screen.findByRole('region', { name: 'Review' });
      expect(node(/Review/)).toHaveTextContent('Needs you');
      expect(await within(panel).findByRole('alert')).toHaveTextContent(
        'Could not load the step to review.',
      );
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
    });

    it('hides the form while another step is selected and brings it back, unsaved edit included, with the Review node', async () => {
      const user = userEvent.setup();
      renderRun(checkpointRun({ status: 'pending' }, { status: 'waiting_approval' }), {
        [`GET ${TASKS_PATH}`]: {
          status: 200,
          body: [{ id: 't1', runId: 'r1', status: 'pending', originalPayload: 'Draft caption' }],
        },
      });

      const content = await screen.findByLabelText('Content to approve');
      await user.clear(content);
      await user.type(content, 'Edited caption');
      await user.click(node(/Step 1/));
      expect(screen.getByLabelText('Content to approve')).not.toBeVisible();
      expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Reject' })).not.toBeInTheDocument();
      expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
      expect(
        screen.getByRole('heading', { name: 'Waiting for your approval' }),
      ).toBeInTheDocument();

      await user.click(node(/Review/));
      expect(screen.getByLabelText('Content to approve')).toBeVisible();
      expect(screen.getByLabelText('Content to approve')).toHaveValue('Edited caption');
      expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
    });

    it('shows the next review with its own content when the run goes straight from one checkpoint to the next', async () => {
      const user = userEvent.setup();
      const checkpoint = (id: string, stepOrder: number, status: string) =>
        step({ id, stepOrder, type: 'APPROVAL_CHECKPOINT', mode: 'inline', status });
      const atFirst = run([checkpoint('s1', 1, 'pending'), checkpoint('s2', 2, 'pending')], {
        status: 'waiting_approval',
      });
      const atSecond = run([checkpoint('s1', 1, 'completed'), checkpoint('s2', 2, 'pending')], {
        status: 'waiting_approval',
      });
      const first = { id: 't1', runId: 'r1', status: 'pending', originalPayload: 'First draft' };
      const second = { id: 't2', runId: 'r1', status: 'pending', originalPayload: 'Second draft' };
      let approved = false;
      let readsSinceApproval = 0;
      renderRun(atFirst, {
        'GET /api/v1/runs/r1': () => ({ status: 200, body: approved ? atSecond : atFirst }),
        // The second review is created a moment after the first is approved.
        [`GET ${TASKS_PATH}`]: () => {
          if (!approved) return { status: 200, body: [first] };
          readsSinceApproval += 1;
          const decided = { ...first, status: 'approved' };
          return { status: 200, body: readsSinceApproval === 1 ? [decided] : [decided, second] };
        },
        'POST /api/v1/review-tasks/t1/approve': () => {
          approved = true;
          return { status: 200, body: { ...first, status: 'approved' } };
        },
      });

      const content = await screen.findByLabelText('Content to approve');
      await user.clear(content);
      await user.type(content, 'Edited first');
      await user.click(screen.getByRole('button', { name: 'Approve' }));

      expect(await screen.findByDisplayValue('Second draft', {}, { timeout: 4000 })).toBe(
        screen.getByLabelText('Content to approve'),
      );
    });

    it('shows the heading and no pipeline for a run with no steps', async () => {
      renderRun(run([], { status: 'completed' }));

      expect(await screen.findByRole('heading', { name: 'Run completed' })).toBeInTheDocument();
      expect(screen.queryByRole('region', { name: 'Steps' })).not.toBeInTheDocument();
      // The breadcrumb is the page's only list: no step is listed.
      const breadcrumb = screen.getByRole('navigation', { name: 'Breadcrumb' });
      expect(screen.getAllByRole('list')).toEqual([within(breadcrumb).getByRole('list')]);
      expect(document.querySelector('.step-detail')).toBeNull();
    });

    it('offers the way back from the run itself when opened at /runs/<id>', async () => {
      const calls = stubApi({ 'GET /api/v1/runs/r1': { status: 200, body: completedCheck() } });
      const { queryClient } = renderRoute('/runs/:runId', '/runs/r1', <RunProgressPage />);

      expect(await screen.findByRole('link', { name: 'Back to workflow' })).toHaveAttribute(
        'href',
        '/workflows/w1',
      );
      await settled(queryClient);
      expect(calls.map((call) => call.path).sort()).toEqual([
        '/api/v1/capabilities',
        '/api/v1/runs/r1',
        '/api/v1/runs/r1/inputs',
        // Read by the sample control, not by the link.
        '/api/v1/workflows/w1',
      ]);
    });

    it('announces the step the page selects after a pushed update, and nothing on first render', async () => {
      const user = userEvent.setup();
      let current = checkpointRun({ status: 'pending' }, { status: 'running' });
      stubApi({
        'GET /api/v1/runs/r1': () => ({ status: 200, body: current }),
        [`GET ${TASKS_PATH}`]: {
          status: 200,
          body: [{ id: 't1', runId: 'r1', status: 'pending', originalPayload: 'Draft caption' }],
        },
      });
      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );
      const announcement = () => screen.getByRole('main').querySelector('output.visually-hidden');

      await screen.findByRole('region', { name: 'Step 1' });
      expect(announcement()).toBeEmptyDOMElement();
      await user.click(node(/Step 1/));
      expect(announcement()).toBeEmptyDOMElement();

      current = checkpointRun({ status: 'pending' }, { status: 'waiting_approval' });
      push();

      await waitFor(() => expect(node(/Review/)).toHaveAttribute('aria-pressed', 'true'));
      expect(announcement()).toHaveTextContent('Review, Needs you');
    });

    it('scrolls the panel into view when a node is activated and never on first render', async () => {
      const user = userEvent.setup();
      const scrolled: Element[] = [];
      scrollIntoView.mockImplementation(function (this: Element) {
        scrolled.push(this);
      });
      renderRun(completedPipeline());

      await screen.findByRole('region', { name: 'Extract source audio' });
      expect(scrollIntoView).not.toHaveBeenCalled();

      await user.click(node(/Inspect the file/));

      expect(scrollIntoView).toHaveBeenCalledTimes(1);
      expect(scrollIntoView).toHaveBeenCalledWith(expect.objectContaining({ block: 'nearest' }));
      expect(scrolled[0]).toBe(screen.getByRole('region', { name: 'Inspect the file' }));
    });

    it('scrolls without animation when the visitor asks for reduced motion', async () => {
      const user = userEvent.setup();
      vi.stubGlobal('matchMedia', (query: string) => ({
        matches: query === '(prefers-reduced-motion: reduce)',
        media: query,
      }));
      renderRun(completedPipeline());

      await screen.findByRole('region', { name: 'Extract source audio' });
      await user.click(node(/Inspect the file/));

      expect(scrollIntoView).toHaveBeenCalledWith({ block: 'nearest', behavior: 'auto' });
    });

    it('announces the step the member picks', async () => {
      const user = userEvent.setup();
      renderRun(completedPipeline());

      await screen.findByRole('region', { name: 'Extract source audio' });
      await user.click(node(/Inspect the file/));

      expect(screen.getByRole('main').querySelector('output.visually-hidden')).toHaveTextContent(
        'Inspect the file, Completed',
      );
    });

    it('does not bring a pick back after the run waited for approval and then continued', async () => {
      const user = userEvent.setup();
      const echo = (id: string, stepOrder: number, status: string) =>
        step({ id, stepOrder, type: 'echo', mode: 'inline', status, output: `out ${id}` });
      const checkpoint = (status: string) =>
        step({ id: 's3', stepOrder: 3, type: 'APPROVAL_CHECKPOINT', mode: 'inline', status });
      let current = run([
        echo('s1', 1, 'completed'),
        echo('s2', 2, 'running'),
        checkpoint('pending'),
      ]);
      stubApi({
        'GET /api/v1/runs/r1': () => ({ status: 200, body: current }),
        [`GET ${TASKS_PATH}`]: {
          status: 200,
          body: [{ id: 't1', runId: 'r1', status: 'pending', originalPayload: 'Draft caption' }],
        },
      });
      const { queryClient } = renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      await screen.findByRole('region', { name: 'Step 2' });
      await user.click(node(/Step 1/));
      expect(node(/Step 1/)).toHaveAttribute('aria-pressed', 'true');

      current = run(
        [echo('s1', 1, 'completed'), echo('s2', 2, 'completed'), checkpoint('pending')],
        {
          status: 'waiting_approval',
        },
      );
      await queryClient.invalidateQueries();
      await waitFor(() => expect(node(/Review/)).toHaveAttribute('aria-pressed', 'true'));

      current = run([
        echo('s1', 1, 'completed'),
        echo('s2', 2, 'completed'),
        checkpoint('completed'),
        echo('s4', 4, 'running'),
      ]);
      await queryClient.invalidateQueries();

      await waitFor(() => expect(node(/Step 4/)).toHaveAttribute('aria-pressed', 'true'));
      expect(node(/Step 1/)).toHaveAttribute('aria-pressed', 'false');
    });

    describe('opened by starting a run', () => {
      function LocationProbe() {
        const { state, search, hash } = useLocation();
        return <span data-testid="location">{JSON.stringify({ state, search, hash })}</span>;
      }

      const currentLocation = (): unknown =>
        JSON.parse(screen.getByTestId('location').textContent ?? '');

      function renderWithState(state: unknown, search = '', hash = '') {
        stubApi({ 'GET /api/v1/runs/r1': { status: 200, body: completedPipeline() } });
        const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
        render(
          <QueryClientProvider client={queryClient}>
            <MemoryRouter
              initialEntries={[{ pathname: '/workflows/w1/runs/r1', search, hash, state }]}
            >
              <Routes>
                <Route path="/workflows/:workflowId/runs/:runId" element={<RunProgressPage />} />
              </Routes>
              <LocationProbe />
            </MemoryRouter>
          </QueryClientProvider>,
        );
        return queryClient;
      }

      it('clears the focus request once the run has loaded, so a reload does not move focus', async () => {
        renderWithState({ focusHeading: true });

        await screen.findByRole('heading', { name: 'Run completed' });
        await waitFor(() => expect(currentLocation()).toMatchObject({ state: null }));
      });

      it('keeps the query string and the fragment when it clears the focus request', async () => {
        renderWithState({ focusHeading: true }, '?from=home', '#result');

        await screen.findByRole('heading', { name: 'Run completed' });
        await waitFor(() => expect(currentLocation()).toMatchObject({ state: null }));
        expect(currentLocation()).toMatchObject({ search: '?from=home', hash: '#result' });
      });

      it('puts focus on the heading once the run has loaded, and not again after a refetch', async () => {
        const user = userEvent.setup();
        const queryClient = renderWithState({ focusHeading: true });

        const heading = await screen.findByRole('heading', { name: 'Run completed' });
        await waitFor(() => expect(heading).toHaveFocus());

        await user.click(node(/Inspect the file/));
        await queryClient.invalidateQueries();
        await settled(queryClient);
        expect(node(/Inspect the file/)).toHaveFocus();
      });

      it('leaves focus alone on a direct load', async () => {
        renderWithState(null);

        const heading = await screen.findByRole('heading', { name: 'Run completed' });
        expect(heading).not.toHaveFocus();
        expect(heading).toHaveAttribute('tabindex', '-1');
      });
    });
  });

  describe('the files uploaded for the run', () => {
    const farFuture = new Date(Date.now() + 60 * 60 * 1000).toISOString();
    const image = (url: string, expiresAt: string) => ({
      bindingKey: 'image',
      kind: 'image',
      mimeType: 'image/png',
      url,
      expiresAt,
    });

    it('renews an expired link on a load error instead of calling the file gone', async () => {
      let reads = 0;
      const { queryClient } = renderRun(completedCheck(), {
        'GET /api/v1/runs/r1/inputs': () => {
          reads += 1;
          const expired = new Date(Date.now() - 60 * 1000).toISOString();
          return {
            status: 200,
            body: [reads === 1 ? image('/old.png', expired) : image('/new.png', farFuture)],
          };
        },
      });

      const first = await screen.findByAltText('Input image 1');
      expect(first).toHaveAttribute('src', '/old.png');
      fireEvent.error(first);

      await waitFor(() =>
        expect(screen.getByAltText('Input image 1')).toHaveAttribute('src', '/new.png'),
      );
      expect(screen.queryByText('This file is no longer stored')).not.toBeInTheDocument();
      expect(reads).toBe(2);
      await settled(queryClient);
    });

    it('says the file is no longer stored when an unexpired link still fails', async () => {
      let reads = 0;
      const { queryClient } = renderRun(completedCheck(), {
        'GET /api/v1/runs/r1/inputs': () => {
          reads += 1;
          return { status: 200, body: [image('/live.png', farFuture)] };
        },
      });

      fireEvent.error(await screen.findByAltText('Input image 1'));

      expect(await screen.findByText('This file is no longer stored')).toBeInTheDocument();
      await settled(queryClient);
      expect(reads).toBe(1);
    });
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it("shows a known failure in Vietnamese without the English details, and an unknown code's message as stored", async () => {
      const unknownMessage = 'The thumbnail could not be made.';
      const user = userEvent.setup();
      renderRun(
        run(
          [
            step({
              type: 'tts',
              mode: 'inline',
              status: 'error',
              errorCode: 'speech_too_long',
              errorMessage:
                'The approved script reads for 11.2 s, longer than the 10 s video. Start a new run with a shorter script.',
            }),
            step({
              id: 's2',
              stepOrder: 2,
              type: 'thumbnail',
              status: 'error',
              pickedUpAt: '2026-10-01T10:00:01Z',
              errorCode: 'thumbnail_failed',
              errorMessage: unknownMessage,
            }),
          ],
          { status: 'error' },
        ),
      );

      const speechAlert = await screen.findByRole('alert');
      expect(speechAlert.textContent).toBe(viWorkflow.stepError.speech_too_long);
      expect(speechAlert.textContent).not.toContain('11.2');

      await user.click(screen.getByRole('button', { name: /Bước 2/ }));

      expect(screen.getByRole('alert').textContent).toBe(viWorkflow.stepError.noMessage);
      expect(screen.getByRole('alert').textContent).not.toContain(unknownMessage);
    });
  });

  describe('stopping a run', () => {
    const CANCEL = 'POST /api/v1/runs/r1/cancel';
    const FEATURES_ON = {
      emailConfirmation: false,
      phoneVerification: false,
      uploadContentCheck: false,
      runCancellation: true,
      credits: false,
    };
    const stopButton = () => screen.findByRole('button', { name: 'Stop workflow' });
    const cancelCalls = (calls: { method: string; path: string }[]) =>
      calls.filter((call) => call.method === 'POST' && call.path === '/api/v1/runs/r1/cancel');

    function threeSteps(first: Partial<RunStepResponse>, later: string): RunStepResponse[] {
      return [
        step({ type: 'echo', mode: 'inline', ...first }),
        step({ id: 's2', stepOrder: 2, type: 'echo', mode: 'inline', status: later }),
        step({ id: 's3', stepOrder: 3, type: 'echo', mode: 'inline', status: later }),
      ];
    }

    const runningRun = (overrides: Partial<RunResponse> = {}) =>
      run(threeSteps({ status: 'running', pickedUpAt: '2026-10-01T10:00:01Z' }, 'pending'), {
        input: 'hello',
        ...overrides,
      });
    const cancellingRun = () =>
      run(threeSteps({ status: 'running', pickedUpAt: '2026-10-01T10:00:01Z' }, 'skipped'), {
        status: 'cancelling',
        input: 'hello',
      });

    /** Serves `before` until a cancel succeeds, then `after`. */
    function renderStoppable(
      before: RunResponse,
      cancel: Handler,
      after: RunResponse = before,
      features = FEATURES_ON,
    ) {
      let stopped = false;
      const calls = stubApi({
        'GET /api/v1/features': { status: 200, body: features },
        'GET /api/v1/runs/r1': () => ({ status: 200, body: stopped ? after : before }),
        [CANCEL]: async () => {
          const reply = typeof cancel === 'function' ? await cancel() : cancel;
          stopped = reply.status < 400;
          return reply;
        },
      });
      const { queryClient } = renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );
      return { calls, queryClient };
    }

    let restoreDialog: () => void;
    beforeEach(() => {
      restoreDialog = stubModalDialog();
    });
    afterEach(() => {
      restoreDialog();
    });

    it.each(['running', 'waiting_approval'])(
      'offers "Stop workflow" on a %s run',
      async (status) => {
        renderStoppable(runningRun({ status }), { status: 200, body: cancellingRun() });

        expect(await stopButton()).toBeEnabled();
      },
    );

    it.each(['completed', 'error', 'cancelling', 'cancelled'])(
      'offers no "Stop workflow" on a %s run',
      async (status) => {
        const { queryClient } = renderStoppable(runningRun({ status }), { status: 409 });

        await screen.findByRole('heading', { level: 1 });
        await settled(queryClient);
        expect(screen.queryByRole('button', { name: 'Stop workflow' })).not.toBeInTheDocument();
      },
    );

    it('offers no "Stop workflow" while stopping runs is switched off', async () => {
      const { queryClient } = renderStoppable(runningRun(), { status: 503 }, runningRun(), {
        ...FEATURES_ON,
        runCancellation: false,
      });

      await screen.findByRole('heading', { name: 'Run in progress' });
      await settled(queryClient);
      expect(screen.queryByRole('button', { name: 'Stop workflow' })).not.toBeInTheDocument();
    });

    it('asks first, and "Keep running" or Escape closes the question without stopping', async () => {
      const user = userEvent.setup();
      const { calls } = renderStoppable(runningRun(), { status: 200, body: cancellingRun() });

      await user.click(await stopButton());
      expect(await screen.findByRole('dialog', { name: 'Stop this workflow?' })).toHaveTextContent(
        "The running step will be stopped as soon as possible. Remaining steps won't run and won't be charged. Results of finished steps are kept.",
      );
      expect(screen.getByRole('button', { name: 'Keep running' })).toHaveFocus();
      await user.click(screen.getByRole('button', { name: 'Keep running' }));
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Stop workflow' })).toHaveFocus();

      await user.click(screen.getByRole('button', { name: 'Stop workflow' }));
      await screen.findByRole('dialog', { name: 'Stop this workflow?' });
      await user.keyboard('{Escape}');
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Stop workflow' })).toHaveFocus();
      expect(cancelCalls(calls)).toHaveLength(0);
      expect(screen.getByRole('heading', { name: 'Run in progress' })).toBeInTheDocument();
    });

    it('shows what the run has been charged so far when the amount is known', async () => {
      const user = userEvent.setup();
      renderStoppable(runningRun({ chargedCredits: 60 }), { status: 200, body: cancellingRun() });

      await user.click(await stopButton());

      expect(await screen.findByRole('dialog')).toHaveTextContent(
        'Charged for this run so far: 60 credits',
      );
    });

    it('shows no charged line when the amount is unknown', async () => {
      const user = userEvent.setup();
      const unknownCharge = { ...runningRun(), chargedCredits: null } as unknown as RunResponse;
      renderStoppable(unknownCharge, { status: 200, body: cancellingRun() });

      await user.click(await stopButton());

      expect(await screen.findByRole('dialog')).not.toHaveTextContent(/Charged for this run/);
    });

    it('sends one stop for a double press, then reads "Stopping…" with the later steps skipped and follows pushed updates', async () => {
      // No wait between the two presses: they land before the first stop request settles.
      const user = userEvent.setup({ delay: null });
      const { calls } = renderStoppable(
        runningRun(),
        { status: 200, body: cancellingRun() },
        cancellingRun(),
      );

      await user.click(await stopButton());
      await screen.findByRole('dialog', { name: 'Stop this workflow?' });
      await user.dblClick(screen.getByRole('button', { name: 'Stop' }));

      const heading = await screen.findByRole('heading', { name: 'Stopping…' });
      expect(cancelCalls(calls)).toHaveLength(1);
      await waitFor(() => expect(heading).toHaveFocus());
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Stop workflow' })).not.toBeInTheDocument();
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Step 2/ })).toHaveTextContent('Skipped');
      expect(screen.getByRole('button', { name: /Step 3/ })).toHaveTextContent('Skipped');

      const reads = runReads(calls);
      push();
      await waitFor(() => expect(runReads(calls)).toBeGreaterThan(reads));
      expect(cancelCalls(calls)).toHaveLength(1);
    });

    it('says the stop failed when the server cannot take it, and lets the member try again', async () => {
      const user = userEvent.setup();
      const { calls } = renderStoppable(runningRun(), {
        status: 503,
        body: { status: 503, detail: 'This feature is turned off' },
      });

      await user.click(await stopButton());
      await user.click(await screen.findByRole('button', { name: 'Stop' }));

      expect(await screen.findByRole('alert')).toHaveTextContent(
        "Couldn't stop the run. Try again.",
      );
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(screen.getByRole('heading', { name: 'Run in progress' })).toBeInTheDocument();
      const again = screen.getByRole('button', { name: 'Stop workflow' });
      expect(again).toHaveFocus();
      await user.click(again);
      expect(
        await screen.findByRole('dialog', { name: 'Stop this workflow?' }),
      ).toBeInTheDocument();
      expect(cancelCalls(calls)).toHaveLength(1);
    });

    it('says the stop failed when the request never reaches the server', async () => {
      const user = userEvent.setup();
      renderStoppable(runningRun(), () => Promise.reject(new TypeError('Failed to fetch')));

      await user.click(await stopButton());
      await user.click(await screen.findByRole('button', { name: 'Stop' }));

      expect(await screen.findByRole('alert')).toHaveTextContent(
        "Couldn't stop the run. Try again.",
      );
      expect(screen.getByRole('button', { name: 'Stop workflow' })).toBeInTheDocument();
    });

    it('stops a run waiting for approval at once and removes the review', async () => {
      const user = userEvent.setup();
      const waiting = run(
        [
          step({ type: 'echo', mode: 'inline', status: 'completed', output: 'Draft caption' }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'APPROVAL_CHECKPOINT',
            mode: 'inline',
            status: 'pending',
          }),
          step({ id: 's3', stepOrder: 3, type: 'echo', mode: 'inline', status: 'pending' }),
        ],
        { status: 'waiting_approval', input: 'Draft caption' },
      );
      const cancelled: RunResponse = {
        ...waiting,
        status: 'cancelled',
        steps: (waiting.steps ?? []).map((each) =>
          each.status === 'pending' ? { ...each, status: 'skipped' } : each,
        ),
      };
      renderStoppable(waiting, { status: 200, body: cancelled }, cancelled);

      await user.click(await stopButton());
      await user.click(await screen.findByRole('button', { name: 'Stop' }));

      expect(await screen.findByRole('heading', { name: 'Run cancelled' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Review/ })).toHaveTextContent('Skipped');
      expect(screen.getByRole('button', { name: /Step 3/ })).toHaveTextContent('Skipped');
      expect(screen.queryByLabelText('Content to approve')).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
    });

    it('keeps the download of a step that finished before the run was cancelled', async () => {
      const finished = completedPipeline();
      const [first, second] = finished.steps ?? [];
      const skipped = step({
        id: 's3',
        stepOrder: 3,
        type: 'echo',
        mode: 'inline',
        status: 'skipped',
      });
      const cancelled = run([first!, second!, skipped], { status: 'cancelled' });
      renderStoppable(cancelled, { status: 200, body: cancelled });

      expect(await screen.findByRole('heading', { name: 'Run cancelled' })).toBeInTheDocument();
      expect(
        await screen.findByRole('button', { name: 'Download extracted audio (WAV)' }),
      ).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Step 3/ })).toHaveTextContent('Skipped');
    });
  });

  describe('Ad Video studio run progress & showcase', () => {
    beforeEach(() => {
      adVideoWorkflowId = 'w1';
    });

    function adVideoSteps(completedAll = true): RunStepResponse[] {
      return [
        step({
          id: 's1',
          stepOrder: 1,
          type: 'generate_script',
          mode: 'remote',
          status: 'completed',
          output: 'Short catchy opening for the bottle.',
        }),
        step({
          id: 's2',
          stepOrder: 2,
          type: 'APPROVAL_CHECKPOINT',
          mode: 'inline',
          status: 'completed',
        }),
        step({
          id: 's3',
          stepOrder: 3,
          type: 'generate_storyboard',
          mode: 'remote',
          status: 'completed',
          output: JSON.stringify({
            profile: 'product_ad_storyboard_v1',
            scene1Prompt: 'Wide tabletop shot with warm morning light.',
            scene2Prompt: 'Macro pour shot with crisp overlay badge.',
          }),
        }),
        step({
          id: 's4',
          stepOrder: 4,
          type: 'generate_speech',
          mode: 'remote',
          status: 'completed',
          output: JSON.stringify({
            profile: 'vi_voice_v1',
            durationMs: 9200,
            voice: 'vi-VN-HoaiMyNeural',
            speed: '+0%',
            format: 'wav',
          }),
          outputs: [
            { name: 'speech.wav', mime: 'audio/wav', bytes: 80_000 },
            { name: 'manifest.json', mime: 'application/json', bytes: 400 },
          ],
        }),
        step({
          id: 's5',
          stepOrder: 5,
          type: 'generate_video',
          mode: 'remote',
          status: 'completed',
          output: JSON.stringify({
            aspectRatio: '9:16',
            durationSeconds: 5,
            resolution: '480p',
            model: 'internal-model',
            idempotencyKey: 'internal-idempotency',
            providerTaskId: 'internal-task',
            fingerprint: 'internal-fingerprint',
            requestKey: 'internal-request',
            anotherKey: 'internal-unknown',
          }),
          outputs: [{ name: 'clip.mp4', mime: 'video/mp4', bytes: 300_000 }],
        }),
        step({
          id: 's6',
          stepOrder: 6,
          type: 'generate_video',
          mode: 'remote',
          status: 'completed',
          output: JSON.stringify({ aspectRatio: '9:16', durationSeconds: 5, resolution: '480p' }),
          outputs: [{ name: 'clip.mp4', mime: 'video/mp4', bytes: 310_000 }],
        }),
        step({
          id: 's7',
          stepOrder: 7,
          type: 'render_video',
          mode: 'remote',
          status: completedAll ? 'completed' : 'error',
          ...(completedAll
            ? {
                output: JSON.stringify({
                  profile: 'vertical_ad_v1',
                  aspectRatio: '9:16',
                  durationSeconds: 10,
                  width: 480,
                  height: 854,
                }),
                outputs: [
                  { name: 'video.mp4', mime: 'video/mp4', bytes: 950_000 },
                  { name: 'manifest.json', mime: 'application/json', bytes: 500 },
                ],
              }
            : {
                errorCode: 'provider_timeout',
                outputs: [],
              }),
        }),
      ];
    }

    const filmClip = (order: number, overrides: Partial<RunStepResponse> = {}) =>
      step({
        id: `clip-${order}`,
        stepOrder: order,
        type: 'generate_video',
        status: 'completed',
        output: JSON.stringify({ aspectRatio: '16:9', durationSeconds: 10 }),
        outputs: [{ name: 'clip.mp4', mime: 'video/mp4', bytes: 300_000 }],
        ...overrides,
      });
    const filmRun = (steps: RunStepResponse[], status: 'completed' | 'error') =>
      run(steps, {
        status,
        workflowId: AD_VIDEO_FILM_WORKFLOW_ID,
        input: JSON.stringify({
          productName: 'Perfume',
          description: 'A gift for her.',
          sceneTexts: ['The bottle on a table.', 'Morning light on it.', 'A hand lifts it.'],
        }),
      });

    it('keeps the finished clip of a failed film viewable and names its steps by scene', async () => {
      const user = userEvent.setup();
      renderRun(
        filmRun(
          [
            filmClip(1),
            filmClip(2, { status: 'error', errorCode: 'provider_timeout', outputs: [] }),
            filmClip(3, { status: 'pending', outputs: [] }),
            step({ id: 'join', stepOrder: 4, type: 'concat_video', status: 'pending' }),
          ],
          'error',
        ),
      );

      const banner = await screen.findByRole('region', { name: 'Product brief' });
      expect(within(banner).getByText('Product film')).toBeInTheDocument();
      expect(within(banner).getByText('16:9')).toBeInTheDocument();
      expect(within(banner).queryByText('9:16')).not.toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Video clip 2/ })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Video clip 3/ })).toBeInTheDocument();

      await user.click(screen.getByRole('button', { name: /Video clip 1/ }));
      expect(await screen.findByRole('button', { name: 'Preview clip' })).toBeInTheDocument();
    });

    it('shows the joined film in a wide player with its download', async () => {
      renderRun(
        filmRun(
          [
            filmClip(1),
            filmClip(2),
            filmClip(3),
            step({
              id: 'join',
              stepOrder: 4,
              type: 'concat_video',
              status: 'completed',
              outputs: [{ name: 'video.mp4', mime: 'video/mp4', bytes: 900_000 }],
            }),
          ],
          'completed',
        ),
        {
          'GET /api/v1/runs/r1/steps/4/outputs/video.mp4/url': {
            status: 200,
            body: { url: 'http://localhost:9000/out/film.mp4', expiresAt: '2099-01-01T00:00:00Z' },
          },
        },
      );

      const showcase = await screen.findByRole('region', { name: 'Video is ready' });
      expect(showcase).toHaveClass('pv-showcase--wide');
      expect(
        within(showcase).getByRole('button', { name: 'Download video (.mp4)' }),
      ).toBeInTheDocument();
      await waitFor(() =>
        expect(showcase.querySelector('video')).toHaveAttribute(
          'src',
          'http://localhost:9000/out/film.mp4',
        ),
      );
    });

    it('shows one final video download and keeps step results in collapsed run details', async () => {
      const user = userEvent.setup();
      vi.mocked(openInCurrentTab).mockReset();

      const pvRun = run(adVideoSteps(true), {
        status: 'completed',
        startedAt: '2026-10-01T10:00:00Z',
        finishedAt: '2026-10-01T10:00:07Z',
        input: JSON.stringify({
          productName: 'Smart Bottle',
          description: 'Double-wall stainless steel vacuum flask.',
        }),
      });

      stubApi({
        'GET /api/v1/runs/r1': { status: 200, body: pvRun },
        'GET /api/v1/runs/r1/inputs': {
          status: 200,
          body: [
            {
              bindingKey: 'image_1',
              kind: 'image',
              mimeType: 'image/png',
              url: 'http://localhost:9000/in/bottle.png',
              expiresAt: '2099-01-01T00:00:00Z',
            },
          ],
        },
        'GET /api/v1/runs/r1/steps/7/outputs/video.mp4/url': {
          status: 200,
          body: {
            url: 'http://localhost:9000/out/video.mp4?sig=1',
            expiresAt: '2099-01-01T00:00:00Z',
          },
        },
        'GET /api/v1/runs/r1/steps/4/outputs/speech.wav/url': {
          status: 200,
          body: { url: 'http://localhost:9000/out/speech.wav', expiresAt: '2099-01-01T00:00:00Z' },
        },
        'GET /api/v1/runs/r1/steps/5/outputs/clip.mp4/url': {
          status: 200,
          body: { url: 'http://localhost:9000/out/clip.mp4', expiresAt: '2099-01-01T00:00:00Z' },
        },
        'GET /api/v1/runs/r1/steps/6/outputs/clip.mp4/url': {
          status: 200,
          body: { url: 'http://localhost:9000/out/scene-2.mp4', expiresAt: '2099-01-01T00:00:00Z' },
        },
      });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      const showcase = await screen.findByRole('region', { name: 'Video is ready' });
      const heading = screen.getByRole('heading', { level: 1, name: 'Run completed' });
      const header = within(heading.closest('header')!);
      expect(header.getByText('Completed')).toBeInTheDocument();
      expect(header.getByText('00:07')).toBeInTheDocument();
      expect(header.queryByText('Step 7 / 7')).not.toBeInTheDocument();
      expect(screen.queryByRole('navigation', { name: 'Result navigation' })).not.toBeInTheDocument();
      const details = screen.getByRole('button', { name: 'Run details' });
      expect(details).toHaveAttribute('aria-expanded', 'false');
      expect(screen.queryByRole('region', { name: 'Final render' })).not.toBeInTheDocument();
      expect(within(showcase).getByRole('heading', { name: 'Smart Bottle' })).toBeInTheDocument();
      expect(within(showcase).getByText('9:16')).toBeInTheDocument();
      expect(within(showcase).getByText('480 × 854 px')).toBeInTheDocument();
      expect(within(showcase).getByRole('link', { name: 'Create another video' })).toHaveAttribute(
        'href', '/workflows/w1',
      );
      const feedback = within(showcase).getByRole('group', { name: 'Rate' });
      expect(within(feedback).getByRole('button', { name: 'Good' })).toBeInTheDocument();
      expect(within(feedback).queryByText('Good')).not.toBeInTheDocument();
      await waitFor(() =>
        expect(showcase.querySelector('video')).toHaveAttribute(
          'src',
          'http://localhost:9000/out/video.mp4?sig=1',
        ),
      );

      await user.click(within(showcase).getByRole('button', { name: 'Download video (.mp4)' }));
      await waitFor(() =>
        expect(openInCurrentTab).toHaveBeenCalledWith('http://localhost:9000/out/video.mp4?sig=1'),
      );

      await user.click(details);
      expect(details).toHaveAttribute('aria-expanded', 'true');
      const inputs = screen.getByRole('button', { name: 'Input' });
      expect(inputs).toHaveAttribute('aria-expanded', 'false');
      await user.click(inputs);
      expect(inputs).toHaveAttribute('aria-expanded', 'true');
      const briefBanner = screen.getByRole('region', { name: 'Product brief' });
      expect(await within(briefBanner).findByAltText('Input image 1')).toHaveAttribute(
        'src',
        'http://localhost:9000/in/bottle.png',
      );

      expect(screen.getByText('Select a step to see its result.')).toBeInTheDocument();
      expect(screen.queryByRole('region', { name: 'Final render' })).not.toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: /Final render/ }));
      const step7Panel = screen.getByRole('region', { name: 'Final render' });
      expect(within(step7Panel).getByRole('link', { name: 'View final video' })).toHaveAttribute(
        'href', `#${showcase.id}`,
      );
      expect(screen.queryByText('Select a step to see its result.')).not.toBeInTheDocument();
      expect(
        within(step7Panel).queryByRole('button', { name: 'Show raw' }),
      ).not.toBeInTheDocument();
      expect(
        within(step7Panel).queryByRole('button', { name: 'Download summary (.txt)' }),
      ).not.toBeInTheDocument();
      expect(
        within(step7Panel).queryByRole('button', {
          name: 'Download technical details (JSON file)',
        }),
      ).not.toBeInTheDocument();
      expect(
        within(step7Panel).queryByRole('button', { name: /Download video|Watch video/i }),
      ).not.toBeInTheDocument();

      await user.click(screen.getByRole('button', { name: /Write script/ }));
      const scriptRegion = screen.getByRole('region', { name: 'Write script' });
      expect(within(scriptRegion).getByText('Short catchy opening for the bottle.')).toBeInTheDocument();
      expect(
        within(scriptRegion).queryByRole('button', { name: /Edit result/i }),
      ).not.toBeInTheDocument();

      // Step 3 displays 2-scene storyboard prompts cleanly.
      await user.click(screen.getByRole('button', { name: /Storyboard/ }));
      const storyboardPanel = screen.getByRole('region', { name: '2-scene storyboard' });
      expect(
        within(storyboardPanel).getByText('Wide tabletop shot with warm morning light.'),
      ).toBeInTheDocument();
      expect(
        within(storyboardPanel).getByText('Macro pour shot with crisp overlay badge.'),
      ).toBeInTheDocument();

      // Step 4 & Step 5-6 allow preview only, with zero download buttons anywhere in step detail.
      await user.click(screen.getByRole('button', { name: /Voice-over/ }));
      const speechPanel = screen.getByRole('region', { name: 'Voice-over' });
      expect(within(speechPanel).getByText(/Voice-over duration 9\.2/)).toBeInTheDocument();
      expect(within(speechPanel).queryByText('vi-VN-HoaiMyNeural')).not.toBeInTheDocument();
      expect(
        within(speechPanel).getByRole('button', { name: 'Listen to voice-over' }),
      ).toBeInTheDocument();
      expect(
        within(speechPanel).queryByRole('button', { name: /Download/i }),
      ).not.toBeInTheDocument();
      await user.click(within(speechPanel).getByRole('button', { name: 'Listen to voice-over' }));
      await waitFor(() => expect(speechPanel.querySelector('audio')).toHaveAttribute('src', 'http://localhost:9000/out/speech.wav'));

      await user.click(screen.getByRole('button', { name: /Video clip 1/ }));
      const clip1Panel = screen.getByRole('region', { name: 'Video clip 1' });
      expect(screen.queryByRole('region', { name: 'Voice-over' })).not.toBeInTheDocument();
      expect(within(clip1Panel).getByRole('button', { name: 'Preview clip' })).toBeInTheDocument();
      expect(clip1Panel).not.toHaveTextContent(/idempotency|fingerprint|provider task|request key|internal-|480p/i);
      expect(
        within(clip1Panel).queryByRole('button', { name: /Download/i }),
      ).not.toBeInTheDocument();
      await user.click(within(clip1Panel).getByRole('button', { name: 'Preview clip' }));
      await waitFor(() => expect(clip1Panel.querySelector('video')).toHaveAttribute('src', 'http://localhost:9000/out/clip.mp4'));

      const clipNode = screen.getByRole('button', { name: /Video clip 2/ });
      await user.click(clipNode);
      const clip2Panel = screen.getByRole('region', { name: 'Video clip 2' });
      expect(screen.queryByRole('region', { name: 'Video clip 1' })).not.toBeInTheDocument();
      expect(clip2Panel.querySelector('video')).not.toBeInTheDocument();
      await user.click(within(clip2Panel).getByRole('button', { name: 'Preview clip' }));
      await waitFor(() =>
        expect(clip2Panel.querySelector('video')).toHaveAttribute(
          'src',
          'http://localhost:9000/out/scene-2.mp4',
        ),
      );

      clipNode.focus();
      await user.keyboard('{Enter}');
      expect(clipNode).toHaveFocus();
      expect(clipNode).toHaveAttribute('aria-pressed', 'false');
      expect(clip2Panel).not.toBeInTheDocument();
      expect(screen.getByText('Select a step to see its result.')).toBeInTheDocument();
    }, 15_000);

    it('curates script output and toggles a step using the desktop canvas', async () => {
      const user = userEvent.setup();
      stubMatchMedia(true);
      stubFlowEnvironment();
      const steps = adVideoSteps().map((item) => {
        if (item.type === 'generate_script') {
          return { ...item, output: JSON.stringify({ script: 'Only this caption.', language: 'vi', requestKey: 'hidden' }) };
        }
        if (item.type === 'generate_storyboard') {
          return { ...item, output: '{ invalid JSON with internal metadata' };
        }
        return item;
      });
      // On the canvas each completed video step asks for the link of its own preview.
      const preview = {
        status: 200,
        body: { url: 'http://localhost:9000/out/clip.mp4', expiresAt: '2099-01-01T00:00:00Z' },
      };
      stubApi({
        'GET /api/v1/runs/r1': { status: 200, body: run(steps, { status: 'completed' }) },
        'GET /api/v1/runs/r1/steps/5/outputs/clip.mp4/url': preview,
        'GET /api/v1/runs/r1/steps/6/outputs/clip.mp4/url': preview,
        'GET /api/v1/runs/r1/steps/7/outputs/video.mp4/url': preview,
      });
      renderRoute('/runs/:runId', '/runs/r1', <RunProgressPage />);

      const details = await screen.findByRole('button', { name: 'Run details' }, { timeout: 4000 });
      await user.click(details);
      const script =await screen.findByRole('button', { name: /Draft script|Write script|Generate script/i });
      expect(script).toHaveAttribute('aria-pressed', 'false');
      script.focus();
      await user.keyboard('{Enter}');
      expect(await screen.findByText('Only this caption.')).toBeInTheDocument();
      expect(screen.queryByText('Request key')).not.toBeInTheDocument();
      expect(screen.queryByText('Language')).not.toBeInTheDocument();
      expect(script).toHaveAttribute('aria-pressed', 'true');
      fireEvent.click(screen.getByRole('button', { name: /Storyboard/ }));
      expect(screen.getByText('No preview is available for this step.')).toBeInTheDocument();
      expect(screen.queryByText(/invalid JSON with internal metadata/)).not.toBeInTheDocument();
      await user.click(details);
      await user.click(details);
      expect(screen.getByText('Select a step to see its result.')).toBeInTheDocument();
      expect(screen.queryByText('Only this caption.')).not.toBeInTheDocument();
    }, 15_000);

    it('keeps the step view for a completed ad video without a final artifact', async () => {
      const steps = adVideoSteps(true).map((item) => (
        item.type === 'render_video' ? { ...item, outputs: [] } : item
      ));
      stubApi({ 'GET /api/v1/runs/r1': { status: 200, body: run(steps, { status: 'completed' }) } });

      renderRoute('/runs/:runId', '/runs/r1', <RunProgressPage />);

      expect(await screen.findByRole('heading', { name: 'Run completed' })).toBeInTheDocument();
      expect(await screen.findByText('Step 7 / 7')).toBeInTheDocument();
      expect(screen.getByRole('region', { name: 'Final render' })).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Run details' })).not.toBeInTheDocument();
    });

    it('keeps the standard result for another workflow with a video render step', async () => {
      const standardRun = run(adVideoSteps(true), { workflowId: 'w2', status: 'completed' });
      stubApi({ 'GET /api/v1/runs/r1': { status: 200, body: standardRun } });

      renderRoute('/runs/:runId', '/runs/r1', <RunProgressPage />);

      expect(await screen.findByRole('heading', { level: 1, name: 'Run completed' })).toBeInTheDocument();
      expect(screen.getByRole('group', { name: 'How is this result?' })).toBeInTheDocument();
      expect(screen.queryByRole('region', { name: 'Video is ready' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Run details' })).not.toBeInTheDocument();
    });

    it('renders live activity card with header overview and pending step preview when progressPercent is absent', async () => {
      const user = userEvent.setup();
      const runningPv = run(
        [
          step({
            id: 's1',
            stepOrder: 1,
            type: 'generate_script',
            mode: 'remote',
            status: 'running',
            pickedUpAt: '2026-11-18T10:00:02.000Z',
            startedAt: '2026-11-18T10:00:00.000Z',
          }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'APPROVAL_CHECKPOINT',
            mode: 'inline',
            status: 'pending',
          }),
          step({
            id: 's3',
            stepOrder: 3,
            type: 'generate_storyboard',
            mode: 'remote',
            status: 'pending',
          }),
        ],
        {
          status: 'running',
          startedAt: '2026-11-18T10:00:00.000Z',
          input: JSON.stringify({
            productName: 'Windbreaker Jacket',
            description: 'Lightweight water-resistant street jacket.',
          }),
        },
      );
      stubApi({
        'GET /api/v1/features': { status: 200, body: { runCancellation: true } },
        'GET /api/v1/runs/r1': { status: 200, body: runningPv },
      });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      expect(await screen.findByText('Step 1 / 3')).toBeInTheDocument();
      expect(await screen.findByRole('button', { name: 'Stop workflow' })).toBeInTheDocument();

      const step1Panel = screen.getByRole('region', { name: 'Write script' });
      expect(
        within(step1Panel).getByRole('heading', { name: '1. Write script' }),
      ).toBeInTheDocument();
      expect(
        within(step1Panel).getByRole('progressbar', { name: 'Step 1 progress' }),
      ).toBeInTheDocument();
      expect(
        within(step1Panel).getByText('Writing script for "Windbreaker Jacket"…'),
      ).toBeInTheDocument();

      await user.click(screen.getByRole('button', { name: /Review script/ }));
      const reviewPanel = screen.getByRole('region', { name: 'Review script' });
      expect(within(reviewPanel).getByText('Pauses here for script review.')).toBeInTheDocument();

      await user.click(screen.getByRole('button', { name: /Storyboard/ }));
      const boardPanel = screen.getByRole('region', { name: 'Storyboard' });
      expect(within(boardPanel).getByText('Waiting for previous step.')).toBeInTheDocument();
    });

    it('offers edit-and-retry navigation with prefilled productDraft state on a failed run', async () => {
      const user = userEvent.setup();
      function WorkflowDraftProbe() {
        const { state } = useLocation();
        return <pre data-testid="draft-state">{JSON.stringify(state)}</pre>;
      }

      const failedRun = run(adVideoSteps(false), {
        status: 'error',
        input: JSON.stringify({
          productName: 'Smart Bottle',
          description: 'Double-wall stainless steel vacuum flask.',
        }),
      });
      stubApi({ 'GET /api/v1/runs/r1': { status: 200, body: failedRun } });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
        <Route path="/workflows/:workflowId" element={<WorkflowDraftProbe />} />,
      );

      const retryLink = await screen.findByRole('link', { name: 'Edit details & start new run' });
      await user.click(retryLink);

      const probe = await screen.findByTestId('draft-state');
      expect(JSON.parse(probe.textContent ?? '{}')).toEqual({
        productDraft: {
          productName: 'Smart Bottle',
          description: 'Double-wall stainless steel vacuum flask.',
        },
      });
    });

    it('supports loading an earlier revision into the ScriptEditor', async () => {
      const user = userEvent.setup();
      const revisions: ScriptRevisionResponse[] = [
        {
          id: 'rev-1',
          revisionNumber: 1,
          content: 'First crisp ad line.',
          createdAt: '2026-10-01T10:00:00Z',
        },
        {
          id: 'rev-2',
          revisionNumber: 2,
          content: 'Second longer draft line for testing restoration.',
          createdAt: '2026-10-01T10:01:00Z',
        },
      ];
      stubApi({
        'GET /api/v1/runs/r1': {
          status: 200,
          body: run(
            [
              step({
                type: 'generate_script',
                mode: 'remote',
                status: 'completed',
                output: 'First crisp ad line.',
              }),
              step({
                id: 's2',
                stepOrder: 2,
                type: 'APPROVAL_CHECKPOINT',
                mode: 'inline',
                status: 'pending',
              }),
            ],
            {
              status: 'waiting_approval',
              input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
            },
          ),
        },
        'GET /api/v1/runs/r1/review-tasks': {
          status: 200,
          body: [
            {
              id: 't1',
              runId: 'r1',
              runStepId: 's2',
              reviewType: 'APPROVAL_CHECKPOINT',
              status: 'pending',
              originalPayload: 'First crisp ad line.',
              version: 1,
              currentRevisionId: 'rev-2',
            },
          ],
        },
        'GET /api/v1/review-tasks/t1/revisions': { status: 200, body: revisions },
      });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      const editor = await screen.findByLabelText('Script to approve');
      expect(editor).toHaveValue('Second longer draft line for testing restoration.');

      await user.selectOptions(screen.getByRole('combobox', { name: 'Script revisions' }), 'rev-1');
      expect(editor).toHaveValue('First crisp ad line.');
    });

    it.each([
      ['cancelled', 'Run cancelled', 'Stopped', 'stopped'],
      ['cancelling', 'Stopping…', 'Stopping…', 'stopped'],
    ])(
      'labels a %s ad video run as "%s" instead of Error',
      async (status, heading, badgeLabel, badgeState) => {
        stubApi({
          'GET /api/v1/features': { status: 200, body: { runCancellation: true } },
          'GET /api/v1/runs/r1': {
            status: 200,
            body: run(
              [
                step({
                  id: 's1',
                  stepOrder: 1,
                  type: 'generate_script',
                  mode: 'remote',
                  status: 'completed',
                  output: 'First crisp ad line.',
                }),
              ],
              {
                status,
                input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
              },
            ),
          },
        });

        renderRoute(
          '/workflows/:workflowId/runs/:runId',
          '/workflows/w1/runs/r1',
          <RunProgressPage />,
        );

        expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
        // The Ad Video view needs the capabilities, which arrive after the run.
        const badge = await waitFor(() => {
          const found = document.querySelector('.pv-run-badge');
          expect(found).not.toBeNull();
          return found;
        });
        expect(badge).toHaveTextContent(badgeLabel);
        expect(badge).not.toHaveTextContent('Error');
        expect(badge).toHaveAttribute('data-state', badgeState);
      },
    );

    it('announces the numbered clip the reviewer picked in a ad video run', async () => {
      const user = userEvent.setup();
      const clip = (order: 5 | 6) =>
        step({
          id: `s${order}`,
          stepOrder: order,
          type: 'generate_video',
          mode: 'remote',
          status: 'running',
          pickedUpAt: '2026-11-18T10:00:01Z',
          outputs: [],
        });
      stubApi({
        'GET /api/v1/runs/r1': {
          status: 200,
          body: run([clip(5), clip(6)], {
            status: 'running',
            input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
          }),
        },
      });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      await user.click(await screen.findByRole('button', { name: /Video clip 2/ }));

      expect(screen.getByRole('status')).toHaveTextContent('Video clip 2, Running');
    });

    it('renders two running video clips together and keeps polling after error until sibling settles as Stopped', async () => {
      const runningClip = (order: 5 | 6) =>
        step({
          id: `s${order}`,
          stepOrder: order,
          type: 'generate_video',
          mode: 'remote',
          status: 'running',
          pickedUpAt: '2026-11-18T10:00:01Z',
          outputs: [],
        });
      let currentRun = run([runningClip(5), runningClip(6)], { status: 'running' });

      stubApi({
        'GET /api/v1/runs/r1': () => ({ status: 200, body: currentRun }),
      });

      renderRoute(
        '/workflows/:workflowId/runs/:runId',
        '/workflows/w1/runs/r1',
        <RunProgressPage />,
      );

      const pipeline = await screen.findByRole('region', { name: 'Steps' });
      const activeNodes = [...pipeline.querySelectorAll('.pipeline-node[data-state="running"]')];
      expect(activeNodes).toHaveLength(2);
      expect(within(pipeline).getByText('Video clip 1')).toBeInTheDocument();
      expect(within(pipeline).getByText('Video clip 2')).toBeInTheDocument();
      expect(openStreams()).toHaveLength(1);

      // Clip 2 fails while Clip 1 is still running: run enters error, stream must stay open.
      currentRun = run(
        [
          runningClip(5),
          step({
            id: 's6',
            stepOrder: 6,
            type: 'generate_video',
            mode: 'remote',
            status: 'error',
            errorCode: 'provider_request_failed',
            errorMessage: 'Provider error on clip 2',
            outputs: [],
          }),
        ],
        { status: 'error', errorMessage: 'Provider error on clip 2' },
      );
      push();

      await waitFor(() =>
        expect(pipeline.querySelector('.pipeline-node[data-state="error"]')).not.toBeNull(),
      );
      expect(pipeline.querySelector('.pipeline-node[data-state="running"]')).not.toBeNull();
      expect(openStreams()).toHaveLength(1);

      // Clip 1 settles with sibling_failed: shows Stopped badge, explains why, and closes the stream.
      currentRun = run(
        [
          step({
            id: 's5',
            stepOrder: 5,
            type: 'generate_video',
            mode: 'remote',
            status: 'error',
            errorCode: 'sibling_failed',
            errorMessage: 'sibling failed',
            outputs: [],
          }),
          currentRun.steps![1]!,
        ],
        { status: 'error', errorMessage: 'Provider error on clip 2' },
      );
      push();

      const stoppedNode = await waitFor(() => {
        const el = pipeline.querySelector('.pipeline-node[data-state="stopped"]');
        expect(el).not.toBeNull();
        return el as HTMLElement;
      });
      expect(within(stoppedNode).getByText('Stopped')).toBeInTheDocument();
      await waitFor(() => expect(openStreams()).toHaveLength(0));
    });
  });

  describe('a custom workflow that uses Ad Video step types', () => {
    const customRun = run(
      [
        step({
          id: 's1',
          stepOrder: 1,
          type: 'generate_speech',
          mode: 'remote',
          status: 'completed',
          output: JSON.stringify({ durationMs: 9200, voice: 'vi-VN-HoaiMyNeural', format: 'wav' }),
          outputs: [
            { name: 'speech.wav', mime: 'audio/wav', bytes: 80_000 },
            { name: 'manifest.json', mime: 'application/json', bytes: 400 },
          ],
        }),
      ],
      {
        status: 'completed',
        input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
      },
    );

    async function expectGenericView() {
      expect(await screen.findByRole('button', { name: 'Show raw' })).toBeInTheDocument();
      expect(screen.getAllByRole('button', { name: /Download/ }).length).toBeGreaterThan(0);
      expect(document.querySelector('.pv-run-shell')).toBeNull();
    }

    it('keeps downloads and the raw output when the capabilities name another workflow', async () => {
      adVideoWorkflowId = 'the-ad-video-workflow';
      renderRun(customRun);

      await expectGenericView();
    });

    it('shows the generic view while the Ad Video workflow id is unknown', async () => {
      renderRun(customRun);

      await expectGenericView();
    });
  });

  describe('the result panel and the run meta row', () => {
    const SAVED = 'The result is saved when the step finishes — you can leave this page.';
    const LONG = 'This run keeps going on the server even if you close this tab.';
    const VERY_LONG = 'Taking longer than usual — still running. You can close this tab.';
    const ago = (ms: number) => new Date(Date.now() - ms).toISOString();

    it('opens the details with the label, the step glyph, "N. name" and the status word, named by the node', async () => {
      renderRun(completedPipeline());

      const panel = await screen.findByRole('region', { name: 'Extract source audio' });
      expect(within(panel).getByText('Result')).toBeInTheDocument();
      expect(within(panel).getByText('2. Extract source audio')).toBeInTheDocument();
      expect(within(panel).getByText('Completed')).toBeInTheDocument();
    });

    it('shows no result header on a Ad Video run', async () => {
      adVideoWorkflowId = 'w1';
      renderRun(
        run([step({ type: 'generate_video', pickedUpAt: ago(1000) })], {
          input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
        }),
      );

      await waitFor(() => expect(document.querySelector('.pv-run-shell')).not.toBeNull());
      expect(screen.queryByText('Result')).not.toBeInTheDocument();
    });

    it('shows skeleton lines hidden from assistive technology, "Working on it…" in a polite status, and the progress outside it', async () => {
      renderRun(run([step({ pickedUpAt: ago(1000), progressPercent: 40 })], { startedAt: ago(5000) }));

      const working = await screen.findByText('Working on it…');
      expect(working.closest('output, [role="status"]')).not.toBeNull();
      const bar = screen.getByRole('progressbar');
      expect(bar).toHaveAttribute('value', '40');
      expect(bar.closest('output, [role="status"]')).toBeNull();
      expect(screen.getByText('40 %')).toBeInTheDocument();
      const skeleton = document.querySelector('.step-result-skeleton');
      expect(skeleton).toHaveAttribute('aria-hidden', 'true');
      expect(skeleton?.children).toHaveLength(3);
    });

    it('shows "Waiting to start…" and no skeleton for a step not picked up', async () => {
      renderRun(run([step()], { startedAt: ago(5000) }));

      expect(await screen.findByText('Waiting to start…')).toBeInTheDocument();
      expect(document.querySelector('.step-result-skeleton')).toBeNull();
    });

    it('shows the saved note once 30 seconds have passed since pickup, without a reload', async () => {
      renderRun(run([step({ pickedUpAt: ago(29_700) })], { startedAt: ago(29_700) }));

      await screen.findByText('Working on it…');
      expect(screen.queryByText(SAVED)).not.toBeInTheDocument();
      expect(await screen.findByText(SAVED, {}, { timeout: 3000 })).toBeInTheDocument();
    });

    it('shows the 5-minute note at its threshold without a reload', async () => {
      renderRun(run([step({ pickedUpAt: ago(60_000) })], { startedAt: ago(299_700) }));

      await screen.findByText('Working on it…');
      expect(screen.queryByText(LONG)).not.toBeInTheDocument();
      expect(await screen.findByText(LONG, {}, { timeout: 3000 })).toBeInTheDocument();
    });

    it('shows the 10-minute note instead of the 5-minute one', async () => {
      renderRun(run([step({ pickedUpAt: ago(60_000) })], { startedAt: ago(600_000) }));

      expect(await screen.findByText(VERY_LONG)).toBeInTheDocument();
      expect(screen.queryByText(LONG)).not.toBeInTheDocument();
    });

    it('shows no running note on a run that is not running', async () => {
      renderRun(
        run([step({ pickedUpAt: ago(60_000) })], { status: 'cancelling', startedAt: ago(1_200_000) }),
      );

      await screen.findByText('Working on it…');
      expect(screen.queryByText(SAVED)).not.toBeInTheDocument();
      expect(screen.queryByText(LONG)).not.toBeInTheDocument();
      expect(screen.queryByText(VERY_LONG)).not.toBeInTheDocument();
    });

    it('says a pending step has no result yet, a skipped one was skipped and an empty one finished without a result', async () => {
      const user = userEvent.setup();
      renderRun(
        run(
          [
            step({ id: 's1', status: 'completed', type: 'echo', mode: 'inline' }),
            step({ id: 's2', stepOrder: 2, status: 'pending', type: 'echo', mode: 'inline' }),
            step({ id: 's3', stepOrder: 3, status: 'skipped', type: 'echo', mode: 'inline' }),
          ],
          { status: 'running' },
        ),
      );

      expect(await screen.findByText('This step finished without a result.')).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: /Step 2/ }));
      expect(screen.getByText('No result for this step yet.')).toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: /Step 3/ }));
      expect(screen.getByText('This step was skipped.')).toBeInTheDocument();
    });

    it('draws a table result, with its size', async () => {
      renderRun(
        run(
          [
            step({
              type: 'echo',
              mode: 'inline',
              status: 'completed',
              output: '[{"name":"A","views":10},{"name":"B","views":2}]',
            }),
          ],
          { status: 'completed' },
        ),
      );

      expect(await screen.findByText('1 table · 2 rows · 2 columns')).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Sort by views' })).toBeInTheDocument();
    });

    it('states the position of a live run under its heading, with no finish time', async () => {
      renderRun(
        run(
          [
            step({ id: 's1', status: 'completed' }),
            step({ id: 's2', stepOrder: 2, pickedUpAt: ago(1000) }),
            step({ id: 's3', stepOrder: 3, status: 'pending' }),
            step({ id: 's4', stepOrder: 4, status: 'pending' }),
          ],
          { status: 'running' },
        ),
      );

      const meta = await screen.findByRole('group', { name: 'Run details' });
      expect(meta).toHaveTextContent('Step 2 of 4 · Inspect the file');
      expect(meta.querySelectorAll('span')).toHaveLength(1);
      expect(meta.closest('output, [role="status"]')).toBeNull();
    });

    it('states finish time, duration and credits of a finished run, and no position', async () => {
      renderRun({
        ...completedPipeline(),
        startedAt: '2026-10-01T10:00:00Z',
        finishedAt: '2026-10-01T10:01:20Z',
        chargedCredits: 12,
      });

      const meta = await screen.findByRole('group', { name: 'Run details' });
      expect(meta).toHaveTextContent('1m 20s');
      expect(meta).toHaveTextContent('12 credits');
      expect(meta).toHaveTextContent(/2026/);
      expect(meta).not.toHaveTextContent('Step 2 of');
    });

    it('shows no credits when they are switched off', async () => {
      renderRun({
        ...completedPipeline(),
        startedAt: '2026-10-01T10:00:00Z',
        finishedAt: '2026-10-01T10:01:20Z',
      });

      expect(await screen.findByRole('group', { name: 'Run details' })).not.toHaveTextContent(
        'credit',
      );
    });

    it('shows no row at all when nothing is known', async () => {
      renderRun(completedPipeline());
      await screen.findByRole('region', { name: 'Extract source audio' });
      expect(screen.queryByRole('group', { name: 'Run details' })).not.toBeInTheDocument();
    });

    it('shows no meta row on a Ad Video run', async () => {
      adVideoWorkflowId = 'w1';
      renderRun(
        run([step({ type: 'generate_video', pickedUpAt: ago(1000) })], {
          startedAt: ago(5000),
          input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
        }),
      );

      await waitFor(() => expect(document.querySelector('.pv-run-shell')).not.toBeNull());
      expect(screen.queryByRole('group', { name: 'Run details' })).not.toBeInTheDocument();
    });
  });

  describe('the run input on the canvas', () => {
    const TASKS_PATH = 'GET /api/v1/runs/r1/review-tasks';
    const TASK = {
      id: 't1',
      runId: 'r1',
      runStepId: 's2',
      reviewType: 'APPROVAL_CHECKPOINT',
      status: 'pending',
      originalPayload: 'Draft caption',
    };

    const twoSteps = (overrides: Partial<RunResponse> = {}, second: Partial<RunStepResponse> = {}) =>
      run(
        [
          step({ id: 's1', status: 'completed', output: PROBE_OUTPUT }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'extract_audio',
            status: 'running',
            pickedUpAt: '2026-10-01T10:00:02Z',
            ...second,
          }),
        ],
        { status: 'running', ...overrides },
      );

    const completedTwo = (overrides: Partial<RunResponse> = {}) =>
      run(
        [
          step({ id: 's1', status: 'completed', output: PROBE_OUTPUT }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'extract_audio',
            status: 'completed',
            output: '{"sampleRate":16000}',
          }),
        ],
        { status: 'completed', ...overrides },
      );

    const waitingRun = () =>
      run(
        [
          step({ id: 's1', type: 'echo', mode: 'inline', status: 'completed', output: 'Draft caption' }),
          step({
            id: 's2',
            stepOrder: 2,
            type: 'APPROVAL_CHECKPOINT',
            mode: 'inline',
            status: 'pending',
          }),
        ],
        { status: 'waiting_approval', input: 'Draft caption' },
      );

    const textRun = (overrides: Partial<RunResponse> = {}) =>
      run([step({ id: 's1', type: 'echo', mode: 'inline', status: 'completed', output: 'x' })], {
        status: 'completed',
        ...overrides,
      });

    /** The run a pushed update returns is whatever `served.body` holds when the page reads it. */
    function renderWide(initial: RunResponse, extra: Record<string, Handler> = {}) {
      const served = { body: initial };
      const media = stubMatchMedia(true);
      stubFlowEnvironment();
      const calls = stubApi({
        'GET /api/v1/runs/r1': () => ({ status: 200, body: served.body }),
        [TASKS_PATH]: { status: 200, body: [TASK] },
        ...extra,
      });
      renderRoute('/workflows/:workflowId/runs/:runId', '/workflows/w1/runs/r1', <RunProgressPage />);
      return { served, media, calls };
    }

    // The canvas pans on a mouse press, which jsdom's synthetic events cannot carry; a click is enough.
    const press = (element: HTMLElement) => fireEvent.click(element);
    const inputNode = () => screen.findByRole('button', { name: /^Input/ });
    const stepNode = (name: RegExp) => screen.getByRole('button', { name });
    const inputPanel = () => screen.queryByRole('region', { name: 'Input' });
    const announcement = () =>
      screen.getByRole('main').querySelector('output.visually-hidden');

    async function pushRun(
      served: { body: RunResponse },
      calls: Array<{ path: string }>,
      body: RunResponse,
    ) {
      served.body = body;
      const reads = runReads(calls);
      push();
      await waitFor(() => expect(runReads(calls)).toBeGreaterThan(reads));
    }

    it('shows the Input node as a button that selects the run input and labels the panel "Input"', async () => {
      renderWide(completedTwo());

      press(await inputNode());

      expect(await inputNode()).toHaveAttribute('aria-pressed', 'true');
      expect(stepNode(/Extract source audio/)).toHaveAttribute('aria-pressed', 'false');
      expect(inputPanel()).toBeInTheDocument();
      expect(screen.queryByRole('region', { name: 'Extract source audio' })).not.toBeInTheDocument();
    });

    it('reaches the Input node before the step nodes', async () => {
      renderWide(completedTwo());

      const input = await inputNode();
      const nodes = screen
        .getAllByRole('button')
        .filter((button) => button.hasAttribute('aria-pressed'));
      expect(nodes[0]).toBe(input);
      expect(nodes).toHaveLength(3);
    });

    it('keeps a picked input across a pushed update', async () => {
      const { served, calls } = renderWide(twoSteps());

      press(await inputNode());
      await pushRun(served, calls, twoSteps({}, { progressPercent: 60 }));

      expect(inputPanel()).toBeInTheDocument();
      expect(await inputNode()).toHaveAttribute('aria-pressed', 'true');
    });

    it('takes the input pick back when the run waits for approval', async () => {
      const { served, calls } = renderWide(twoSteps());

      press(await inputNode());
      await pushRun(served, calls, waitingRun());

      await waitFor(() => expect(inputPanel()).not.toBeInTheDocument());
      expect(stepNode(/Review/)).toHaveAttribute('aria-pressed', 'true');
    });

    it('takes the input pick back when the run ends in error', async () => {
      const { served, calls } = renderWide(twoSteps());

      press(await inputNode());
      await pushRun(
        served,
        calls,
        twoSteps({ status: 'error' }, { status: 'error', errorCode: 'queue_timeout' }),
      );

      await waitFor(() => expect(inputPanel()).not.toBeInTheDocument());
      expect(
        screen.getByText('The media engine was too busy to start this in time. Try running again.'),
      ).toBeInTheDocument();
    });

    it('keeps the unsaved edit of the approval form when the member looks at the input and comes back', async () => {
      const user = userEvent.setup();
      renderWide(waitingRun());

      const content = await screen.findByLabelText('Content to approve');
      await user.clear(content);
      await user.type(content, 'Edited caption');
      press(await inputNode());
      expect(inputPanel()).toBeInTheDocument();
      expect(screen.getByLabelText('Content to approve')).not.toBeVisible();
      press(stepNode(/Review/));

      expect(await screen.findByLabelText('Content to approve')).toHaveValue('Edited caption');
    });

    it('announces "Input", then the default step again when the member goes back to it', async () => {
      renderWide(completedTwo());

      press(await inputNode());
      expect(announcement()).toHaveTextContent('Input');
      press(stepNode(/Extract source audio/));

      expect(announcement()).toHaveTextContent('Extract source audio, Completed');
    });

    it('shows the default step again when the window narrows', async () => {
      const { media } = renderWide(completedTwo());

      press(await inputNode());
      expect(inputPanel()).toBeInTheDocument();
      act(() => media.setMatches(false));

      expect(await screen.findByRole('region', { name: 'Extract source audio' })).toBeInTheDocument();
      expect(inputPanel()).not.toBeInTheDocument();
    });

    it('shows the full text of a text input, without Copy', async () => {
      renderWide(textRun({ input: 'Summarise this article about rice prices' }));

      press(await inputNode());

      expect(inputPanel()).toHaveTextContent('Summarise this article about rice prices');
      expect(within(inputPanel()!).queryByRole('button', { name: 'Copy' })).not.toBeInTheDocument();
    });

    it('lists the fields of a JSON input as written', async () => {
      renderWide(
        textRun({
          input: '{"sourceUrl":"https://www.tiktok.com/@a/video/1","count":3,"tags":["x"]}',
        }),
      );

      press(await inputNode());

      const panel = inputPanel()!;
      expect(within(panel).getByText('sourceUrl')).toBeInTheDocument();
      expect(within(panel).getByText('https://www.tiktok.com/@a/video/1')).toBeInTheDocument();
      expect(within(panel).getByText('3')).toBeInTheDocument();
      expect(within(panel).getByText('["x"]')).toBeInTheDocument();
    });

    it('says the run started without input when it has no input and no upload', async () => {
      renderWide(textRun({ input: '' }));

      press(await inputNode());

      expect(await screen.findByText('This run started without input.')).toBeInTheDocument();
    });

    it('counts the uploads instead of showing them again, and does not claim the run had no input', async () => {
      const upload = (key: string) => ({
        bindingKey: key,
        kind: 'image',
        mimeType: 'image/png',
        url: `http://localhost:9000/in/${key}.png`,
        expiresAt: '2099-01-01T00:00:00Z',
      });
      renderWide(textRun({ input: '' }), {
        'GET /api/v1/runs/r1/inputs': { status: 200, body: [upload('a'), upload('b')] },
      });

      await screen.findAllByAltText(/Input image/);
      press(await inputNode());

      expect(await within(inputPanel()!).findByText('2 images')).toBeInTheDocument();
      expect(screen.queryByText('This run started without input.')).not.toBeInTheDocument();
      expect(screen.getAllByAltText(/Input image/)).toHaveLength(2);
    });

    it('counts an uploaded document as a document, not as an image', async () => {
      renderWide(textRun({ input: '' }), {
        'GET /api/v1/runs/r1/inputs': {
          status: 200,
          body: [
            {
              bindingKey: 'media',
              kind: 'document',
              mimeType: 'application/pdf',
              url: 'http://localhost:9000/in/a.pdf',
              expiresAt: '2099-01-01T00:00:00Z',
            },
          ],
        },
      });

      await screen.findByRole('link', { name: 'Open the uploaded document' });
      press(await inputNode());

      expect(await within(inputPanel()!).findByText('1 document')).toBeInTheDocument();
      expect(within(inputPanel()!).queryByText('1 image')).not.toBeInTheDocument();
    });

    it('shows no JSON rows for a file run that holds a JSON reference', async () => {
      renderWide(
        run([step({ id: 's1', status: 'completed' })], {
          status: 'completed',
          input: '{"objectKey":"u/1"}',
        }),
      );

      press(await inputNode());

      expect(inputPanel()).not.toHaveTextContent('objectKey');
    });

    it('leaves the Input node a plain node on a Ad Video run', async () => {
      adVideoWorkflowId = 'w1';
      renderWide(
        run([step({ id: 's1', type: 'generate_video', mode: 'remote', status: 'completed' })], {
          status: 'completed',
          input: JSON.stringify({ productName: 'Cup', description: 'Nice cup' }),
        }),
      );

      await waitFor(() => expect(document.querySelector('.pv-run-shell')).not.toBeNull());
      await waitFor(() => expect(document.querySelector('.run-canvas__input')).not.toBeNull());
      expect(screen.queryByRole('button', { name: /^Input/ })).not.toBeInTheDocument();
    });
  });
});
