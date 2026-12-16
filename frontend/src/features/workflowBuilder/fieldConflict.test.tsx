import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

/** Opens step A and types "C" into its name while another window renames A to "B". */
async function typeThenMoveElsewhere() {
  const api = stubBuilderApi({ steps: [{ id: 'a', type: 'echo', name: 'A' }] });
  const { queryClient } = renderRoute(
    '/workflows/:id/edit',
    '/workflows/w1/edit',
    <WorkflowBuilderPage />,
  );
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: 'Edit A' }));
  const name = screen.getByRole('textbox', { name: 'Name' });
  await user.clear(name);
  await user.type(name, 'C');
  return { api, queryClient, user, name };
}

const refetch = async (
  queryClient: Awaited<ReturnType<typeof typeThenMoveElsewhere>>['queryClient'],
) =>
  act(async () => {
    await queryClient.invalidateQueries();
  });

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('same field changed elsewhere', () => {
  it('pauses saving and offers both choices when the stored value moved', async () => {
    const { api, queryClient, name } = await typeThenMoveElsewhere();

    (api.state.steps[0] as { name: string }).name = 'B';
    await refetch(queryClient);

    expect(await screen.findByText('Changed in another window to:')).toBeInTheDocument();
    expect(screen.getByText('B', { selector: '.wb-conflict__value' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Keep mine' })).toBeVisible();
    expect(screen.getByRole('button', { name: 'Use theirs' })).toBeVisible();
    expect(screen.getByRole('button', { name: 'Save now' })).toBeDisabled();
    expect(name).toHaveValue('C');
    expect(writes(api.calls)).toHaveLength(0);
  });

  it('sends the typed name when the owner keeps hers', async () => {
    const { api, queryClient, user } = await typeThenMoveElsewhere();
    (api.state.steps[0] as { name: string }).name = 'B';
    await refetch(queryClient);

    await user.click(await screen.findByRole('button', { name: 'Keep mine' }));

    await waitFor(() => expect(writes(api.calls)).toHaveLength(1));
    expect(writes(api.calls)[0]).toMatchObject({ method: 'PATCH', body: { name: 'C' } });
  });

  it('shows their value and sends nothing when the owner uses theirs', async () => {
    const { api, queryClient, user, name } = await typeThenMoveElsewhere();
    (api.state.steps[0] as { name: string }).name = 'B';
    await refetch(queryClient);

    await user.click(await screen.findByRole('button', { name: 'Use theirs' }));

    await waitFor(() => expect(name).toHaveValue('B'));
    expect(screen.queryByRole('button', { name: 'Keep mine' })).toBeNull();
    expect(writes(api.calls)).toHaveLength(0);
  });

  it('says the step was deleted, keeps the text read-only and moves focus to the notice', async () => {
    const { api, user, name } = await typeThenMoveElsewhere();
    api.state.steps.splice(0, 1);

    await user.click(screen.getByRole('button', { name: 'Save now' }));

    const notice = await screen.findByRole('alert');
    expect(notice).toHaveTextContent('This step was deleted in another window.');
    await waitFor(() => expect(notice.closest('[tabindex="-1"]')).toHaveFocus());
    expect(name).toHaveValue('C');
    expect(name).toHaveAttribute('readonly');
    expect(screen.getByRole('button', { name: 'Save now' })).toBeDisabled();
  });
});
