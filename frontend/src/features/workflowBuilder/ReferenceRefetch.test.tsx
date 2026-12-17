import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useQueryClient } from '@tanstack/react-query';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, writes, type BuilderApi, type StepSeed } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS: StepSeed[] = [
  { id: 'a', name: 'A' },
  { id: 'b', name: 'B' },
  { id: 'c', name: 'C', inputRef: '{step:1.title}' },
];

let reload: () => Promise<void> = () => Promise.resolve();

function Probe() {
  const queryClient = useQueryClient();
  reload = () => queryClient.invalidateQueries({ queryKey: ['workflows'] });
  return null;
}

function renderPage() {
  renderRoute(
    '/workflows/:id/edit',
    '/workflows/w1/edit',
    <>
      <Probe />
      <WorkflowBuilderPage />
    </>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('references after a structure change', () => {
  it('shows the stored reference the server rewrote on a reorder and sends none of its own', async () => {
    const holder: { api?: BuilderApi } = {};
    holder.api = stubBuilderApi({
      steps: STEPS,
      override: (call) => {
        if (call.method === 'PUT' && call.path.endsWith('/steps/order') && holder.api) {
          // What the server does: moving A after B renumbers the reference that read A.
          const c = holder.api.state.steps.find((step) => step.id === 'c');
          if (c) c.inputRef = '{step:2.title}';
        }
        return undefined;
      },
    });
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit C' }));
    expect(screen.getByRole('combobox', { name: 'Input reference' })).toHaveValue('{step:1.title}');

    await user.click(await screen.findByRole('button', { name: 'Move down A' }));

    await waitFor(() =>
      expect(screen.getByRole('combobox', { name: 'Input reference' })).toHaveValue(
        '{step:2.title}',
      ),
    );
    const sent = writes(holder.api.calls);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.method).toBe('PUT');
    expect(JSON.stringify(sent[0]?.body)).not.toContain('inputRef');
  });

  it('keeps unsaved reference text and shows a notice when the stored one changes', async () => {
    const api = stubBuilderApi({ steps: STEPS });
    renderPage();
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit C' }));
    const input = screen.getByRole('combobox', { name: 'Input reference' });
    await user.clear(input);
    await user.type(input, 'draft');

    const stored = api.state.steps.find((step) => step.id === 'c');
    if (stored) stored.inputRef = '{step:2.title}';
    await act(() => reload());

    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('{step:2.title}'));
    expect(screen.getByRole('alert')).toHaveTextContent('Changed in another window');
    expect(input).toHaveValue('draft');
  });
});
