import type { RunStepResponse } from '@flow-cortex/api-client';
import { render, waitFor } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { StepNodeMediaPreview } from './StepNodeMediaPreview';

const URL_PATH = '/api/v1/runs/r1/steps/2/outputs/clip.mp4/url';
const SIGNED = 'http://localhost:9000/out/clip.mp4?sig=1';

function step(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  return {
    id: 's2',
    stepOrder: 2,
    type: 'generate_video',
    mode: 'remote',
    status: 'completed',
    attempt: 1,
    deliveryCount: 0,
    outputs: [{ name: 'clip.mp4', mime: 'video/mp4', bytes: 300_000 }],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    ...overrides,
  };
}

describe('StepNodeMediaPreview', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('plays the stored video of a completed step', async () => {
    const calls = stubApi({
      [`GET ${URL_PATH}`]: {
        status: 200,
        body: { url: SIGNED, expiresAt: '2099-01-01T00:00:00Z' },
      },
    });
    const { container } = renderRoute('/', '/', <StepNodeMediaPreview runId="r1" step={step()} />);

    await waitFor(() => expect(container.querySelector('video')).toHaveAttribute('src', SIGNED));
    expect(calls.map((call) => call.path)).toEqual([URL_PATH]);
  });

  it.each([
    ['a step outside a run', undefined, step()],
    ['a step that has not completed', 'r1', step({ status: 'running' })],
    [
      'a step without a video or an image',
      'r1',
      step({ outputs: [{ name: 'speech.wav', mime: 'audio/wav', bytes: 80_000 }] }),
    ],
  ])('shows nothing and needs no query client for %s', (_name, runId, value) => {
    const { container } = render(<StepNodeMediaPreview runId={runId} step={value} />);

    expect(container).toBeEmptyDOMElement();
  });
});
