import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, type BuilderApi, type StepSeed } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

async function openPanel(stepName: string) {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: `Edit ${stepName}` }));
  return user;
}

const region = () => screen.findByRole('region', { name: 'Problems with this step' });

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('ProblemLines', () => {
  it('opens the picker from an unknown step line', async () => {
    const steps: StepSeed[] = [
      { id: 'a', name: 'Script' },
      { id: 'b', name: 'Voice', inputRef: '{step:9}' },
    ];
    stubBuilderApi({ steps, problems: [{ stepId: 'b', stepOrder: 2, kind: 'UNKNOWN_STEP' }] });
    const user = await openPanel('Voice');

    const problems = within(await region());
    expect(problems.getByText(/No such step/)).toBeVisible();
    expect(problems.getByText(/stored: \{step:9\}/)).toBeVisible();
    await user.click(problems.getByRole('button', { name: 'Pick a step' }));

    expect(screen.getByRole('combobox', { name: 'Input reference' })).toHaveAttribute(
      'aria-expanded',
      'true',
    );
    expect(screen.getByRole('listbox')).toBeVisible();
  });

  it('moves to the first duplicate name for an ambiguous name', async () => {
    const steps: StepSeed[] = [
      { id: 'a', name: 'Clip' },
      { id: 'b', name: 'Clip' },
      { id: 'c', name: 'Mix', inputRef: '{step:Clip}' },
    ];
    stubBuilderApi({ steps, problems: [{ stepId: 'c', stepOrder: 3, kind: 'AMBIGUOUS_NAME' }] });
    const user = await openPanel('Mix');

    await user.click(
      within(await region()).getByRole('button', { name: 'Go to the first duplicate' }),
    );

    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Name' })).toHaveFocus());
    expect(screen.getByRole('heading', { name: /Step 1/ })).toBeVisible();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('Clip');
  });

  it('focuses the reference field for a malformed reference', async () => {
    const steps: StepSeed[] = [
      { id: 'a', name: 'Script' },
      { id: 'b', name: 'Voice', inputRef: '{step:' },
    ];
    stubBuilderApi({ steps, problems: [{ stepId: 'b', stepOrder: 2, kind: 'MALFORMED' }] });
    const user = await openPanel('Voice');

    await user.click(within(await region()).getByRole('button', { name: 'Fix reference' }));

    expect(screen.getByRole('combobox', { name: 'Input reference' })).toHaveFocus();
  });

  it('drops the line once a valid write and the refetch land', async () => {
    const steps: StepSeed[] = [
      { id: 'a', name: 'Script' },
      { id: 'b', name: 'Voice', inputRef: '{step:9}' },
    ];
    // The stub does not judge references, so the write itself models the server's fix.
    const holder: { api?: BuilderApi } = {};
    holder.api = stubBuilderApi({
      steps,
      problems: [{ stepId: 'b', stepOrder: 2, kind: 'UNKNOWN_STEP' }],
      override: (call) => {
        if (call.method === 'PATCH' && holder.api) holder.api.state.problems = [];
        return undefined;
      },
    });
    const user = await openPanel('Voice');
    await region();

    const input = screen.getByRole('combobox', { name: 'Input reference' });
    await user.clear(input);
    await user.type(input, '@');
    await user.keyboard('{ArrowDown}{Enter}');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    await waitFor(() =>
      expect(screen.queryByRole('region', { name: 'Problems with this step' })).toBeNull(),
    );
  });
});
