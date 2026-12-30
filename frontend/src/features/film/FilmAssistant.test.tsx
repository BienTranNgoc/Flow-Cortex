import { setToken, type Film } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent, { type UserEvent } from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { jwt } from '../../test/jwt';
import { stubMatchMedia } from '../../test/matchMedia';
import { FilmPage } from './FilmPage';
import type { Proposal } from './filmProposals';
import { keepFilmTalk, readFilmTalk, type TalkEntry } from './filmTalk';
import {
  castFilm,
  film,
  FILM_ID,
  FILM_PATH,
  finishedFilm,
  redoableFilm,
  redoableScene,
  scene,
  shootingWithAFailure,
  shotScene,
} from './filmTestKit';

const ASK = `POST ${FILM_PATH}/assistant`;
const ABOUT_FILM = 'Asking about the whole film';

const mine = (id: number, text: string): TalkEntry => ({ id, mine: true, text });
const reply = (id: number, text: string, proposals: Proposal[] = []): TalkEntry => ({
  id,
  mine: false,
  text,
  proposals,
  dropped: false,
});
/** A talk in which the assistant proposed this. */
const proposed = (proposal: Proposal, finished = false) => [
  mine(1, 'Đổi nhé'),
  reply(2, 'Được.', [{ ...proposal, finished }]),
];
const answer = (text: string, over: object = {}): FakeReply => ({
  status: 200,
  body: { reply: text, proposals: [], dropped: false, ...over },
});

function open(read: () => Film, routes: Record<string, Handler> = {}) {
  const calls = stubApi({ [`GET ${FILM_PATH}`]: () => ({ status: 200, body: read() }), ...routes });
  const { queryClient, unmount } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
  /** What a later read brings. */
  const show = (next: Film) =>
    act(() => {
      queryClient.setQueryData(['films', FILM_ID], next);
    });
  /** Everything sent that is not a read, as `METHOD path` with its body. */
  const sent = () =>
    calls
      .filter((call) => call.method !== 'GET')
      .map((call) => [`${call.method} ${call.path}`, call.body]);
  return { sent, show, unmount, user: userEvent.setup() };
}

const log = () => screen.findByRole('log', { name: 'Talk with the assistant' });
const field = (name = ABOUT_FILM) => screen.findByRole('textbox', { name });
const squeezed = (element: HTMLElement) => element.textContent?.replace(/\s/g, '');

