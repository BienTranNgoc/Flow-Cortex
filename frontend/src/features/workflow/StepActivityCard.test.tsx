import type { RunStepResponse } from '@flow-cortex/api-client';
import { act, render, screen } from '@testing-library/react';
import i18n from '../../lib/i18n';
import viWorkflow from '../../locales/vi/workflow.json';
import { StepActivityCard } from './StepActivityCard';

const NOW = new Date('2026-12-19T10:00:00Z');

function clip(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  return {
    id: 's1',
    stepOrder: 2,
    type: 'generate_video',
    mode: 'remote',
    status: 'running',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    startedAt: new Date(NOW.getTime() - 5_000).toISOString(),
    pickedUpAt: new Date(NOW.getTime() - 5_000).toISOString(),
    ...overrides,
  };
}

const renderCard = (step: RunStepResponse) =>
  render(<StepActivityCard step={step} stepTitle="Video clip" />);

/** The visible wait line: the live sentence plus the estimate that sits beside it. */
const waitLine = (container: HTMLElement) =>
  container.querySelector('.pv-activity-wait')?.textContent;
const liveText = (container: HTMLElement) =>
  container.querySelector('[aria-live="polite"]')?.textContent;
const coldStart = (etaMinSeconds: number, etaMaxSeconds: number): RunStepResponse =>
  clip({
    vendorWait: {
      phase: 'starting_machine',
      etaMinSeconds,
      etaMaxSeconds,
      reportedAt: NOW.toISOString(),
    },
  });

