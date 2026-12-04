import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { stubBuilderApi, writes } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [
  { id: 'a', type: 'echo', name: 'A' },
  { id: 'b', type: 'echo', name: 'Greet', inputRef: '{step:1}', config: { text: 'hi' } },
  { id: 'c', type: 'echo', name: 'C' },
];

describe('duplicate a step', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  function open(steps = STEPS) {
    const api = stubBuilderApi({ steps });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    return { ...api, user: userEvent.setup() };
  }

  it('posts a copy named "(copy)" right after the source, keeping type, reference and settings', async () => {
    const { calls, user } = open();

    await user.click(await screen.findByRole('button', { name: 'Duplicate Greet' }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    expect(writes(calls)[0]).toEqual({
      method: 'POST',
      path: '/api/v1/workflows/w1/steps',
      body: {
        type: 'echo',
        name: 'Greet (copy)',
        position: 3,
        inputRef: '{step:1}',
        config: { text: 'hi' },
      },
    });
    expect(await screen.findByRole('button', { name: 'Edit Greet (copy)' })).toBeInTheDocument();
  });

  it('cuts a 255-character name so the copy still fits, and undo deletes the copy', async () => {
    const long = 'x'.repeat(255);
    const { calls, user } = open([{ id: 'a', type: 'echo', name: long }]);

    await user.click(await screen.findByRole('button', { name: `Duplicate ${long}` }));

    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    const name = (writes(calls)[0]?.body as { name: string }).name;
    expect(name).toHaveLength(255);
    expect(name.endsWith(' (copy)')).toBe(true);

    await user.click(await screen.findByRole('button', { name: 'Undo' }));
    await waitFor(() => expect(writes(calls).at(-1)?.method).toBe('DELETE'));
  });

  it('duplicates the selected step on D and ignores D typed in the name field', async () => {
    const { calls, user } = open();

    await user.click(await screen.findByRole('button', { name: 'Edit C' }));
    await user.type(await screen.findByRole('textbox', { name: 'Name' }), 'd');
    expect(writes(calls).filter((call) => call.method === 'POST')).toHaveLength(0);

    act(() => screen.getByRole('button', { name: 'Edit C' }).focus());
    await user.keyboard('d');

    await waitFor(() =>
      expect(writes(calls).filter((call) => call.method === 'POST')).toHaveLength(1),
    );
    expect(writes(calls).find((call) => call.method === 'POST')?.body).toMatchObject({
      position: 4,
    });
  });
});
