import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type RecordedCall } from '../../test/fakeApi';
import { FakeXhr } from '../../test/fakeXhr';
import { WorkflowDetailPage } from './WorkflowDetailPage';

const DUB: WorkflowResponse = {
  id: 'w1',
  name: 'Lồng tiếng Việt',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  owned: false,
  startInput: 'upload',
  inputFields: [],
  steps: [
    { id: 'd1', stepOrder: 1, name: 'probe', type: 'probe', mode: 'remote' },
    { id: 'd2', stepOrder: 2, name: 'extract_audio', type: 'extract_audio', mode: 'remote' },
    { id: 'd3', stepOrder: 3, name: 'transcribe', type: 'transcribe', mode: 'remote' },
    { id: 'd4', stepOrder: 4, name: 'translate', type: 'translate', mode: 'inline' },
    { id: 'd5', stepOrder: 5, name: 'review', type: 'APPROVAL_CHECKPOINT', mode: 'inline' },
    { id: 'd6', stepOrder: 6, name: 'separate_audio', type: 'separate_audio', mode: 'remote' },
    { id: 'd7', stepOrder: 7, name: 'tts', type: 'tts', mode: 'inline' },
    { id: 'd8', stepOrder: 8, name: 'compose_dub', type: 'compose_sales_dub', mode: 'remote' },
  ],
};

const CHECK: WorkflowResponse = {
  ...DUB,
  name: 'Check a video file',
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

const GEMINI =
  'The speech in your video, and any sales details you fill in, are sent to the AI services FlowCortex uses to translate and voice it.';
const PRICE_PROBLEM = 'Enter a price from 1.000 to 1.000.000.000 VND, for example 199.000.';
const UP_TO_60 = 'Videos up to 60 seconds.';
const SAVE_FIRST = 'Save the video to your phone or computer first, then upload it here.';
const SWITCHED_OFF = 'Vietnamese dubbing is switched off right now.';

function clip() {
  const picked = new File(['0123456789'], 'clip.mp4');
  Object.defineProperty(picked, 'size', { value: 10 });
  return picked;
}

function renderForm(
  workflow: WorkflowResponse,
  started: { status: number; body: object } = {
    status: 200,
    body: { id: 'r1', status: 'running' },
  },
) {
  const calls = stubApi({
    'GET /api/v1/workflows/w1': { status: 200, body: workflow },
    'GET /api/v1/capabilities': {
      status: 200,
      body: { mediaEnabled: true, adVideoEnabled: false },
    },
    'POST /api/v1/uploads': { status: 201, body: GRANT },
    'POST /api/v1/workflows/w1/runs': started,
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

  it('offers both voices with the female one chosen, and sends voice female when untouched', async () => {
    const user = userEvent.setup();
    const calls = renderForm(DUB);

    const female = await screen.findByRole('radio', { name: 'Female' });
    const male = screen.getByRole('radio', { name: 'Male' });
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

  it('sends voice male after the member picks it', async () => {
    const user = userEvent.setup();
    const calls = renderForm(DUB);

    await user.click(await screen.findByRole('radio', { name: 'Male' }));
    expect(screen.getByRole('radio', { name: 'Male' })).toBeChecked();

    await submit(user);
    expect(runStart(calls)?.body).toEqual({
      uploadId: 'up-1',
      originalName: 'clip.mp4',
      options: { voice: 'male' },
    });
  });

  it.each(['199000', '199.000', ' 199,000 '])(
    'sends the sales details with the price %j as whole VND',
    async (price) => {
      const user = userEvent.setup();
      const calls = renderForm(DUB);

      await user.type(await screen.findByLabelText('Product name'), ' Quạt mini ');
      await user.type(screen.getByLabelText('Price (VND)'), price);
      await user.type(screen.getByLabelText('Offer'), '  ');

      await submit(user);
      expect(runStart(calls)?.body).toEqual({
        uploadId: 'up-1',
        originalName: 'clip.mp4',
        options: { voice: 'female', sales: { product: 'Quạt mini', price: 199000 } },
      });
    },
  );

  it.each(['999', '199k', '19.90', '1.250,000', '1000000001'])(
    'refuses the price %s beside its field before anything is uploaded',
    async (price) => {
      const user = userEvent.setup();
      const calls = renderForm(DUB);

      const field = await screen.findByLabelText('Price (VND)');
      expect(field.closest('details')).not.toHaveAttribute('open');
      await user.type(field, price);
      await user.upload(screen.getByLabelText('Media file'), clip());
      await user.click(screen.getByRole('button', { name: 'Start run' }));

      expect(field).toBeInvalid();
      expect(field).toHaveAccessibleDescription(PRICE_PROBLEM);
      expect(field.closest('details')).toHaveAttribute('open');
      expect(calls.filter((call) => call.method === 'POST')).toEqual([]);

      await user.type(field, '0');
      expect(field).not.toBeInvalid();
    },
  );

  it('shows a server refusal of a sales detail beside that field', async () => {
    const user = userEvent.setup();
    const message = 'Keep the offer to 80 characters.';
    renderForm(DUB, {
      status: 400,
      body: { status: 400, errors: { 'options.sales.offer': message } },
    });

    const offer = await screen.findByLabelText('Offer');
    await user.type(offer, 'mua 1 tặng 1');
    await user.upload(screen.getByLabelText('Media file'), clip());
    await user.click(screen.getByRole('button', { name: 'Start run' }));
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    expect(offer).toBeDisabled();
    act(() => FakeXhr.instances[0]!.respond(200));

    await waitFor(() => expect(offer).toHaveAccessibleDescription(message));
    expect(offer.closest('details')).toHaveAttribute('open');
    expect(offer).toBeEnabled();
    expect(offer).toHaveValue('mua 1 tặng 1');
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

  it('takes the first file again when it is picked after another one was dropped', async () => {
    const user = userEvent.setup();
    renderForm(CHECK);
    const field = await screen.findByLabelText('Media file');
    const dropzone = field.closest('.media-dropzone')!;
    const first = clip();

    await user.upload(field, first);
    expect(dropzone).toHaveTextContent('clip.mp4');
    fireEvent.drop(dropzone, { dataTransfer: { files: [new File(['x'], 'dropped.mp4')] } });
    expect(dropzone).toHaveTextContent('dropped.mp4');

    // Like a browser, `upload` fires no change when the input already holds this very file.
    await user.upload(field, first);
    expect(dropzone).toHaveTextContent('clip.mp4');
    expect(dropzone).not.toHaveTextContent('dropped.mp4');
  });

  it('refuses a dropped file of another type', async () => {
    renderForm(CHECK);
    const dropzone = (await screen.findByLabelText('Media file')).closest('.media-dropzone')!;

    fireEvent.drop(dropzone, { dataTransfer: { files: [new File(['x'], 'notes.txt')] } });

    expect(await screen.findByRole('alert')).toHaveTextContent("This file type can't be checked yet.");
  });

  it('keeps the voice control and dub sentences off any other upload workflow', async () => {
    const user = userEvent.setup();
    const calls = renderForm(CHECK);

    await screen.findByLabelText('Media file');
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Product name')).not.toBeInTheDocument();
    expect(screen.queryByText(GEMINI)).not.toBeInTheDocument();
    expect(screen.queryByText(UP_TO_60)).not.toBeInTheDocument();

    await submit(user);
    expect(runStart(calls)?.body).toEqual({ uploadId: 'up-1', originalName: 'clip.mp4' });
  });
});
