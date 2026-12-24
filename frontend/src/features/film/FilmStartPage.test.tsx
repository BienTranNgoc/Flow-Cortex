import { screen, waitFor } from '@testing-library/react';

import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmStartPage } from './FilmStartPage';

const FILMS = '/api/v1/films';
const ESTIMATE = {
  status: 200,
  body: { expectedCredits: 130, highestCredits: 300, shootSecondCredits: 9 },
};
const CREATED = { status: 201, body: { id: 'f1' } };

function open(routes: Record<string, Handler> = {}, url = '/films') {
  const calls = stubApi({ 'GET /api/v1/films/estimate': ESTIMATE, ...routes });
  renderRoute(
    '/films',
    url,
    <FilmStartPage />,
    <Route path="/films/:id" element={<p>film page</p>} />,
  );
  return { calls, user: userEvent.setup() };
}

const story = () => screen.getByRole('textbox', { name: 'Story' });
const start = () => screen.getByRole('button', { name: /Make the storyboard/ });
const posts = (calls: { method: string; body: unknown }[]) =>
  calls
    .filter((call) => call.method === 'POST')
    .map((call) => call.body as Record<string, unknown>);

describe('FilmStartPage', () => {
  it('keeps the button off while the story is empty and sends nothing', async () => {
    const { calls, user } = open();

    await waitFor(() => expect(start()).toHaveTextContent('130'));
    expect(start()).toHaveAttribute('aria-disabled', 'true');
    await user.click(start());

    expect(posts(calls)).toEqual([]);
    expect(screen.getByText(/sent to a hosted model provider/)).toBeInTheDocument();
  });

  it('shows no price for an estimate that is null and can still start', async () => {
    const { calls, user } = open({
      'GET /api/v1/films/estimate': {
        status: 200,
        body: { expectedCredits: null, highestCredits: null, shootSecondCredits: null },
      },
      [`POST ${FILMS}`]: CREATED,
    });
    await user.type(story(), 'Một ngọn đèn');

    expect(start()).not.toHaveTextContent(/credits/);
    expect(screen.queryByText(/costs about/)).not.toBeInTheDocument();
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(posts(calls)).toEqual([expect.objectContaining({ ceilingCredits: null })]);
  });

  it('fills the story from an example', async () => {
    const { user } = open();

    await user.click(screen.getByRole('button', { name: /The lamp at the landing/ }));

    expect((story() as HTMLTextAreaElement).value).toContain('river');
  });

  it('cuts a story from the page address at 4,000 characters', () => {
    open({}, `/films?story=${'a'.repeat(4100)}`);

    expect((story() as HTMLTextAreaElement).value).toHaveLength(4000);
  });

  it('says how much to cut from a story that is too long', async () => {
    const { calls, user } = open();
    await user.click(story());
    await user.paste('a'.repeat(50_000));

    await user.click(start());

    expect(screen.getByRole('alert')).toHaveTextContent(/Cut \d/);
    expect(posts(calls)).toEqual([]);
  });

  it('starts one film on a double press and opens it', async () => {
    let answer: (reply: typeof CREATED) => void = () => {};
    const { calls, user } = open({
      [`POST ${FILMS}`]: () => new Promise((resolve) => (answer = resolve)),
    });
    await user.type(story(), 'Một ngọn đèn');
    await waitFor(() => expect(start()).toHaveTextContent('130'));

    await user.click(start());
    await user.click(start());
    answer(CREATED);

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(posts(calls)).toEqual([
      expect.objectContaining({
        story: 'Một ngọn đèn',
        style: '3d',
        frame: '16:9',
        ceilingCredits: 300,
      }),
    ]);
  });

  /** Answers the presses in turn; the last answer stays. */
  const replies =
    (...queue: { status: number; body?: unknown }[]) =>
    () =>
      (queue.length > 1 ? queue.shift() : queue[0]) as { status: number; body?: unknown };
  const LOST = { status: 502 };

  async function press(routes: Record<string, Handler>) {
    const opened = open(routes);
    await opened.user.type(story(), 'Một ngọn đèn');
    await opened.user.click(start());
    return opened;
  }

  it('sends a press with a lost answer once more by itself', async () => {
    const { calls } = await press({ [`POST ${FILMS}`]: replies(LOST, CREATED) });

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, second] = posts(calls);
    expect(second).toEqual(first);
  });

  it('says so when the second try is lost too', async () => {
    const { calls } = await press({ [`POST ${FILMS}`]: LOST });

    expect(await screen.findByRole('alert')).toHaveTextContent(/never makes two films/);
    expect(posts(calls)).toHaveLength(2);
  });

  it('opens the first film when the story was edited after a lost answer', async () => {
    const { calls, user } = await press({ [`POST ${FILMS}`]: replies(LOST, LOST, CREATED) });
    await screen.findByRole('alert');

    await user.type(story(), ' nhỏ');
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, , third] = posts(calls);
    expect(third).toEqual(first);
    expect(posts(calls)).toHaveLength(3);
  });

  it('sends the edited story with a new key when the first one was refused', async () => {
    const refused = { status: 422, body: { status: 422, detail: 'No.' } };
    const { calls, user } = await press({
      [`POST ${FILMS}`]: replies(LOST, LOST, refused, CREATED),
    });
    await screen.findByRole('alert');

    await user.type(story(), ' nhỏ');
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const last = posts(calls)[3];
    expect(last?.story).toBe('Một ngọn đèn nhỏ');
    expect(last?.requestKey).not.toBe(posts(calls)[0]?.requestKey);
  });

  it('shows the credit message with its way to add credits', async () => {
    const { user } = open({
      [`POST ${FILMS}`]: {
        status: 402,
        body: { code: 'INSUFFICIENT_CREDITS', balance: 10, required: 130, shortfall: 120 },
      },
    });
    await user.type(story(), 'Một ngọn đèn');

    await user.click(start());

    expect(await screen.findByRole('alert')).toHaveTextContent('120');
    expect(screen.getByRole('link', { name: 'Add credits' })).toHaveAttribute(
      'href',
      '/billing/topup',
    );
  });
});
