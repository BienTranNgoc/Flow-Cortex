import type { Film, FilmItem } from '@flow-cortex/api-client';
import {
  castFilm,
  film,
  finishedFilm,
  NONE,
  redoableFilm,
  redoableScene,
  scene,
  shotScene,
  triedScene,
} from './filmTestKit';
import { pressOf, proposalNow as judged, seenProposal, type Proposal } from './filmProposals';

const WORDS = 'Áo mưa xanh';
const base = scene(1).picture;

/** Unless it says otherwise, a proposal was made in the stage the film is in. */
const proposalNow = (shown: Film, proposal: Proposal) =>
  judged(shown, { finished: !!shown.film, ...proposal });

/** The item of a proposal, the words it has and the price of its press, if any. */
type Make = (item: Partial<FilmItem>, words: string, price?: number) => Film;

const kinds: readonly (readonly [Proposal, Make, number])[] = [
  [
    { kind: 'PICTURE', id: 's1', words: WORDS, after: 1 },
    (item, note, price = NONE) =>
      redoableFilm({
        offers: [],
        scenes: [redoableScene(1, { picture: { ...base, note, retryCredits: price, ...item } })],
      }),
    12,
  ],
  [
    { kind: 'LINE', id: 'l1', words: WORDS, after: 1 },
    (item, words, price = NONE) => {
      const made = scene(1);
      const lines = made.lines.map((line) => ({
        ...line,
        words,
        sound: { ...line.sound, retryCredits: price, ...item },
      }));
      return redoableFilm({ offers: [], scenes: [{ ...made, lines }] });
    },
    12,
  ],
  [
    { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 },
    (item, note, price = NONE) =>
      castFilm({
        offers: [],
        characters: [
          { id: 'c1', name: 'Mây', picture: { ...base, note, retryCredits: price, ...item } },
        ],
      }),
    // With the pictures of both scenes.
    36,
  ],
  [
    { kind: 'TRY', id: 's1', words: WORDS, after: 1 },
    (item, note, price = NONE) =>
      finishedFilm({
        scenes: [
          {
            ...shotScene(1),
            changeCredits: price,
            preview: { id: 'v1', drawing: { ...base, note, ...item } },
          },
        ],
      }),
    12,
  ],
  [
    { kind: 'CLIP', id: 's1', words: WORDS, after: 1 },
    (item, note, price = NONE) => {
      const shot = shotScene(1, 1, 1, { note, retryCredits: price, ...item });
      return finishedFilm({ scenes: [{ ...shot, takes: [{ ...shot.takes[0]!, note }] }] });
    },
    12,
  ],
];

describe.each(
  kinds.map(([proposal, make, asked]) => ({ kind: proposal.kind, proposal, make, asked })),
)('a proposal $kind', ({ proposal, make, asked }) => {
  it.each<[string, Film, string, number | undefined]>([
    ['the same tries and a price', make({}, 'Áo cũ', 12), 'ready', asked],
    ['the same tries and no price', make({}, 'Áo cũ'), 'closed', undefined],
    ['its words being made', make({ state: 'RUNNING', tries: 2 }, WORDS), 'making', undefined],
    ['its words waiting to be made', make({ state: 'PENDING' }, WORDS), 'making', undefined],
    ['its words made, and a price', make({ tries: 2 }, WORDS, 12), 'done', undefined],
    ['other words made, and a price', make({ tries: 2 }, 'Áo đỏ', 12), 'changed', undefined],
    ['other words being made', make({ state: 'RUNNING', tries: 2 }, 'Áo đỏ'), 'changed', undefined],
    [
      'its words failed',
      make({ tries: 2, failureCode: 'image_refused' }, WORDS, 12),
      'changed',
      undefined,
    ],
  ])('with %s', (_, shown, state, price) => {
    expect(proposalNow(shown, proposal)).toMatchObject({ state, price });
  });
});