describe('the film assistant', () => {
  beforeEach(() => {
    stubMatchMedia(true);
  });
  afterEach(() => {
    setToken(null);
    window.localStorage.clear();
    vi.unstubAllGlobals();
  });

  const openCast = async (user: UserEvent, name: string, words: string) => {
    await user.click(screen.getByRole('tab', { name: 'Cast and places' }));
    await user.type(screen.getByRole('textbox', { name }), words);
  };
  const cardFilm = film({
    scenes: [scene(1), scene(2), scene(3, { lines: [], cardText: 'Nửa đêm.', cardTextOpen: true })],
  });
  const lookFilm = finishedFilm({
    characters: [{ ...finishedFilm().characters[0]!, lookCredits: 120 }],
  });

  it.each<{
    name: string;
    shown: Film;
    proposal: Proposal;
    button: RegExp;
    price: string;
    route: string;
    body: object;
    /** Brings the page's own button for the same press on the screen, with a price. */
    find?: (user: UserEvent) => Promise<void>;
  }>([
    {
      name: 'a picture',
      shown: redoableFilm(),
      proposal: { kind: 'PICTURE', id: 's1', words: 'Trời sáng', after: 1 },
      button: /^Draw the picture again scene 1/,
      price: '12 credits',
      route: `POST ${FILM_PATH}/items/s1/redo`,
      body: { kind: 'PICTURE', note: 'Trời sáng', after: 1, credits: 12 },
    },
    {
      name: 'a line',
      shown: redoableFilm(),
      proposal: { kind: 'LINE', id: 'l1', words: 'Đèn à', after: 1 },
      button: /^Save and read again line of Mây, scene 1/,
      price: '3 credits',
      route: `PUT ${FILM_PATH}/lines/l1`,
      body: { words: 'Đèn à', after: 1, credits: 3 },
      find: async (user) =>
        user.click(screen.getByRole('button', { name: /^Edit the words line of Mây, scene 1/ })),
    },
    {
      name: 'a look before the shoot',
      shown: castFilm(),
      proposal: { kind: 'LOOK', id: 'c1', words: 'Áo xanh', after: 1 },
      button: /^Change it in scenes: 2 of Mây/,
      price: '36 credits',
      route: `POST ${FILM_PATH}/looks`,
      body: { subjectId: 'c1', change: 'Áo xanh', after: 1, credits: 36 },
      find: (user) => openCast(user, 'Look of Mây', 'Áo xanh'),
    },
    {
      name: 'a look of a place',
      shown: castFilm(),
      proposal: { kind: 'LOOK', id: 'p1', words: 'Thêm lau', after: 1 },
      button: /^Change it in scenes: 2 of Bến Sậy/,
      price: '36 credits',
      route: `POST ${FILM_PATH}/looks`,
      body: { subjectId: 'p1', change: 'Thêm lau', after: 1, credits: 36 },
      find: (user) => openCast(user, 'Look of Bến Sậy', 'Thêm lau'),
    },
    {
      name: 'a look of a finished film',
      shown: lookFilm,
      proposal: { kind: 'LOOK', id: 'c1', words: 'Áo xanh', after: 1 },
      button: /^Try it in scenes: 2 of Mây/,
      price: '120 credits',
      route: `POST ${FILM_PATH}/looks`,
      body: { subjectId: 'c1', change: 'Áo xanh', after: 1, credits: 120 },
      find: (user) => openCast(user, 'Look of Mây', 'Áo xanh'),
    },
    {
      name: 'one change for all scenes',
      shown: castFilm(),
      proposal: { kind: 'LOOK', id: null, words: 'Màu ấm', after: 2 },
      button: /^Redraw scene pictures: 2/,
      price: '24 credits',
      route: `POST ${FILM_PATH}/looks`,
      body: { change: 'Màu ấm', credits: 24 },
      find: (user) => openCast(user, 'A change for all scenes', 'Màu ấm'),
    },
    {
      name: 'a change of a shot scene',
      shown: finishedFilm(),
      proposal: { kind: 'TRY', id: 's1', words: 'Đèn đỏ', after: 1 },
      button: /^Try it on the picture scene 1/,
      price: '40 credits',
      route: `POST ${FILM_PATH}/scenes/s1/change`,
      body: { change: 'Đèn đỏ', after: 1, credits: 40 },
    },
    {
      name: 'another clip',
      shown: finishedFilm(),
      proposal: { kind: 'CLIP', id: 's1', words: 'Lùi chậm', after: 1 },
      button: /^Shoot one more time scene 1/,
      price: '270 credits',
      route: `POST ${FILM_PATH}/scenes/reshoot`,
      body: { scenes: [{ sceneId: 's1', after: 1, note: 'Lùi chậm' }], credits: 270 },
    },
    {
      name: 'a failed clip of the first shoot',
      shown: shootingWithAFailure(),
      proposal: { kind: 'CLIP', id: 's1', words: null, after: 1 },
      button: /^Shoot scene 1 again/,
      price: '270 credits',
      route: `POST ${FILM_PATH}/scenes/reshoot`,
      body: { scenes: [{ sceneId: 's1', after: 1 }], credits: 270 },
    },
    {
      name: 'the words of a card',
      shown: cardFilm,
      proposal: { kind: 'CARD', id: 's3', words: 'Trời sáng.', after: null },
      button: /^Save the text scene 3/,
      price: 'Free',
      route: `PUT ${FILM_PATH}/scenes/s3/card`,
      body: { text: 'Trời sáng.' },
      find: async (user) => {
        const strip = within(screen.getByRole('list', { name: 'Scenes' }));
        await user.click(strip.getByRole('button', { name: /^Scene 3/ }));
      },
    },
  ])(
    'proposes $name with the label, price and press of the page, and sends nothing before',
    async ({ shown, proposal, button, price, route, body, find }) => {
      keepFilmTalk(null, FILM_ID, proposed(proposal, !!shown.film));
      const { sent, user } = open(() => shown, { [route]: { status: 202, body: shown } });
      const talk = await log();
      const proposedButton = within(talk).getByRole('button', { name: button });
      if (proposal.words) {
        expect(within(talk).getByText(`“${proposal.words}”`)).toBeInTheDocument();
      }

      await find?.(user);
      const own = screen
        .getAllByRole('button', { name: button })
        .filter((it) => !talk.contains(it));
      expect(own).toHaveLength(1);
      expect(proposedButton).toHaveTextContent(price);
      expect(squeezed(proposedButton)).toBe(squeezed(own[0]!));
      expect(sent()).toEqual([]);

      await user.click(proposedButton);

      await waitFor(() => expect(sent()).toEqual([[route, body]]));
    },
  );

  it('keeps the focus on a proposal while it is made and then says that it is done', async () => {
    const pictured = (picture: object) => {
      const made = redoableScene(1);
      const drawn = { ...made.picture, tries: 2, note: 'Trời sáng', ...picture };
      return redoableFilm({ offers: [], scenes: [{ ...made, picture: drawn }, redoableScene(2)] });
    };
    keepFilmTalk(
      null,
      FILM_ID,
      proposed({ kind: 'PICTURE', id: 's1', words: 'Trời sáng', after: 1 }),
    );
    const { sent, show, user } = open(() => redoableFilm(), {
      [`POST ${FILM_PATH}/items/s1/redo`]: {
        status: 202,
        body: pictured({ state: 'RUNNING', retryCredits: null }),
      },
    });
    const talk = await log();
    const button = within(talk).getByRole('button', { name: /^Draw the picture again scene 1/ });
    act(() => button.focus());

    await user.keyboard('{Enter}{Enter}');

    expect(await within(talk).findByRole('button', { name: /^Being made scene 1/ })).toBe(button);
    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(sent()).toHaveLength(1);

    show(pictured({}));

    expect(await within(talk).findByText('Done.')).toBeInTheDocument();
    expect(within(talk).queryByRole('button')).toBeNull();
  });

  it('tells a refused price as the page does and shows the new one', async () => {
    keepFilmTalk(null, FILM_ID, proposed({ kind: 'PICTURE', id: 's1', words: 'Mưa', after: 1 }));
    const { sent, user } = open(() => redoableFilm(), {
      [`POST ${FILM_PATH}/items/s1/redo`]: {
        status: 409,
        body: { status: 409, code: 'FILM_PRICE_CHANGED', credits: 20 },
      },
    });
    const talk = await log();
    const button = within(talk).getByRole('button', { name: /^Draw the picture again scene 1/ });

    await user.click(button);

    expect(await screen.findByRole('alert')).toHaveTextContent(/price changed/i);
    await waitFor(() => expect(button).toHaveTextContent('20 credits'));
    expect(sent()).toHaveLength(1);
  });

  it('warns that a look replaces the previews its scenes have', async () => {
    const [first, second] = lookFilm.scenes;
    const preview = { id: 'v1', drawing: { ...first!.picture, note: 'Đèn đỏ' } };
    const look: Proposal = { kind: 'LOOK', id: 'c1', words: 'Áo xanh', after: 1 };
    keepFilmTalk(null, FILM_ID, proposed(look, true));
    open(() => ({ ...lookFilm, scenes: [{ ...first!, preview }, second!] }));

    expect(
      await within(await log()).findByText('The previews these scenes have now are replaced.'),
    ).toBeInTheDocument();
  });

  it('sends the direction it shows, although another take was chosen since', async () => {
    const shot = (used: number, note: object = {}) =>
      finishedFilm({ scenes: [shotScene(1, 2, used, note), shotScene(2)] });
    const RESHOOT = `POST ${FILM_PATH}/scenes/reshoot`;
    const { sent, show, user } = open(() => shot(2, { note: 'Direction 2' }), {
      [ASK]: answer('Được.', { proposals: [{ kind: 'CLIP', id: 's1', words: null, after: 2 }] }),
      [RESHOOT]: { status: 202, body: shot(1) },
    });
    await user.type(await field(), 'Quay lại{Enter}');
    const talk = await log();
    expect(await within(talk).findByText('“Direction 2”')).toBeInTheDocument();
    expect(within(talk).getByText('Keeps the note in use:')).toBeInTheDocument();

    show(shot(1));
    await user.click(within(talk).getByRole('button', { name: /^Shoot one more time scene 1/ }));

    await waitFor(() => expect(sent()).toHaveLength(2));
    expect(sent()[1]).toEqual([
      RESHOOT,
      { scenes: [{ sceneId: 's1', after: 2, note: 'Direction 2' }], credits: 270 },
    ]);
  });

  it('asks with Enter about the picked scene, keeps the focus and shows plain text', async () => {
    const text = 'See [this](https://files.test) or <a href="https://files.test">that</a>.';
    const { sent, user } = open(() => film(), {
      [ASK]: answer(text, { dropped: true }),
    });
    const strip = within(await screen.findByRole('list', { name: 'Scenes' }));
    await user.click(strip.getByRole('button', { name: /^Scene 2/ }));
    const input = await field('Asking about scene 2');
    await user.type(input, 'Phim dài');
    fireEvent.keyDown(input, { key: 'Enter', isComposing: true });
    await user.keyboard('{Shift>}{Enter}{/Shift}bao lâu?');
    expect(sent()).toEqual([]);

    await user.keyboard('{Enter}');

    const talk = await log();
    expect(await within(talk).findByText(text)).toBeInTheDocument();
    expect(within(talk).queryByRole('link')).toBeNull();
    expect(
      within(talk).getByText('No button could be made for a part of this request.'),
    ).toBeInTheDocument();
    expect(sent()).toEqual([[ASK, { question: 'Phim dài\nbao lâu?', sceneId: 's2', earlier: [] }]]);
    expect(input).toHaveValue('');
    expect(input).toHaveFocus();
  });

  it('sends the last 8 turns, each cut to 300 characters, with nothing but the words', async () => {
    const turns = Array.from({ length: 10 }, (_, index) =>
      index % 2 === 0
        ? mine(index + 1, `turn ${index + 1}`)
        : reply(index + 1, index === 9 ? 'x'.repeat(301) : `turn ${index + 1}`, [
            { kind: 'PICTURE', id: 's1', words: 'Mưa', after: 1 },
          ]),
    );
    keepFilmTalk(null, FILM_ID, turns);
    const { sent, user } = open(() => film(), { [ASK]: answer('Được.') });

    await user.type(await field(), 'Còn gì?{Enter}');

    await waitFor(() => expect(sent()).toHaveLength(1));
    expect(sent()[0]?.[1]).toEqual({
      question: 'Còn gì?',
      earlier: [
        { mine: true, text: 'turn 3' },
        { mine: false, text: 'turn 4' },
        { mine: true, text: 'turn 5' },
        { mine: false, text: 'turn 6' },
        { mine: true, text: 'turn 7' },
        { mine: false, text: 'turn 8' },
        { mine: true, text: 'turn 9' },
        { mine: false, text: 'x'.repeat(300) },
      ],
    });
  });

  it('takes one question at a time and keeps what is typed meanwhile', async () => {
    let give: (reply: FakeReply) => void = () => {};
    const { sent, user } = open(() => film(), {
      [ASK]: () => new Promise<FakeReply>((resolve) => (give = resolve)),
    });
    const input = await field();
    await user.type(input, 'Một{Enter}');
    expect(await screen.findByText('The assistant is answering.')).toBeInTheDocument();

    await user.type(input, 'Hai{Enter}');

    expect(input).toHaveValue('Hai');
    expect(screen.getByRole('button', { name: 'Send' })).toHaveAttribute('aria-disabled', 'true');
    await waitFor(() => expect(sent()).toHaveLength(1));
    give(answer('Xong.'));
    expect(await screen.findByText('Xong.')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);
  });

  it('keeps the words after a failure and asks again only when pressed', async () => {
    let next: FakeReply = {
      status: 503,
      body: { status: 503, code: 'FILM_ASSISTANT_UNAVAILABLE' },
    };
    const { sent, user } = open(() => film(), { [ASK]: () => next });
    await user.type(await field(), 'Sao thế?{Enter}');

    expect(
      await screen.findByText('The assistant could not answer. Your question is kept.'),
    ).toBeInTheDocument();
    expect(screen.getByText('Sao thế?')).toBeInTheDocument();
    expect(sent()).toHaveLength(1);

    next = answer('Đây.');
    await user.click(screen.getByRole('button', { name: 'Ask again' }));

    expect(await screen.findByText('Đây.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Ask again' })).toBeNull();
    expect(await field()).toHaveFocus();
    const question = [ASK, { question: 'Sao thế?', earlier: [] }];
    expect(sent()).toEqual([question, question]);
  });

  it.each([
    ['FILM_ASKS_PER_MINUTE', 20, /reached 20 questions in one minute.* again at \d+:\d\d:07/],
    ['FILM_ASKS_PER_DAY', 100, /reached 100 questions for today.* again from \d+\/\d+\/27, \d+:/],
  ])('says for %s when it opens again', async (code, limit, sentence) => {
    const { user } = open(() => film(), {
      [ASK]: {
        status: 429,
        body: { status: 429, code, limit, reopensAt: '2027-03-15T10:20:07Z' },
      },
    });

    await user.type(await field(), 'Nữa{Enter}');

    expect(await screen.findByText(sentence)).toBeInTheDocument();
    expect(screen.getByText('Nữa')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Ask again' })).toBeInTheDocument();
  });

  it('shows a question interrupted by a reload with a way to ask it again', async () => {
    const first = open(() => film(), { [ASK]: () => new Promise<FakeReply>(() => {}) });
    await first.user.type(await field(), 'Còn đó?{Enter}');
    await waitFor(() => expect(first.sent()).toHaveLength(1));
    first.unmount();

    const { sent } = open(() => film(), { [ASK]: answer('Đây.') });

    const talk = await log();
    expect(within(talk).getByText('Còn đó?')).toBeInTheDocument();
    expect(within(talk).getByText('This question has no answer yet.')).toBeInTheDocument();
    expect(within(talk).getByRole('button', { name: 'Ask again' })).toBeInTheDocument();
    expect(sent()).toEqual([]);
  });

  it('shows no word to another account, nor an answer that comes after the change', async () => {
    let give: (reply: FakeReply) => void = () => {};
    setToken(jwt('a'), true);
    keepFilmTalk('a', FILM_ID, [mine(1, 'Của A'), reply(2, 'Trả lời A')]);
    const { sent, user } = open(() => film(), {
      [ASK]: () => new Promise<FakeReply>((resolve) => (give = resolve)),
    });
    await user.type(await field(), 'Hỏi thêm{Enter}');
    await waitFor(() => expect(sent()).toHaveLength(1));

    act(() => setToken(jwt('b'), true));
    await act(async () => give(answer('Muộn')));

    expect(await screen.findByText(/^Ask about the film, or say/)).toBeInTheDocument();
    for (const text of ['Của A', 'Trả lời A', 'Hỏi thêm', 'Muộn']) {
      expect(screen.queryByText(text)).toBeNull();
    }
    expect(readFilmTalk('b', FILM_ID)).toEqual([]);
  });

  it('says that the film is gone when it was deleted meanwhile', async () => {
    let gone = false;
    stubApi({
      [`GET ${FILM_PATH}`]: () => (gone ? { status: 404 } : { status: 200, body: film() }),
      [ASK]: () => {
        gone = true;
        return { status: 404, body: { status: 404 } };
      },
    });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);

    await userEvent.setup().type(await field(), 'Còn không?{Enter}');

    expect(await screen.findByText('There is no such film.')).toBeInTheDocument();
  });

  it('is not there while the storyboard is being made for the first time', async () => {
    open(() => film({ status: 'DRAFTING', scenes: [], characters: [], places: [], offers: [] }));

    expect(await screen.findByText('Writing the script')).toBeInTheDocument();
    expect(screen.queryByRole('log')).toBeNull();
    expect(screen.queryByRole('textbox')).toBeNull();
  });
});

