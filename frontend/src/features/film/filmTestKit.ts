import type { Film, FilmScene } from '@flow-cortex/api-client';

export const FILM_ID = 'f1';
export const FILM_PATH = `/api/v1/films/${FILM_ID}`;

/** The server sends `null` for every missing value; the generated types only say `undefined`. */
export const NONE = null as never;

export function scene(position: number, over: Partial<FilmScene> = {}): FilmScene {
  return {
    id: `s${position}`,
    position,
    seconds: 6,
    summary: `Mây cầm đèn ra bến ${position}`,
    timeOfDay: 'night',
    placeId: 'p1',
    characterIds: ['c1'],
    picture: {
      state: 'DONE',
      url: `https://files.test/scene-${position}.png?sig=1`,
      failureCode: NONE,
      tries: 1,
      behind: false,
    },
    clip: { state: 'PENDING', url: NONE, failureCode: NONE, tries: 0, behind: false },
    takes: [],
    newLooks: [],
    lineFit: NONE,
    cardTextOpen: false,
    lines: [
      {
        id: `l${position}`,
        speakerId: 'c1',
        voice: 'Trúc Ly',
        words: `Đèn ơi ${position}`,
        durationMs: NONE,
        sound: {
          state: 'DONE',
          url: `https://files.test/line-${position}.mp3?sig=1`,
          tries: 1,
          behind: false,
        },
      },
    ],
    ...over,
  };
}

/** A film waiting at its storyboard with two scenes and a price for the shoot. */
export function film(over: Partial<Film> = {}): Film {
  return {
    id: FILM_ID,
    title: 'Ngọn đèn bến sông',
    status: 'STORYBOARD',
    style: '3d',
    frame: '16:9',
    leftOut: [],
    seconds: 12,
    characters: [
      {
        id: 'c1',
        name: 'Mây',
        picture: { state: 'DONE', url: 'https://files.test/c.png', tries: 1, behind: false },
      },
    ],
    places: [
      {
        id: 'p1',
        name: 'Bến Sậy',
        picture: { state: 'DONE', url: 'https://files.test/p.png', tries: 1, behind: false },
      },
    ],
    scenes: [scene(1), scene(2)],
    progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 0, clipsTotal: 2 },
    failureCode: NONE,
    film: NONE,
    storyboardCredits: NONE,
    shootCredits: 540,
    shootClipCredits: NONE,
    shootFinishCredits: NONE,
    ceilingCredits: NONE,
    spentCredits: 130,
    offers: [{ action: 'SHOOT', credits: 540 }],
    waitingForTurn: false,
    voices: [],
    music: NONE,
    musicUrl: NONE,
    rebuild: NONE,
    choosable: false,
    checkable: 0,
    ...over,
  };
}

/** A finished film whose first line was read again: a rebuild at 150 credits is offered. */
export function changedFilm(over: Partial<Film> = {}): Film {
  const clip = { state: 'DONE', url: NONE, failureCode: NONE, tries: 1, behind: false } as const;
  return film({
    status: 'DONE',
    offers: [{ action: 'REBUILD', credits: 150 }],
    scenes: [redoableScene(1, { clip }), redoableScene(2, { clip })],
    film: {
      playUrl: 'https://files.test/film.mp4?sig=1',
      downloadUrl: 'https://files.test/film.mp4?dl=1',
    },
    rebuild: { credits: 150, after: 4, failureCode: NONE },
    ...over,
  });
}

/** A shot scene with `count` made clips of which `used` is in use; another one costs 270 credits. */
export function shotScene(
  position: number,
  count = 1,
  used = count,
  clip: Partial<FilmScene['clip']> = {},
): FilmScene {
  const url = (number: number) => `https://files.test/scene-${position}-${number}.mp4?sig=1`;
  return scene(position, {
    clip: {
      state: 'DONE',
      url: url(used),
      failureCode: NONE,
      retryCredits: 270,
      tries: count,
      behind: false,
      ...clip,
    },
    takes: Array.from({ length: count }, (_, index) => ({
      id: `t${position}-${index + 1}`,
      number: index + 1,
      url: url(index + 1),
      note: index === 0 ? NONE : `Direction ${index + 1}`,
      inUse: index + 1 === used,
      pictureUrl: `https://files.test/scene-${position}.png?sig=1`,
      change: NONE,
    })),
    preview: NONE,
    changeCredits: 40,
  });
}

/** The first scene shot once, with a change tried on its picture; `over` is of that drawing. */
export function triedScene(over: Partial<FilmScene['picture']> = {}, id: string = 'v1'): FilmScene {
  const made = shotScene(1);
  const making = over.state === 'PENDING' || over.state === 'RUNNING';
  const drawing = {
    state: 'DONE',
    url: id && `https://files.test/scene-1-preview.png?sig=1`,
    failureCode: NONE,
    tries: 2,
    note: 'Đèn đỏ',
    behind: false,
    ...over,
  } as const;
  return {
    ...made,
    picture: { ...made.picture, tries: drawing.tries },
    clip: { ...made.clip, ...(making && { retryCredits: NONE }) },
    changeCredits: making ? NONE : 40,
    preview: { id, drawing },
  };
}

/** A finished film whose scenes can be shot again. */
export function finishedFilm(over: Partial<Film> = {}): Film {
  return film({
    status: 'DONE',
    offers: [],
    scenes: [shotScene(1), shotScene(2)],
    film: {
      playUrl: 'https://files.test/film.mp4?sig=1',
      downloadUrl: 'https://files.test/film.mp4?dl=1',
    },
    progress: { storyboardDone: 6, storyboardTotal: 6, clipsDone: 2, clipsTotal: 2 },
    choosable: true,
    ...over,
  });
}

/** A storyboard whose pictures and lines can each be made again, at 12 and 3 credits. */
export function redoableFilm(over: Partial<Film> = {}): Film {
  return film({
    voices: [
      { id: 'Trúc Ly', gender: 'female' },
      { id: 'Xuân Vĩnh', gender: 'male' },
    ],
    scenes: [redoableScene(1), redoableScene(2)],
    ...over,
  });
}

export function redoableScene(position: number, over: Partial<FilmScene> = {}): FilmScene {
  const made = scene(position);
  return {
    ...made,
    picture: { ...made.picture, retryCredits: 12 },
    lines: made.lines.map((line) => ({ ...line, sound: { ...line.sound, retryCredits: 3 } })),
    ...over,
  };
}

/** A storyboard whose sheet and place can also be changed, each drawing at 12 credits. */
export function castFilm(over: Partial<Film> = {}): Film {
  const made = redoableFilm();
  const priced = (entries: Film['characters']) =>
    entries.map((it) => ({ ...it, picture: { ...it.picture, retryCredits: 12 } }));
  return { ...made, characters: priced(made.characters), places: priced(made.places), ...over };
}

/** A clip that failed and is offered alone at 270 credits. */
export const failedAlone = {
  state: 'FAILED',
  url: NONE,
  failureCode: 'provider_timeout',
  retryCredits: 270,
  tries: 1,
  behind: false,
} as const;

/** A film being shot: scene 1 failed and can be re-shot, scene 2 is still in the making. */
export function shootingWithAFailure(over: Partial<Film> = {}): Film {
  return film({
    status: 'SHOOTING',
    offers: [],
    scenes: [
      scene(1, { clip: failedAlone }),
      scene(2, { clip: { state: 'RUNNING', tries: 1, behind: false } }),
    ],
    ...over,
  });
}
