import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { stubMatchMedia } from '../../test/matchMedia';
import { MAX_ZOOM } from '../workflow/runCanvasModel';
import { EdgeLegend, ProblemSummary, ZoomControls } from './CanvasChrome';
import {
  CANVAS_STEPS,
  findNode,
  installCanvasEnvironment,
  openCanvas,
  preloadCanvasChunk,
  restoreCanvasEnvironment,
} from './canvasTestKit';

describe('canvas chrome', () => {
  beforeAll(preloadCanvasChunk);
  beforeEach(installCanvasEnvironment);
  afterEach(restoreCanvasEnvironment);

  it('lists the three edge kinds in the legend, each with its own line pattern', () => {
    render(<EdgeLegend />);

    const items = within(screen.getByRole('list', { name: 'Line patterns' })).getAllByRole(
      'listitem',
    );
    expect(items.map((item) => item.textContent)).toEqual(['Next step', 'Reads', 'Output']);
    const patterns = items.map((item) => item.querySelector('svg')?.getAttribute('data-pattern'));
    expect(patterns).toEqual(['solid', 'dashed', 'dotted']);
  });

  it('summarises two problems on two steps and names each kind in hidden text', async () => {
    openCanvas({
      steps: CANVAS_STEPS,
      problems: [
        { stepId: 'b', stepOrder: 2, kind: 'UNKNOWN_STEP' },
        { stepId: 'c', stepOrder: 3, kind: 'AMBIGUOUS_NAME' },
      ],
    });

    expect(await screen.findByText('2 problems in 2 steps')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Go to step 2' })).toBeVisible();
    const second = (await findNode(2)).parentElement as HTMLElement;
    const third = (await findNode(3)).parentElement as HTMLElement;
    expect(within(second).getByText('No such step')).toHaveClass('visually-hidden');
    expect(within(third).getByText('More than one step has this name')).toHaveClass(
      'visually-hidden',
    );
    expect(within(second).getByText('1')).toBeVisible();
    expect(await findNode(1)).not.toHaveAccessibleName(/problem/);
  });

  it('empties the summary and announces "No problems" when the last one goes', () => {
    const some = { problems: 1, steps: 1, firstStepId: 'b', firstOrder: 2 };
    const none = { problems: 0, steps: 0, firstStepId: null, firstOrder: null };
    const { rerender } = render(<ProblemSummary summary={some} onGo={() => undefined} />);
    expect(screen.getByText('1 problem in 1 step')).toBeVisible();
    expect(screen.getByRole('status')).toBeEmptyDOMElement();

    rerender(<ProblemSummary summary={none} onGo={() => undefined} />);

    expect(screen.queryByText('1 problem in 1 step')).toBeNull();
    expect(screen.getByRole('status')).toHaveTextContent('No problems');
  });

  it('disables Zoom in at the limit and fits with duration 0 under reduced motion', async () => {
    stubMatchMedia(true);
    const onZoomIn = vi.fn();
    const onFit = vi.fn();
    render(<ZoomControls zoom={MAX_ZOOM} onZoomIn={onZoomIn} onZoomOut={vi.fn()} onFit={onFit} />);
    const user = userEvent.setup();

    const zoomIn = screen.getByRole('button', { name: 'Zoom in' });
    expect(zoomIn).toHaveAttribute('aria-disabled', 'true');
    await user.click(zoomIn);
    expect(onZoomIn).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: 'Fit' }));
    expect(onFit).toHaveBeenCalledWith({ duration: 0 });
  });
});