describe('the place of the film assistant', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('is a tab on a narrow page and a column on a wide one, with the talk kept', async () => {
    const { setMatches } = stubMatchMedia(false);
    keepFilmTalk(null, FILM_ID, [mine(1, 'Phim dài bao lâu?'), reply(2, '12 giây.')]);
    const { user } = open(() => film());
    const first = await screen.findByRole('tab', { name: 'Scene' });
    act(() => first.focus());
    await user.keyboard('{ArrowLeft}');
    expect(screen.getByRole('tab', { name: 'Assistant' })).toHaveFocus();
    await user.type(await field(), 'Còn cảnh');

    act(() => setMatches(true));

    expect(screen.queryByRole('tab', { name: 'Assistant' })).toBeNull();
    expect(screen.getByRole('tab', { name: 'Scene' })).toHaveAttribute('aria-selected', 'true');
    expect(await field()).toHaveValue('Còn cảnh');
    expect(within(await log()).getByText('12 giây.')).toBeInTheDocument();

    act(() => setMatches(false));

    expect(screen.getByRole('tab', { name: 'Assistant' })).toHaveAttribute('aria-selected', 'true');
    expect(await field()).toHaveValue('Còn cảnh');
    expect(screen.getAllByRole('log')).toHaveLength(1);
  });

  it('tells the column where it starts below the header, again when the window changes', async () => {
    stubMatchMedia(true);
    let top = 170;
    const measured = vi
      .spyOn(Element.prototype, 'getBoundingClientRect')
      .mockImplementation(() => ({ top }) as DOMRect);
    open(() => film());
    const work = (await log()).closest<HTMLElement>('.film-work');

    expect(work?.style.getPropertyValue('--film-column-top')).toBe('170px');

    top = 240;
    fireEvent(window, new Event('resize'));

    expect(work?.style.getPropertyValue('--film-column-top')).toBe('240px');
    measured.mockRestore();
  });

  it('reads out a reply, but neither the question nor what becomes of a proposal', async () => {
    stubMatchMedia(true);
    keepFilmTalk(
      null,
      FILM_ID,
      proposed({ kind: 'PICTURE', id: 's1', words: 'Trời sáng', after: 1 }),
    );
    open(() => redoableFilm());

    const talk = within(await log());

    expect(talk.getByText('Được.').closest('[aria-live="off"]')).toBeNull();
    expect(talk.getByText('Đổi nhé').closest('[aria-live="off"]')).not.toBeNull();
    expect(talk.getByText('“Trời sáng”').closest('[aria-live="off"]')).not.toBeNull();
  });
});
