import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type RecordedCall } from '../../test/fakeApi';
import { FakeXhr } from '../../test/fakeXhr';
import { WorkflowDetailPage } from './WorkflowDetailPage';

const DUB: WorkflowResponse = {
  id: 'w1',
  name: 'Lồng tiếng Việt',
  isShared: true,
  available: true,
  steps: [
    { id: 'd1', stepOrder: 1, name: 'probe', type: 'probe', mode: 'remote' },
    { id: 'd2', stepOrder: 2, name: 'extract_audio', type: 'extract_audio', mode: 'remote' },
    { id: 'd3', stepOrder: 3, name: 'transcribe', type: 'transcribe', mode: 'remote' },
    { id: 'd4', stepOrder: 4, name: 'translate', type: 'translate', mode: 'inline' },
    { id: 'd5', stepOrder: 5, name: 'review', type: 'APPROVAL_CHECKPOINT', mode: 'inline' },
    { id: 'd6', stepOrder: 6, name: 'separate_audio', type: 'separate_audio', mode: 'remote' },
    { id: 'd7', stepOrder: 7, name: 'tts', type: 'tts', mode: 'inline' },
    { id: 'd8', stepOrder: 8, name: 'compose_dub', type: 'compose_dub', mode: 'remote' },
  ],
};

const CHECK: WorkflowResponse = {
  id: 'w1',
  name: 'Check a video file',
  isShared: true,
  available: true,
  steps: [{ id: 'c1', stepOrder: 1, name: 'Check the file', type: 'probe', mode: 'remote' }],
};

const GRANT = {
  uploadId: 'up-1',
  url: 'http://localhost:9000/flowcortex-uploads/u/up-1',
  method: 'PUT',
  headers: { 'Content-Type': 'video/mp4' },
  expiresAt: '2026-10-01T10:15:00Z',
  maxBytes: 524288000,
};

const GEMINI = 'The speech in your video is sent to Google Gemini to translate and voice it.';
const UP_TO_60 = 'Videos up to 60 seconds.';
const SAVE_FIRST = 'Save the video to your phone or computer first, then upload it here.';
const SWITCHED_OFF = 'Vietnamese dubbing is switched off right now.';

function clip() {
  const picked = new File(['0123456789'], 'clip.mp4');
  Object.defineProperty(picked, 'size', { value: 10 });
  return picked;
}

function renderForm(workflow: WorkflowResponse) {
  const calls = stubApi({
    'GET /api/v1/workflows/w1': { status: 200, body: workflow },
    'GET /api/v1/capabilities': {
      status: 200,
      body: { mediaEnabled: true, productVideoEnabled: false },
    },
    'POST /api/v1/uploads': { status: 201, body: GRANT },
    'POST /api/v1/workflows/w1/runs': { status: 200, body: { id: 'r1', status: 'running' } },
  });
  const view = renderRoute(
    '/workflows/:id',
    '/workflows/w1',
    <WorkflowDetailPage />,
    <Route path="/workflows/:workflowId/runs/:runId" element={<p>Run page r1</p>} />,
  );
  return Object.assign(calls, { queryClient: view.queryClient });
}

function runStart(calls: RecordedCall[]) {
  return calls.find((call) => call.method === 'POST' && call.path.endsWith('/runs'));
}

async function submit(user: ReturnType<typeof userEvent.setup>) {
  await user.upload(await screen.findByLabelText('Media file'), clip());
  await user.click(screen.getByRole('button', { name: 'Start run' }));
  await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
  act(() => FakeXhr.instances[0]!.respond(200));
  expect(await screen.findByText('Run page r1')).toBeInTheDocument();
}

describe('MediaStartForm — the dub workflow', () => {
  beforeEach(() => {
    setToken('t', true);
    FakeXhr.instances.length = 0;
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    vi.stubGlobal('scrollTo', vi.fn());
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('offers Nữ and Nam with Nữ chosen, and sends voice female when untouched', async () => {
    const user = userEvent.setup();
    const calls = renderForm(DUB);

    const female = await screen.findByRole('radio', { name: 'Nữ' });
    const male = screen.getByRole('radio', { name: 'Nam' });
    expect(female).toBeChecked();
    expect(male).not.toBeChecked();
    expect(screen.getByRole('group', { name: 'Voice' })).toContainElement(female);

    await submit(user);
    expect(runStart(calls)?.body).toEqual({
      uploadId: 'up-1',
      originalName: 'clip.mp4',
      options: { voice: 'female' },
    });
  });

  it('sends voice male after the member picks Nam', async () => {
    const user = userEvent.setup();
    const calls = renderForm(DUB);

    await user.click(await screen.findByRole('radio', { name: 'Nam' }));
    expect(screen.getByRole('radio', { name: 'Nam' })).toBeChecked();

    await submit(user);
    expect(runStart(calls)?.body).toEqual({
      uploadId: 'up-1',
      originalName: 'clip.mp4',
      options: { voice: 'male' },
    });
  });

  it('shows the Gemini notice, the 60-second limit and the save-first line before submit', async () => {
    renderForm(DUB);

    const field = await screen.findByLabelText('Media file');
    expect(screen.getByText(GEMINI)).toBeInTheDocument();
    expect(field).toHaveAccessibleDescription(`${UP_TO_60} ${SAVE_FIRST}`);
    expect(screen.getByText(UP_TO_60)).toBeInTheDocument();
    expect(screen.getByText(SAVE_FIRST)).toBeInTheDocument();
  });

  it('shows the switched-off sentence and a disabled submit when the workflow is unavailable', async () => {
    const calls = renderForm({ ...DUB, available: false });
    await settled(calls.queryClient);

    expect(await screen.findByText(SWITCHED_OFF)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Start run' })).toBeDisabled();
  });

  it('keeps the voice control and dub sentences off any other upload workflow', async () => {
    const user = userEvent.setup();
    const calls = renderForm(CHECK);

    await screen.findByLabelText('Media file');
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    expect(screen.queryByText(GEMINI)).not.toBeInTheDocument();
    expect(screen.queryByText(UP_TO_60)).not.toBeInTheDocument();

    await submit(user);
    expect(runStart(calls)?.body).toEqual({ uploadId: 'up-1', originalName: 'clip.mp4' });
  });
});
