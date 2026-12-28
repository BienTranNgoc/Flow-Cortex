import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { stubApi, type FakeReply, type RecordedCall } from '../../../test/fakeApi';
import { chatKeys } from '../useConversations';
import { scriptMessage } from './scriptFixtures';
import { readScriptCard, type ScriptCardModel } from './scriptModel';
import { useScriptSave } from './useScriptSave';

const SAVE = 'PUT /api/v1/chat/conversations/c1/cards/m1/script';

function cardOf(change: object = {}): ScriptCardModel {
  const card = readScriptCard(scriptMessage(change).payload);
  if (card === null) throw new Error('fixture must read');
  return card;
}

/** The server's answer to a save: the card with the sent fields and the next revision. */
function saved(calls: RecordedCall[]): FakeReply {
  const body = calls.at(-1)?.body as { revision: number };
  return { status: 200, body: scriptMessage({ ...body, revision: body.revision + 1 }) };
}

function renderSave() {
  const queryClient = new QueryClient();
  const hook = renderHook((card: ScriptCardModel) => useScriptSave('c1', 'm1', card), {
    initialProps: cardOf(),
    wrapper: ({ children }: { children: ReactNode }) => (
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    ),
  });
  return { ...hook, queryClient };
}

const rename = (result: ReturnType<typeof renderSave>['result'], title: string) =>
  act(() => result.current.edit((draft) => ({ ...draft, title })));
const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

describe('useScriptSave', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('saves once, 800 ms after the last change', async () => {
    const calls = stubApi({ [SAVE]: () => saved(calls) });
    const { result } = renderSave();

    rename(result, 'A');
    await wait(600);
    rename(result, 'AB');
    await wait(600);
    expect(calls).toHaveLength(0);

    await wait(300);
    await waitFor(() => expect(result.current.status).toBe('saved'));
    expect(calls).toHaveLength(1);
    expect(calls[0]?.body).toMatchObject({ revision: 0, title: 'AB' });
  });

  it('keeps one request in flight and sends the rest after it with the new revision', async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => (release = resolve));
    let requests = 0;
    const calls = stubApi({
      [SAVE]: async () => {
        const reply = saved(calls);
        if (requests++ === 0) await gate;
        return reply;
      },
    });
    const { result } = renderSave();

    rename(result, 'A');
    await wait(900);
    rename(result, 'AB');
    await wait(900);
    expect(calls).toHaveLength(1);

    release();
    await waitFor(() => expect(calls).toHaveLength(2));
    await waitFor(() => expect(result.current.status).toBe('saved'));
    expect(calls[1]?.body).toMatchObject({ revision: 1, title: 'AB' });
  });

  it('keeps the draft when saving fails and sends it again on retry', async () => {
    let fail = true;
    const calls = stubApi({ [SAVE]: () => (fail ? { status: 500, body: {} } : saved(calls)) });
    const { result } = renderSave();

    rename(result, 'Kept');
    await wait(900);
    await waitFor(() => expect(result.current.status).toBe('failed'));
    expect(result.current.draft.title).toBe('Kept');

    fail = false;
    await act(async () => {
      await result.current.flush();
    });
    expect(result.current.status).toBe('saved');
    expect(calls).toHaveLength(2);
    expect(calls[1]?.body).toMatchObject({ title: 'Kept' });
  });

  it('shows the stored card when the save is refused because it changed elsewhere', async () => {
    const calls = stubApi({
      [SAVE]: { status: 409, body: { status: 409, code: 'chat-card-changed' } },
    });
    const { result, queryClient } = renderSave();
    queryClient.setQueryData(chatKeys.messages('c1'), [
      scriptMessage({ revision: 5, title: 'Elsewhere' }),
    ]);

    rename(result, 'Mine');
    await wait(900);

    await waitFor(() => expect(result.current.draft.title).toBe('Elsewhere'));
    expect(result.current.status).toBe('conflict');
    expect(calls).toHaveLength(1);
  });

  it('saves at once when the card goes away', async () => {
    const calls = stubApi({ [SAVE]: () => saved(calls) });
    const { result, unmount } = renderSave();

    rename(result, 'Leaving');
    unmount();

    expect(calls).toHaveLength(1);
    expect(calls[0]?.body).toMatchObject({ title: 'Leaving' });
  });

  it('saves at once when the page is hidden', async () => {
    const calls = stubApi({ [SAVE]: () => saved(calls) });
    const { result } = renderSave();

    rename(result, 'Hidden');
    await act(async () => {
      window.dispatchEvent(new Event('pagehide'));
    });

    expect(calls).toHaveLength(1);
  });

  it('never lets a thread read again replace unsaved edits, and follows it once saved', async () => {
    const calls = stubApi({ [SAVE]: () => saved(calls) });
    const { result, rerender } = renderSave();

    rename(result, 'Mine');
    rerender(cardOf({ revision: 4, title: 'Theirs' }));
    expect(result.current.draft.title).toBe('Mine');

    await wait(900);
    await waitFor(() => expect(result.current.status).toBe('saved'));
    rerender(cardOf({ revision: 9, title: 'Later' }));
    expect(result.current.draft.title).toBe('Later');
  });
});
