import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { ThreadPane } from './ThreadPane';

const THREAD = '/api/v1/chat/conversations/c1/messages';
const USER = {
  id: 'u1',
  seq: 1,
  role: 'user',
  kind: 'text',
  body: 'Old words',
  status: 'done',
  payload: { attachments: [{ uploadId: 'up1', fileName: 'a.png' }] },
};
const ANSWER = { id: 'a1', seq: 2, role: 'assistant', kind: 'text', body: 'Answer', status: 'done' };

function renderThread(routes: Record<string, Handler>, chatEnabled = true) {
  const calls = stubApi(routes);
  renderRoute('/chat/:id', '/chat/c1', <ThreadPane conversationId="c1" chatEnabled={chatEnabled} />);
  return calls;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('rating an answer', () => {
  it('saves a thumb, takes a reason, and removes both when the thumb is pressed again', async () => {
    let feedback: unknown = null;
    const calls = renderThread({
      [`GET ${THREAD}`]: () => ({ status: 200, body: [USER, { ...ANSWER, feedback }] }),
      [`PUT ${THREAD}/a1/feedback`]: () => {
        const { verdict, reason = null } = calls.at(-1)?.body as { verdict: string; reason?: string };
        feedback = { verdict, reason };
        return { status: 200, body: feedback };
      },
      [`DELETE ${THREAD}/a1/feedback`]: () => {
        feedback = null;
        return { status: 204 };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Bad answer' }));
    const reason = await screen.findByRole('textbox', { name: /What went wrong/ });
    expect(screen.getByRole('button', { name: 'Bad answer' })).toHaveAttribute('aria-pressed', 'true');

    await userEvent.type(reason, ' Wrong price ');
    await userEvent.click(screen.getByRole('button', { name: 'Save reason' }));
    expect(await screen.findByRole('button', { name: 'Edit reason' })).toBeInTheDocument();
    expect(feedback).toEqual({ verdict: 'down', reason: 'Wrong price' });

    await userEvent.click(screen.getByRole('button', { name: 'Bad answer' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Bad answer' })).toHaveAttribute('aria-pressed', 'false'),
    );
    expect(screen.queryByRole('button', { name: 'Edit reason' })).not.toBeInTheDocument();
  });

  it('starts with an empty reason when the member switches to the other thumb', async () => {
    let feedback: unknown = { verdict: 'down', reason: 'Wrong price' };
    const calls = renderThread({
      [`GET ${THREAD}`]: () => ({ status: 200, body: [USER, { ...ANSWER, feedback }] }),
      [`PUT ${THREAD}/a1/feedback`]: () => {
        const { verdict, reason = null } = calls.at(-1)?.body as { verdict: string; reason?: string };
        feedback = { verdict, reason };
        return { status: 200, body: feedback };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Good answer' }));

    expect(await screen.findByRole('textbox', { name: /What was good/ })).toHaveValue('');
  });

  it('refuses a reason past the limit and shows why a rating failed', async () => {
    renderThread({
      [`GET ${THREAD}`]: {
        status: 200,
        body: [USER, { ...ANSWER, feedback: { verdict: 'up', reason: 'x'.repeat(500) } }],
      },
      [`PUT ${THREAD}/a1/feedback`]: { status: 409, body: { status: 409, detail: 'Not rateable now.' } },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Edit reason' }));
    await userEvent.type(screen.getByRole('textbox', { name: /What was good/ }), 'y');
    expect(screen.getByRole('button', { name: 'Save reason' })).toBeDisabled();
    expect(screen.getByText('A reason can have at most 500 characters.')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Bad answer' }));
    expect(await screen.findByText('Not rateable now.')).toBeInTheDocument();
  });

  it('offers no rating on a member message, a failed answer or one still being written', async () => {
    renderThread({
      [`GET ${THREAD}`]: {
        status: 200,
        body: [
          USER,
          { ...ANSWER, status: 'failed', body: 'Part' },
          { ...ANSWER, id: 'a2', seq: 3, status: 'streaming', body: 'Writing this' },
        ],
      },
    });

    await screen.findByText('Writing this');
    expect(screen.queryByRole('button', { name: 'Good answer' })).not.toBeInTheDocument();
  });
});

describe('editing a sent message', () => {
  it('sends the new text with the same images and shows the thread that replaced it', async () => {
    let rows: unknown[] = [USER, ANSWER];
    const calls = renderThread({
      [`GET ${THREAD}`]: () => ({ status: 200, body: rows }),
      [`POST ${THREAD}/u1/edit`]: () => {
        rows = [
          { ...USER, id: 'u2', seq: 3, body: 'New words' },
          { ...ANSWER, id: 'a2', seq: 4, body: 'New answer' },
        ];
        return { status: 202, body: { userMessage: rows[0], assistantMessageId: 'a2' } };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Edit message' }));
    const input = screen.getByRole('textbox', { name: 'Edit your message' });
    expect(input).toHaveFocus();
    await userEvent.clear(input);
    await userEvent.type(input, 'New words{Enter}');

    expect(await screen.findByText('New answer')).toBeInTheDocument();
    expect(screen.queryByText('Old words')).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Edit your message' })).not.toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/edit'))?.body).toEqual({
      text: 'New words',
      attachments: [{ uploadId: 'up1', fileName: 'a.png' }],
    });
  });

  it('keeps the text when refused, and Escape returns to the message and its button', async () => {
    renderThread({
      [`GET ${THREAD}`]: { status: 200, body: [USER, ANSWER] },
      [`POST ${THREAD}/u1/edit`]: { status: 409, body: { status: 409, detail: 'No longer editable.' } },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Edit message' }));
    const input = screen.getByRole('textbox', { name: 'Edit your message' });
    await userEvent.type(input, ' more{Enter}');
    expect(await screen.findByText('No longer editable.')).toBeInTheDocument();
    expect(input).toHaveValue('Old words more');

    await userEvent.type(input, '{Escape}');
    expect(screen.getByText('Old words')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Edit message' })).toHaveFocus();
  });

  it('offers no edit while an answer streams', async () => {
    renderThread({
      [`GET ${THREAD}`]: { status: 200, body: [USER, { ...ANSWER, status: 'streaming' }] },
    });
    await screen.findByText('Old words');
    expect(screen.queryByRole('button', { name: 'Edit message' })).not.toBeInTheDocument();
  });

  it('offers no edit while chat is off', async () => {
    renderThread({ [`GET ${THREAD}`]: { status: 200, body: [USER, ANSWER] } }, false);
    await screen.findByText('Old words');
    expect(screen.queryByRole('button', { name: 'Edit message' })).not.toBeInTheDocument();
  });
});