describe('a proposal and what surrounds it', () => {
  it('is being made while a scene picture of its look still is', () => {
    const looked = castFilm({
      offers: [],
      characters: [{ id: 'c1', name: 'Mây', picture: { ...base, note: WORDS, tries: 2 } }],
      scenes: [
        redoableScene(1, { picture: { ...base, state: 'RUNNING', tries: 2 } }),
        redoableScene(2),
      ],
    });

    const now = proposalNow(looked, { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 });

    expect(now?.state).toBe('making');
  });

  it('is neither made nor done while the film stopped before it', () => {
    const stopped = film({
      status: 'FAILED',
      offers: [{ action: 'RESUME', credits: 540 }],
      scenes: [scene(1, { picture: { ...base, state: 'PENDING', note: WORDS, tries: 1 } })],
    });

    const now = proposalNow(stopped, { kind: 'PICTURE', id: 's1', words: WORDS, after: 1 });

    expect(now?.state).toBe('closed');
  });

  it('waits like the button of the page while the film is put together', () => {
    const building = finishedFilm({ status: 'FINISHING' });
    const withLook = { ...building.characters[0]!, lookCredits: 36 };

    expect(proposalNow(building, { kind: 'TRY', id: 's1', words: WORDS, after: 1 })).toMatchObject({
      state: 'closed',
      price: undefined,
    });
    expect(
      proposalNow(
        { ...building, characters: [withLook] },
        { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 },
      ),
    ).toMatchObject({ state: 'closed', price: undefined });
  });

  it('says that a look replaces the previews its scenes have', () => {
    const look: Proposal = { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 };
    const entry = { ...finishedFilm().characters[0]!, lookCredits: 36 };
    const tried = finishedFilm({ characters: [entry], scenes: [triedScene(), shotScene(2)] });

    expect(proposalNow(tried, look)).toMatchObject({ state: 'ready', price: 36, replaces: true });
    expect(proposalNow(finishedFilm({ characters: [entry] }), look)).toMatchObject({
      state: 'ready',
      replaces: false,
    });
  });

  it('without words keeps the note it saw, and is done only once made again with it', () => {
    const drawn = (note: string, tries: number) =>
      redoableFilm({
        scenes: [redoableScene(1, { picture: { ...base, note, tries, retryCredits: 12 } })],
      });
    const before = drawn('Đèn đỏ', 1);
    const again = seenProposal(before, before, {
      kind: 'PICTURE',
      id: 's1',
      words: null,
      after: 1,
    });

    expect(again).toMatchObject({ words: 'Đèn đỏ', kept: true, finished: false });
    expect(judged(before, again)).toMatchObject({ state: 'ready', price: 12 });
    expect(judged(drawn('Đèn đỏ', 2), again)?.state).toBe('done');
    expect(judged(drawn('Trời mưa', 2), again)?.state).toBe('changed');
  });

  it('without words is not done by a change tried on the finished film', () => {
    const board = redoableFilm();
    const again = seenProposal(board, board, { kind: 'PICTURE', id: 's1', after: 1 });
    const tried = finishedFilm({ scenes: [triedScene(), shotScene(2)] });

    expect(judged(tried, again)?.state).toBe('changed');
  });

  it('keeps no note the page did not see', () => {
    const newer = redoableFilm({
      scenes: [redoableScene(1, { picture: { ...base, note: 'Trời mưa', tries: 2 } })],
    });
    const again: Proposal = { kind: 'PICTURE', id: 's1', words: null, after: 1 };

    expect(seenProposal(redoableFilm(), newer, again).words).toBe('');
    expect(judged(newer, seenProposal(newer, newer, again))).toBeUndefined();
  });

  it('for another clip sends the direction it saw, not one of a take chosen later', () => {
    const shot = (used: number, note?: string) =>
      finishedFilm({ scenes: [shotScene(1, 2, used, note ? { note } : {})] });
    const before = shot(2, 'Direction 2');
    const again = seenProposal(before, before, { kind: 'CLIP', id: 's1', words: null, after: 2 });
    const chosen = shot(1);

    expect(judged(chosen, again)).toMatchObject({ state: 'ready', price: 270 });
    expect(pressOf(again, 270)).toMatchObject({ after: 2, note: 'Direction 2' });

    const other = shotScene(1, 3, 1);
    expect(judged(finishedFilm({ scenes: [other] }), again)?.state).toBe('changed');
  });

  it('of a look changes with the stage of the film', () => {
    const look: Proposal = { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 };
    const entry = { ...finishedFilm().characters[0]!, lookCredits: 36 };
    const finished = finishedFilm({ characters: [entry] });
    const seen = seenProposal(castFilm(), castFilm(), look);

    expect(judged(finished, seen)).toMatchObject({ state: 'changed', price: undefined });
    expect(judged(finished, seenProposal(finished, finished, look))?.state).toBe('ready');
  });

  it('of a look stays done while a scene is drawn for something else', () => {
    const look: Proposal = { kind: 'LOOK', id: 'c1', words: WORDS, after: 1 };
    const entry = { ...finishedFilm().characters[0]!, lookCredits: 36 };
    const picture = { ...entry.picture, note: WORDS, tries: 2 };
    const drawn = (over: Partial<FilmItem>, failedChange?: string) => {
      const tried = triedScene(over);
      const preview = { ...tried.preview!, ...(failedChange && { failedChange }) };
      return finishedFilm({
        characters: [{ ...entry, picture }],
        scenes: [{ ...tried, preview }],
      });
    };
    const failed = { failureCode: 'image_refused', note: WORDS };

    expect(proposalNow(drawn({ state: 'RUNNING', note: 'Đèn đỏ' }), look)?.state).toBe('done');
    expect(proposalNow(drawn(failed, 'Đèn đỏ'), look)?.state).toBe('done');
    expect(proposalNow(drawn({ state: 'RUNNING', note: WORDS }), look)?.state).toBe('making');
    expect(proposalNow(drawn({ ...failed, note: 'Cũ' }, WORDS), look)?.state).toBe('changed');
  });

  it('of all scene pictures is not offered again after another change took its place', () => {
    const drawn = (allScenes: string, tries: number) =>
      castFilm({
        scenes: [1, 2].map((n) =>
          redoableScene(n, { picture: { ...base, retryCredits: 12, allScenes, tries } }),
        ),
      });
    const before = drawn('', 1);
    const warm = seenProposal(before, before, { kind: 'LOOK', id: null, words: 'Màu ấm' });

    expect(judged(before, warm)).toMatchObject({ state: 'ready', price: 24 });
    expect(judged(drawn('Màu ấm', 2), warm)?.state).toBe('done');
    expect(judged(drawn('Màu lạnh', 3), warm)).toMatchObject({
      state: 'changed',
      price: undefined,
    });
    expect(pressOf(warm, 24)).toEqual({ action: 'LOOK', change: 'Màu ấm', credits: 24 });
  });

  it('kept by an older page cannot be judged', () => {
    expect(judged(redoableFilm(), { kind: 'PICTURE', id: 's1', after: 1 })).toBeUndefined();
  });

  it('of all scene pictures follows the pictures that lack the change', () => {
    const all: Proposal = { kind: 'LOOK', words: 'Màu ấm', after: 2 };
    const picture = (allScenes: string, over: Partial<FilmItem> = {}) => ({
      ...base,
      retryCredits: 12,
      allScenes,
      ...over,
    });
    const pictures = (first: FilmItem, second: FilmItem) =>
      castFilm({
        offers: [],
        scenes: [redoableScene(1, { picture: first }), redoableScene(2, { picture: second })],
      });
    const warm = picture('màu ấm');

    expect(proposalNow(pictures(warm, picture('')), all)).toMatchObject({
      state: 'ready',
      price: 12,
      count: 1,
    });
    expect(proposalNow(pictures(warm, picture('Màu ấm', { state: 'RUNNING' })), all)?.state).toBe(
      'making',
    );
    expect(proposalNow(pictures(warm, warm), all)?.state).toBe('done');
    expect(
      proposalNow(pictures(warm, picture('Màu ấm', { state: 'FAILED', url: NONE })), all)?.state,
    ).toBe('changed');
    expect(proposalNow(redoableFilm(), all)?.state).toBe('closed');
  });

  it('of a card is judged by the text of the card, and is free', () => {
    const card: Proposal = { kind: 'CARD', id: 's1', words: 'Nửa đêm.' };
    const shown = (cardText: string, cardTextOpen: boolean) =>
      film({ scenes: [scene(1, { cardText, cardTextOpen })] });

    expect(proposalNow(shown('Trời sáng.', true), card)).toMatchObject({
      state: 'ready',
      price: 0,
    });
    expect(proposalNow(shown('Nửa đêm.', true), card)?.state).toBe('done');
    expect(proposalNow(shown('Trời sáng.', false), card)?.state).toBe('closed');
  });

  it('is nothing for an item the film does not have', () => {
    expect(proposalNow(film(), { kind: 'PICTURE', id: 's9', after: 1 })).toBeUndefined();
    expect(proposalNow(film(), { kind: 'LINE', id: 'l9', after: 1 })).toBeUndefined();
  });
});
