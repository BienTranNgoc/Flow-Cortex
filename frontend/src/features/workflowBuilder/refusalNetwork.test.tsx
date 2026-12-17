import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, type FakeReply, type RecordedCall } from '../../test/fakeApi';
import { problem, stubBuilderApi } from './builderTestKit';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

const STEPS = [{ id: 'a', type: 'echo', name: 'A' }];

const patches = (calls: RecordedCall[]) => calls.filter((call) => call.method === 'PATCH');

async function typeName(text: string) {
  renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: 'Edit A' }));
  const name = screen.getByRole('textbox', { name: 'Name' });
  await user.clear(name);
  await user.type(name, text);
  return { user, name };
}

const failPatch = (reply: (attempt: number) => FakeReply | 'offline' | undefined) =>
  (() => {
    let attempt = 0;
    return (call: RecordedCall) => {
      if (call.method !== 'PATCH') return undefined;
      attempt += 1;
      const answer = reply(attempt);
      if (answer === 'offline') throw new TypeError('Failed to fetch');
      return answer;
    };
  })();

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('network and session refusals', () => {
  it('keeps the text after an offline save and Retry resends the same body', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: failPatch((attempt) => (attempt === 1 ? 'offline' : undefined)),
    });
    const { user, name } = await typeName('Offline');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    expect(await screen.findByText('Could not reach the server. Your text is kept.')).toBeVisible();
    expect(name).toHaveValue('Offline');
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => expect(patches(calls)).toHaveLength(2));
    expect(patches(calls)[1]?.body).toEqual(patches(calls)[0]?.body);
    expect(patches(calls)[0]?.body).toEqual({ name: 'Offline' });
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Retry' })).toBeNull());
  });

  it('does not retry a 429 and sends nothing after a 401 while the guard stays on', async () => {
    const { calls } = stubBuilderApi({
      steps: STEPS,
      override: failPatch((attempt) => (attempt === 1 ? problem(429) : problem(401))),
    });
    const { user, name } = await typeName('Limited');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    expect(await screen.findByText('Could not reach the server. Your text is kept.')).toBeVisible();
    await new Promise((resolve) => setTimeout(resolve, 150));
    expect(patches(calls)).toHaveLength(1);

    await user.click(screen.getByRole('button', { name: 'Save now' }));
    await waitFor(() => expect(patches(calls)).toHaveLength(2));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save now' })).toBeDisabled());
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    expect(patches(calls)).toHaveLength(2);
    expect(screen.queryByText(/Could not do that/)).toBeNull();
    expect(name).toHaveValue('Limited');
    const leaving = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leaving);
    expect(leaving.defaultPrevented).toBe(true);
  });

  it('switches to the owner-only state on a 403 and keeps the unsaved text, copyable', async () => {
    stubBuilderApi({
      steps: STEPS,
      override: failPatch(() => problem(403, { code: 'workflow.notOwner' })),
    });
    const { user } = await typeName('Mine');
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    expect(await screen.findByText('Only the owner can edit this workflow.')).toBeVisible();
    const block = screen.getByRole('textbox', { name: 'Your unsaved text' });
    expect(block).toHaveAttribute('readonly');
    expect(block).toHaveValue('Name: Mine');
    expect(screen.queryByRole('button', { name: 'Save now' })).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Copy' }));
    expect(await navigator.clipboard.readText()).toBe('Name: Mine');
  });
});
