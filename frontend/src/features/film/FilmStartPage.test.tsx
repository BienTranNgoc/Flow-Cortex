import { screen, waitFor } from '@testing-library/react';

import userEvent from '@testing-library/user-event';
import { Route, useLocation } from 'react-router-dom';
import i18n from '../../lib/i18n';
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
    // An English page is English throughout, its labels too.
    expect(document.body.innerHTML).not.toMatch(/[\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u1EF9]/);
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('opens empty with 3D, 16:9 and the button off', () => {
      open();

      expect(screen.getByRole('textbox', { name: 'Câu chuyện' })).toHaveValue('');
      expect(screen.getByRole('button', { name: 'Phong cách: Hoạt hình 3D' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: 'Khung hình: Ngang 16:9' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /^Làm bảng phân cảnh/ })).toHaveAttribute(
        'aria-disabled',
        'true',
      );
    });
  });

  describe('with values handed over', () => {
    function Entry() {
      return <p data-testid="entry">{JSON.stringify(useLocation().state)}</p>;
    }
    function handed(state: unknown) {
      stubApi({ 'GET /api/v1/films/estimate': ESTIMATE });
      renderRoute(
        '/films',
        { pathname: '/films', state },
        <>
          <FilmStartPage />
          <Entry />
        </>,
      );
    }

    it.each([
      ['unknown values', { story: 'A train', style: 'oil', frame: '4:3' }, 'A train'],
      ['values of another shape', { story: 'A train', style: 7, frame: null }, 'A train'],
      ['a story of another shape', { story: 5 }, ''],
      ['no object at all', 'A train', ''],
    ])('ignores %s', (_, state, text) => {
      handed(state);

      expect(story()).toHaveValue(text);
      expect(styleButton()).toHaveAccessibleName('Style: 3D animation');
      expect(frameButton()).toHaveAccessibleName('Frame: Landscape 16:9');
    });

    it('keeps the values that fit beside a story of another shape', () => {
      handed({ story: 5, style: 'folk', frame: '9:16' });

      expect(story()).toHaveValue('');
      expect(styleButton()).toHaveAccessibleName('Style: Folk print');
      expect(frameButton()).toHaveAccessibleName('Frame: Portrait 9:16');
    });

    it('takes them off the address, so that a reload opens an empty form', async () => {
      handed({ story: 'A train', style: 'folk', frame: '9:16' });

      await waitFor(() => expect(screen.getByTestId('entry')).toHaveTextContent('null'));
      expect(story()).toHaveValue('A train');
      expect(styleButton()).toHaveAccessibleName('Style: Folk print');
    });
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
    // Every field that is sent, and no other.
    expect(posts(calls)).toStrictEqual([
      {
        requestKey: expect.any(String),
        story: 'Một ngọn đèn',
        style: '3d',
        frame: '16:9',
        pictures: [],
        characters: [],
        realPeople: null,
        note: null,
        wishedSecondsMin: null,
        wishedSecondsMax: null,
        ceilingCredits: 300,
      },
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

    // `findByRole` also fails on a second message.
    expect(await screen.findByRole('alert')).toHaveTextContent(/never makes two films/);
    expect(posts(calls)).toHaveLength(2);
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
  });

  it.each([
    ['closed', 503, 'Film studio is not open for this account.'],
    ['too long', 422, 'The story is too long.'],
  ])('says %s in the words of the server and sends once', async (_, status, detail) => {
    const { calls } = await press({ [`POST ${FILMS}`]: { status, body: { status, detail } } });

    expect((await screen.findByRole('alert')).textContent).toBe(detail);
    expect(posts(calls)).toHaveLength(1);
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

  const styleButton = () => screen.getByRole('button', { name: /^Style: / });
  const frameButton = () => screen.getByRole('button', { name: /^Frame: / });
  const tile = (name: RegExp) => screen.getByRole('radio', { name });

  async function pickUpright(user: ReturnType<typeof userEvent.setup>) {
    await user.click(frameButton());
    await user.click(tile(/Portrait 9:16/));
  }

  it('shows four style tiles, two of them marked beta, and arrow keys move between them', async () => {
    const { user } = open();

    await user.click(styleButton());
    expect(screen.getAllByRole('radio')).toHaveLength(4);
    expect(tile(/3D animation/)).toHaveFocus();
    expect(tile(/3D animation/)).toBeChecked();
    expect(tile(/Folk print/)).toHaveAccessibleName(/^Folk print\s*Beta$/);
    expect(tile(/Live action/)).toHaveAccessibleName(/^Live action\s*Beta$/);
    await user.keyboard('{ArrowRight}');
    expect(tile(/2D illustration/)).toHaveFocus();
    await user.keyboard('{ArrowLeft}{ArrowLeft}');
    expect(tile(/Live action/)).toHaveFocus();
    await user.keyboard('{Enter}');

    expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument();
    expect(styleButton()).toHaveAccessibleName('Style: Live action');
    expect(styleButton()).toHaveTextContent('Live action');
    expect(styleButton()).toHaveFocus();
  });

  it('closes the tiles with Escape and keeps the choice', async () => {
    const { user } = open();

    await user.click(frameButton());
    await user.keyboard('{ArrowRight}{Escape}');

    expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument();
    expect(frameButton()).toHaveAccessibleName('Frame: Landscape 16:9');
    expect(frameButton()).toHaveFocus();
  });

  it('sends the chosen style and frame', async () => {
    const { calls, user } = open({ [`POST ${FILMS}`]: CREATED });
    await user.type(story(), 'Một ngọn đèn');
    await user.click(styleButton());
    await user.click(tile(/2D illustration/));
    await pickUpright(user);

    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(posts(calls)).toEqual([expect.objectContaining({ style: '2d', frame: '9:16' })]);
  });

  it('sends the folk style by its name in the recipe', async () => {
    const { calls, user } = open({ [`POST ${FILMS}`]: CREATED });
    await user.type(story(), 'Một ngọn đèn');
    await user.click(styleButton());
    await user.click(tile(/Folk print/));

    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(posts(calls)).toEqual([expect.objectContaining({ style: 'folk' })]);
  });

  it('sends another frame with a new key after a refused press', async () => {
    const refused = { status: 422, body: { status: 422, detail: 'No.' } };
    const { calls, user } = await press({ [`POST ${FILMS}`]: replies(refused, CREATED) });
    await screen.findByRole('alert');

    await pickUpright(user);
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, second] = posts(calls);
    expect(second?.frame).toBe('9:16');
    expect(second?.requestKey).not.toBe(first?.requestKey);
  });

  it('asks for the first film before it sends another frame after a lost answer', async () => {
    const refused = { status: 422, body: { status: 422, detail: 'No.' } };
    const { calls, user } = await press({
      [`POST ${FILMS}`]: replies(LOST, LOST, refused, CREATED),
    });
    await screen.findByRole('alert');

    await pickUpright(user);
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, , third, fourth] = posts(calls);
    expect(third).toEqual(first);
    expect(fourth?.frame).toBe('9:16');
    expect(fourth?.requestKey).not.toBe(first?.requestKey);
  });

  it('keeps asking for the first film while the server is away after a lost answer', async () => {
    const away = { status: 503, body: { status: 503 } };
    const { calls, user } = await press({
      [`POST ${FILMS}`]: replies(LOST, away, away, CREATED),
    });
    await screen.findByRole('alert');

    await pickUpright(user);
    await user.click(start());
    await waitFor(() => expect(posts(calls)).toHaveLength(3));
    await screen.findByRole('alert');
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const keys = posts(calls).map((body) => body.requestKey);
    expect(keys).toHaveLength(4);
    expect(new Set(keys).size).toBe(1);
  });

  it('closes the style tiles on Escape from the button too', async () => {
    const { user } = open();
    const button = screen.getByRole('button', { name: /^Style/ });
    await user.click(button);
    await user.tab({ shift: true });
    expect(button).toHaveFocus();

    await user.keyboard('{Escape}');

    expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument();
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
