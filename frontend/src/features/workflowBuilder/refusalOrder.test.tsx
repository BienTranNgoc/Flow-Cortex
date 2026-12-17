import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ApiError } from '@flow-cortex/api-client';
import type { ProblemDetail } from '@flow-cortex/api-client';
import { renderRoute } from '../../test/fakeApi';
import { problem, stubBuilderApi } from './builderTestKit';
import { StepPanel } from './StepPanel';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'B', inputRef: '{step:1}' },
  { id: 'c', type: 'echo', name: 'C' },
];

const order = () =>
  within(screen.getByRole('list'))
    .getAllByRole('listitem')
    .map((row) => row.querySelector('.wb-step__name')?.textContent);

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('order and reference refusals', () => {
  it('keeps the typed reference, names the reason at its field and calls the picker hook', async () => {
    const refused = new ApiError(422, {
      status: 422,
      code: 'WORKFLOW_STEP_REFERENCE_INVALID',
      errors: { inputRef: 'No such step' },
    } as unknown as ProblemDetail);
    const openPicker = vi.fn();
    // The panel reads the step types, so it needs a query client and the stub that serves them.
    stubBuilderApi({ steps: STEPS });
    render(
      <QueryClientProvider client={new QueryClient()}>
        <StepPanel
          step={{ id: 'b', type: 'echo', mode: 'inline', name: 'B', inputRef: '{step:1}' }}
          order={2}
          onSave={() => Promise.reject(refused)}
          onClose={vi.fn()}
          onDuplicate={vi.fn()}
          onSelectStep={vi.fn()}
          onReload={vi.fn()}
          onForbidden={vi.fn()}
          readersOf={() => Promise.resolve([])}
          onReferenceRefused={openPicker}
        />
      </QueryClientProvider>,
    );
    const user = userEvent.setup();
    const field = screen.getByRole('combobox', { name: 'Input reference' });

    await user.clear(field);
    await user.type(field, '{{step:9}');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    await waitFor(() =>
      expect(field).toHaveAccessibleDescription(
        'This reference does not point to an earlier step. Pick one with @. No such step',
      ),
    );
    expect(field).toHaveValue('{step:9}');
    expect(openPicker).toHaveBeenCalledTimes(1);
  });

  it('returns the list to A, B, C and names step 1 when a move would put a reader ahead', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'PUT'
          ? problem(422, {
              code: 'WORKFLOW_STEP_ORDER_INVALID',
              errors: { 'steps[0].inputRef': 'reads a later step' },
            })
          : undefined,
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Move up B' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This order would make step 1 read a step that comes after it.',
    );
    expect(order()).toEqual(['A', 'B', 'C']);
  });

  it('names two steps in one alert', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: (call) =>
        call.method === 'PUT'
          ? problem(422, {
              code: 'WORKFLOW_STEP_ORDER_INVALID',
              errors: {
                'steps[0].inputRef': 'reads a later step',
                'steps[2].inputRef': 'reads a later step',
              },
            })
          : undefined,
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Move up C' }));

    const alert = await screen.findByRole('alert');
    expect(screen.getAllByRole('alert')).toHaveLength(1);
    expect(alert).toHaveTextContent('step 1 read a step that comes after it');
    expect(alert).toHaveTextContent('step 3 read a step that comes after it');
  });
});
