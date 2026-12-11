import { fireEvent, screen } from '@testing-library/react';
import type { ReactFlowProps } from '@xyflow/react';
import { renderRoute } from '../../test/fakeApi';
import { stubMatchMedia } from '../../test/matchMedia';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, type BuilderApiOptions } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

/** The props the canvas last passed to React Flow, so a test can drive a drag or a connect directly. */
export const flowSpy: { props: ReactFlowProps | null } = { props: null };

/** React Flow measures nodes through ResizeObserver and element sizes, which jsdom lacks. */
export function stubFlowEnvironment() {
  class Observer {
    constructor(private readonly callback: ResizeObserverCallback) {}
    observe(target: Element) {
      this.callback(
        [{ target, contentRect: { width: 1000, height: 600 } } as ResizeObserverEntry],
        this as unknown as ResizeObserver,
      );
    }
    unobserve = () => undefined;
    disconnect = () => undefined;
  }
  vi.stubGlobal('ResizeObserver', Observer);
  vi.stubGlobal(
    'DOMMatrixReadOnly',
    class {
      m22 = 1;
    },
  );
  vi.spyOn(HTMLElement.prototype, 'offsetWidth', 'get').mockReturnValue(240);
  vi.spyOn(HTMLElement.prototype, 'offsetHeight', 'get').mockReturnValue(88);
  Object.assign(SVGElement.prototype, { getBBox: () => ({ x: 0, y: 0, width: 0, height: 0 }) });
}

/** The three steps most canvas tests start from. */
export const CANVAS_STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B' },
  { id: 'c', type: 'echo', name: 'C' },
];

/**
 * Opens the builder in Canvas view on a wide screen with a stateful stand-in for the API; call
 * `restoreCanvasEnvironment` after each test.
 */
export function openCanvas(options?: BuilderApiOptions, wide = true) {
  stubMatchMedia(wide);
  stubFlowEnvironment();
  const api = stubBuilderApi(options ?? { steps: CANVAS_STEPS });
  const view = renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  return { ...api, ...view };
}

let restoreDialog: (() => void) | null = null;

export function installCanvasEnvironment() {
  restoreDialog = stubModalDialog();
}

export function restoreCanvasEnvironment() {
  restoreDialog?.();
  restoreDialog = null;
  flowSpy.props = null;
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
}

/**
 * The page loads the canvas with `lazy(import(...))`. Pass this to `beforeAll` so the cold import
 * is paid in setup (hookTimeout), not inside the first test of the file. Not for a file that asserts
 * when the chunk is requested (BuilderCanvas.test.tsx).
 */
export const preloadCanvasChunk = async () => {
  await import('./BuilderCanvas');
};

/** The node button of step `order` of `count`; the first wait covers loading the lazy canvas chunk. */
export const findNode = (order: number, count = 3) =>
  screen.findByRole(
    'button',
    { name: new RegExp(`^(Step|Bước) ${order} (of|trên) ${count}`) },
    { timeout: 5000 },
  );

/** React Flow's drag handler reads `event.view`, which user-event's mouse events lack in jsdom. */
export const clickNode = (node: HTMLElement) => fireEvent.click(node);