describe('StepActivityCard clip waiting line', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(NOW);
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('keeps the card as it was when the step has no vendorWait', () => {
    const { container } = renderCard(clip());

    expect(container.querySelector('[aria-live="polite"]')?.textContent).toBe('');
    expect(screen.getByText('Generating 9:16 video clip…')).toBeInTheDocument();
    expect(container.innerHTML).toMatchInlineSnapshot(`"<div class="pv-activity-card"><div class="pv-activity-head"><h3 class="pv-activity-title">2. Video clip</h3><span class="pv-activity-elapsed"><svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" fill="currentColor" viewBox="0 0 256 256" aria-hidden="true"><path d="M128,24A104,104,0,1,0,232,128,104.11,104.11,0,0,0,128,24Zm0,192a88,88,0,1,1,88-88A88.1,88.1,0,0,1,128,216Zm64-88a8,8,0,0,1-8,8H128a8,8,0,0,1-8-8V72a8,8,0,0,1,16,0v48h48A8,8,0,0,1,192,128Z"></path></svg>Elapsed 00:05</span></div><div class="pv-indeterminate-track" role="progressbar" aria-label="Step 2 progress"><div class="pv-indeterminate-bar"></div></div><div class="pv-activity-wait--idle"><div class="pv-activity-live" aria-live="polite"></div></div><p class="pv-activity-line">Generating 9:16 video clip…</p></div>"`);
  });

  it('shows the cold start sentence with the estimate in minutes and the close-page hint', () => {
    const { container } = renderCard(
      clip({
        vendorWait: {
          phase: 'starting_machine',
          etaMinSeconds: 420,
          etaMaxSeconds: 660,
          reportedAt: NOW.toISOString(),
        },
      }),
    );

    expect(waitLine(container)).toBe(
      'Starting a machine… usually 5–10 minutes · expected to finish in 7–11 min',
    );
    expect(screen.queryByText('Generating 9:16 video clip…')).toBeNull();
    expect(screen.getByText('You can close this page, the run keeps going')).toBeInTheDocument();
  });

  it('shows how many videos are ahead while queued, and no error label', () => {
    renderCard(
      clip({ vendorWait: { phase: 'in_queue', queuePosition: 1, reportedAt: NOW.toISOString() } }),
    );

    expect(screen.getByText('Waiting in line — 1 ahead of you')).toBeInTheDocument();
    expect(screen.queryByText(/busy|error/i)).toBeNull();
  });

  it('shows no close-page hint and keeps the bar indeterminate while rendering', () => {
    const { container } = renderCard(
      clip({
        progressPercent: 40,
        vendorWait: {
          phase: 'rendering',
          etaMinSeconds: 30,
          etaMaxSeconds: 50,
          reportedAt: NOW.toISOString(),
        },
      }),
    );

    expect(waitLine(container)).toBe('Creating the clip · expected to finish in 1 min');
    expect(screen.queryByText('You can close this page, the run keeps going')).toBeNull();
    expect(container.querySelector('progress')).toBeNull();
    expect(container.querySelector('.pv-indeterminate-bar')).not.toBeNull();
  });

  it('names the ratio of the clip that is made', () => {
    const { rerender } = renderCard(clip());
    expect(screen.getByText('Generating 9:16 video clip…')).toBeInTheDocument();

    rerender(<StepActivityCard step={clip()} stepTitle="Video clip" isFilm />);
    expect(screen.getByText('Generating 16:9 video clip…')).toBeInTheDocument();
  });

  it('keeps the live region mounted so the first vendorWait text is announced as an update', () => {
    const { container, rerender } = renderCard(clip());
    const region = container.querySelector('[aria-live="polite"]');
    expect(region).not.toBeNull();
    expect(region?.textContent).toBe('');

    rerender(
      <StepActivityCard
        step={clip({
          vendorWait: { phase: 'in_queue', queuePosition: 2, reportedAt: NOW.toISOString() },
        })}
        stepTitle="Video clip"
      />,
    );

    expect(container.querySelector('[aria-live="polite"]')).toBe(region);
    expect(region?.textContent).toBe('Waiting in line — 2 ahead of you');
  });

  it('announces only the phase sentence, never the estimate', () => {
    const { container } = renderCard(coldStart(364, 537));

    expect(liveText(container)).toBe('Starting a machine… usually 5–10 minutes');
    expect(waitLine(container)).toBe(
      'Starting a machine… usually 5–10 minutes · expected to finish in 7–9 min',
    );
  });

  it('keeps the live text unchanged when only the estimate changes', () => {
    const { container, rerender } = renderCard(coldStart(364, 537));
    const region = container.querySelector('[aria-live="polite"]');
    const before = liveText(container);

    rerender(<StepActivityCard step={coldStart(243, 358)} stepTitle="Video clip" />);

    expect(container.querySelector('[aria-live="polite"]')).toBe(region);
    expect(liveText(container)).toBe(before);
    expect(waitLine(container)).toContain('expected to finish in 5–6 min');
  });

  it('shows the same visible line in Vietnamese, with the estimate outside the live region', async () => {
    await i18n.changeLanguage('vi');
    try {
      const { container } = renderCard(coldStart(364, 537));

      expect(waitLine(container)).toBe(
        'Đang khởi động máy… thường mất 5–10 phút · dự kiến xong sau 7–9 phút',
      );
      expect(liveText(container)).toBe('Đang khởi động máy… thường mất 5–10 phút');
    } finally {
      await i18n.changeLanguage('en');
    }
  });

  it('words the vi waiting sentences as the spec fixes them', () => {
    const wait = viWorkflow.step.activity.wait;
    expect(wait.in_queue).toBe('Đang xếp hàng — còn {{n}} video trước bạn');
    expect(wait.no_capacity).toBe('Máy tạo clip đang bận hết, đang chờ máy trống');
  });

  it('keeps the live region text still while the elapsed clock ticks', () => {
    const { container } = renderCard(
      clip({
        vendorWait: {
          phase: 'starting_machine',
          etaMinSeconds: 420,
          etaMaxSeconds: 660,
          reportedAt: NOW.toISOString(),
        },
      }),
    );
    const region = container.querySelector('[aria-live="polite"]');
    const before = region?.textContent;
    const elapsedBefore = container.querySelector('.pv-activity-elapsed')?.textContent;

    act(() => {
      vi.advanceTimersByTime(60_000);
    });

    expect(before).toContain('Starting a machine');
    expect(container.querySelector('[aria-live="polite"]')?.textContent).toBe(before);
    expect(container.querySelector('.pv-activity-elapsed')?.textContent).not.toBe(elapsedBefore);
  });
});
