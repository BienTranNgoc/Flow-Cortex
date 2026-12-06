import { act, screen, waitFor } from '@testing-library/react';
import type * as XyFlow from '@xyflow/react';
import type { Node, ReactFlowProps } from '@xyflow/react';
import { NODE_PITCH } from '../workflow/runCanvasModel';
import { writes } from './builderTestKit';
import {
  findNode,
  flowSpy,
  installCanvasEnvironment,
  openCanvas,
  preloadCanvasChunk,
  restoreCanvasEnvironment,
} from './canvasTestKit';

// The canvas hands React Flow its handlers; a drag or a handle-to-handle pull cannot be performed in
// jsdom, so the tests call the handlers the way the library would.
vi.mock('@xyflow/react', async (importOriginal) => {
  const actual = await importOriginal<typeof XyFlow>();
  const { createElement } = await import('react');
  const { flowSpy: spy } = await import('./canvasTestKit');
  return {
    ...actual,
    ReactFlow: (props: ReactFlowProps) => {
      spy.props = props;
      return createElement(actual.ReactFlow, props);
    },
  };
});

const connect = (source: string, target: string) =>
  act(() => flowSpy.props?.onConnect?.({ source, target, sourceHandle: null, targetHandle: null }));

const dropAt = (id: string, x: number) =>
  act(() => {
    const node = { id, position: { x, y: 0 }, data: {} } as Node;
    flowSpy.props?.onNodeDragStop?.(new MouseEvent('mouseup'), node, [node]);
  });

describe('canvas edits', () => {
  beforeAll(preloadCanvasChunk);
  beforeEach(installCanvasEnvironment);
  afterEach(restoreCanvasEnvironment);

  it('writes the reference of step 3 when step 1 is connected to it', async () => {
    const { calls } = openCanvas();
    await findNode(3);

    connect('a', 'c');

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({
      method: 'PATCH',
      path: '/api/v1/workflows/w1/steps/c',
      body: { inputRef: '{step:A}' },
    });
    expect(Object.keys(writes(calls)[0]?.body as object)).toEqual(['inputRef']);
    expect(await screen.findByText('Step 3 now reads step 1')).toBeInTheDocument();
    await waitFor(() =>
      expect(document.querySelector('.wb-edge[data-kind="reference"]')).not.toBeNull(),
    );
  });

  it('writes the order when the source step is named with digits only', async () => {
    const { calls } = openCanvas({
      steps: [
        { id: 'a', type: 'echo', name: 'A' },
        { id: 'b', type: 'echo', name: '1' },
        { id: 'c', type: 'echo', name: 'C' },
      ],
    });
    await findNode(3);

    connect('b', 'c');

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]?.body).toEqual({ inputRef: '{step:2}' });
  });

  it('sends nothing for a backwards connection and says why in a live region', async () => {
    const { calls } = openCanvas();
    await findNode(3);

    connect('c', 'a');

    const message = await screen.findByText('A step can only read from an earlier step');
    // An <output> is a live region with the implicit status role.
    expect(message.tagName).toBe('OUTPUT');
    expect(writes(calls)).toHaveLength(0);
  });

  it('sends one PUT when A is dragged past B and none for a drop within half a pitch', async () => {
    const { calls } = openCanvas();
    await findNode(1);

    dropAt('a', NODE_PITCH * 0.4);
    expect(writes(calls)).toHaveLength(0);

    dropAt('a', NODE_PITCH * 1.2);

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toMatchObject({ method: 'PUT', body: { stepIds: ['b', 'a', 'c'] } });
  });
});
