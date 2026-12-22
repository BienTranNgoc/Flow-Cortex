import type { WorkflowGraphResponse } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import { NODE_PITCH } from '../workflow/runCanvasModel';
import { EDGE_STYLES, canvasModel, nodeLabel } from './builderCanvasModel';

const t = i18n.t.bind(i18n);

const graph: WorkflowGraphResponse = {
  workflowId: 'w1',
  nodes: [
    {
      id: 'a',
      stepOrder: 1,
      name: 'Script',
      type: 'generate_script',
      mode: 'remote',
      readsRunInput: true,
    },
    { id: 'b', stepOrder: 2, type: 'echo', mode: 'inline', readsRunInput: false },
    {
      id: 'c',
      stepOrder: 3,
      name: 'Greet',
      type: 'translate',
      mode: 'inline',
      readsRunInput: false,
    },
  ],
  edges: [
    { fromStepId: 'a', toStepId: 'b', kind: 'previous' },
    { fromStepId: 'b', toStepId: 'c', kind: 'previous' },
    { fromStepId: 'a', toStepId: 'c', kind: 'reference' },
  ],
  problems: [
    { stepId: 'c', stepOrder: 3, kind: 'NOT_EARLIER' },
    { stepId: 'c', stepOrder: 3, kind: 'UNKNOWN_STEP' },
  ],
};

describe('builderCanvasModel', () => {
  it('places three steps at x offsets of one pitch each on a single row', () => {
    const { steps } = canvasModel(graph);

    expect(steps.map((step) => step.position)).toEqual([
      { x: 0, y: 0 },
      { x: NODE_PITCH, y: 0 },
      { x: 2 * NODE_PITCH, y: 0 },
    ]);
  });

  it('keeps every edge kind with its own line pattern and label', () => {
    const { links } = canvasModel(graph);

    expect(links.map((link) => [link.kind, link.style.pattern, link.style.label])).toEqual([
      ['previous', 'solid', null],
      ['previous', 'solid', null],
      ['reference', 'dashed', 'reference'],
    ]);
    expect(new Set(Object.values(EDGE_STYLES).map((style) => style.pattern)).size).toBe(3);
    expect(links[2]?.span).toBe(2);
  });

  it('counts the problems of each node and of the whole graph', () => {
    const { steps, summary } = canvasModel(graph);

    expect(steps.map((step) => step.problems.length)).toEqual([0, 0, 2]);
    expect(summary).toMatchObject({ problems: 2, steps: 1, firstStepId: 'c', firstOrder: 3 });
  });

  it('lays out a reorder in flight and ignores an order that does not name the same steps', () => {
    expect(canvasModel(graph, ['b', 'a', 'c']).steps.map((step) => step.id)).toEqual([
      'b',
      'a',
      'c',
    ]);
    expect(canvasModel(graph, ['b', 'a']).steps.map((step) => step.id)).toEqual(['a', 'b', 'c']);
  });

  it('reads a plain node as its name, type and the previous step', () => {
    const label = nodeLabel({ ...graph.nodes![2]!, name: 'Greet' }, 5, null, [], t);

    expect(label).toBe('Step 3 of 5: Greet, Translate, reads the previous step');
  });

  it('says a step with no edge, no problem and no run input reads the data store', () => {
    const { steps } = canvasModel({ ...graph, edges: [], problems: [] });

    expect(canvasModel(graph).steps.some((step) => step.readsData)).toBe(false);
    expect(steps[2]?.readsData).toBe(true);
    expect(nodeLabel(steps[2]!.node, 3, null, [], t, true)).toMatch(/, reads the data store$/);
  });

  it('ends the label with the problem count and what is wrong', () => {
    const label = nodeLabel(graph.nodes![2]!, 3, null, ['NOT_EARLIER'], t);

    expect(label).toMatch(/, 1 problem: reads a step that is not before it$/);
  });

  it('uses the type label in place of the name of an unnamed step', () => {
    const label = nodeLabel(graph.nodes![1]!, 3, null, [], t);

    expect(label).toBe('Step 2 of 3: Echo, reads the previous step');
  });

  it('names the step a reference reads and marks a remote node', () => {
    const label = nodeLabel({ ...graph.nodes![0]!, stepOrder: 2 }, 3, 1, [], t);

    expect(label).toBe('Step 2 of 3: Script, Generate script, remote, reads from step 1');
  });
});
