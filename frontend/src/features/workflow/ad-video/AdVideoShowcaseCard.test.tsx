import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { AdVideoShowcaseCard } from './AdVideoShowcaseCard';

const NOT_EDITABLE = { editable: false, editableFields: [], editRevision: 1 };
const MC_STEPS = [
  { id: 's7', stepOrder: 7, type: 'generate_video', status: 'completed', attempt: 1, deliveryCount: 1, mode: 'remote' as const, outputs: [], children: [], ...NOT_EDITABLE },
  { id: 's8', stepOrder: 8, type: 'generate_video', status: 'completed', attempt: 1, deliveryCount: 1, mode: 'remote' as const, outputs: [], children: [], ...NOT_EDITABLE },
  { id: 's9', stepOrder: 9, type: 'lipsync_video', status: 'completed', attempt: 1, deliveryCount: 1, mode: 'remote' as const, outputs: [], children: [], ...NOT_EDITABLE },
  {
    ...NOT_EDITABLE,
    id: 's10',
    stepOrder: 10,
    type: 'render_video',
    status: 'completed',
    attempt: 1,
    deliveryCount: 1,
    mode: 'remote' as const,
    outputs: [{ name: 'final.mp4', mime: 'video/mp4', bytes: 500_000, downloadable: true }],
    children: [],
  },
];
const REDO = /^(Làm lại|Redo)$/i;
const SCENE_REDO = /Làm lại Cảnh|Redo Scene/i;
const LIP_SYNC_REDO = /Đồng bộ lại khẩu hình|Re-sync lip/i;
const PREVIEW_URL = 'GET /api/v1/runs/r1/steps/10/outputs/final.mp4/url';
const PREVIEW = {
  status: 200,
  body: { url: 'https://cdn.example/final.mp4', expiresAt: '2099-01-01T00:00:00Z' },
};

function renderShowcase(steps = MC_STEPS) {
  return renderRoute(
    '/',
    '/',
    <AdVideoShowcaseCard
      runId="r1"
      workflowId="9aa35334-b672-4b6c-93e8-1a4c2cc14302"
      renderStep={MC_STEPS[3]!}
      artifact={MC_STEPS[3]!.outputs[0]!}
      steps={steps}
    />,
  );
}

describe('AdVideoShowcaseCard redo actions', () => {
  beforeEach(() => {
    setToken('t', true);
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
  });

  it('hides redo by default when the run only has scene targets', async () => {
    vi.stubEnv('VITE_AD_VIDEO_SCENE_REDO_ENABLED', '');
    stubApi({ [PREVIEW_URL]: PREVIEW });
    renderShowcase(MC_STEPS.filter((step) => step.type !== 'lipsync_video'));

    expect(screen.queryByRole('button', { name: REDO })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Tải video|Download video/i })).toBeInTheDocument();
    await waitFor(() =>
      expect(document.querySelector('video')).toHaveAttribute('src', PREVIEW.body.url),
    );
  });

  it('offers only lip-sync redo when scene redo is disabled', async () => {
    vi.stubEnv('VITE_AD_VIDEO_SCENE_REDO_ENABLED', 'false');
    const user = userEvent.setup();
    stubApi({ [PREVIEW_URL]: PREVIEW });
    renderShowcase();

    await user.click(screen.getByRole('button', { name: REDO }));

    expect(screen.getByRole('button', { name: LIP_SYNC_REDO })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: SCENE_REDO })).not.toBeInTheDocument();
  });

  it('submits selective scene redo with optional note and handles 402 cost confirmation', async () => {
    vi.stubEnv('VITE_AD_VIDEO_SCENE_REDO_ENABLED', 'true');
    const user = userEvent.setup();
    let attempt = 0;
    const calls = stubApi({
      [PREVIEW_URL]: PREVIEW,
      'POST /api/v1/ad-videos/runs/r1/redo': () => {
        attempt += 1;
        if (attempt === 1) {
          return {
            status: 402,
            body: { status: 402, code: 'INSUFFICIENT_CREDITS', balance: 50, required: 120, shortfall: 70 },
          };
        }
        return {
          status: 200,
          body: { id: 'r2', workflowId: '9aa35334-b672-4b6c-93e8-1a4c2cc14302', status: 'running', steps: [] },
        };
      },
    });

    renderShowcase();

    const redo = screen.getByRole('button', { name: REDO });
    expect(redo).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByRole('button', { name: /Làm lại Cảnh 1|Redo Scene 1/i })).not.toBeInTheDocument();
    expect(screen.queryByText(/480 × 854|9:16/)).not.toBeInTheDocument();
    await user.click(redo);
    expect(redo).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('button', { name: /Làm lại Cảnh 1|Redo Scene 1/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: LIP_SYNC_REDO })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Làm lại Cảnh 2|Redo Scene 2/i }));
    await user.type(screen.getByLabelText(/Ghi chú chỉnh cảnh|Scene adjustment note/i), 'Quay chậm hơn');
    await user.click(screen.getByRole('button', { name: /Xác nhận làm lại|Confirm redo/i }));

    const confirmCost = await screen.findByRole('button', { name: /Xác nhận tiếp tục|Confirm anyway/i });
    await user.click(confirmCost);

    await waitFor(() => {
      const redoCalls = calls.filter((c) => c.path === '/api/v1/ad-videos/runs/r1/redo');
      expect(redoCalls.map((c) => c.body)).toEqual([
        { redoSteps: [8], sceneNote: 'Quay chậm hơn', acknowledgeCost: false },
        { redoSteps: [8], sceneNote: 'Quay chậm hơn', acknowledgeCost: true },
      ]);
    });
  });
});
