import {
  FilmSceneCheckState,
  type Film,
  type FilmItem,
  type FilmOffer,
  type FilmScene,
  type FilmTake,
} from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { activeLocale } from '../../lib/i18n';
import { stepErrorSentence } from '../workflow/stepErrorMessages';

export const POLL_MS = 4000;

const FILM_CODES: ReadonlySet<string> = new Set([
  'script_rejected',
  'story_refused',
  'writer_busy',
  'writer_unavailable',
  'pictures_gone',
  'insufficient_credits',
  'image_refused',
  'picture_unfit',
  'price_changed',
  'film_deleted',
]);

export function filmItems(film: Film): FilmItem[] {
  return [
    ...[...film.characters, ...film.places].map((entry) => entry.picture),
    ...film.scenes.flatMap((scene) => [
      scene.picture,
      scene.clip,
      ...(scene.preview ? [scene.preview.drawing] : []),
      ...scene.lines.map((line) => line.sound),
    ]),
  ];
}

/** The picture drawn last for a scene: the change being tried on it, or its own picture. */
export function drawingOf(scene: FilmScene): FilmItem {
  return scene.preview?.drawing ?? scene.picture;
}

/**
 * What the check of a clip came to; `undefined` for one never checked. A state of a newer server
 * says nothing this page could tell, so the clip counts as one that could not be checked.
 */
export function checkState(take: FilmTake | undefined): FilmSceneCheckState | undefined {
  const state = take?.check?.state;
  return state && (state in FilmSceneCheckState ? state : 'UNKNOWN');
}

/** The result of the clip in use. */
export function sceneCheck(scene: FilmScene): FilmSceneCheckState | undefined {
  return checkState(scene.takes.find((take) => take.inUse));
}

/** A clip replaced meanwhile is still checked to its end. */
export function isBeingChecked(film: Film): boolean {
  return film.scenes.some((scene) => scene.takes.some((take) => checkState(take) === 'CHECKING'));
}

/** Every 4 s until the film is done or failed with nothing being made, heard or checked. */
export function pollInterval(film: Film): number | false {
  const done = film.status === 'DONE';
  if (!done && film.status !== 'FAILED') return POLL_MS;
  // A rebuild without a price cannot be pressed until a later read brings one.
  if (film.rebuild && film.rebuild.credits == null) return POLL_MS;
  // No item at work: nothing else of the page asks for it.
  if (film.scenes.some((scene) => scene.lines.some((line) => line.check === 'HEARING'))) {
    return POLL_MS;
  }
  if (isBeingChecked(film)) return POLL_MS;
  // An item of a finished film that waits to be made again is on its way as well.
  const making = (item: FilmItem) =>
    item.state === 'RUNNING' || (done && item.tries > 0 && isMaking(item));
  return filmItems(film).some(making) ? POLL_MS : false;
}

/** A card has no clip to make, so the server sends its clip as done from the start. */
export function shootBegan(film: Film): boolean {
  return film.scenes.some(
    (scene) => !scene.cardText && (scene.clip.state !== 'PENDING' || scene.takes.length > 0),
  );
}

/** Nothing was heard of the clip yet, so it waits for its turn or a machine. */
export function clipWaits({ clip }: FilmScene): boolean {
  return clip.state === 'PENDING' || (clip.state === 'RUNNING' && !clip.heardAt);
}

export function isMaking({ state }: FilmItem): boolean {
  return state === 'PENDING' || state === 'RUNNING';
}

/** An item tried before is on its way again; after a stop it only waits for the member. */
export function isMadeAgain(film: Film, item: FilmItem): boolean {
  return item.tries > 0 && isMaking(item) && (item.state === 'RUNNING' || film.offers.length === 0);
}

/** The lines of a character's id, or of the `narrator`. */
export function linesOf(film: Film, who: string) {
  return film.scenes
    .flatMap((scene) => scene.lines)
    .filter((line) => (line.speakerId ?? 'narrator') === who);
}

/** The scenes that show a character or a place. */
export function showing(film: Film, id: string) {
  return film.scenes.filter((scene) => scene.placeId === id || scene.characterIds.includes(id));
}

/**
 * The items a press is judged by: `picture:`, `clip:`, `try:` for a change tried or `apply:` for a
 * clip shot from it with a scene's id, `line:`, `voice:`, `sheet:` or `look:` with a subject's id,
 * or `all` for the scene pictures already tried. The choice of a take, `take:`, is judged by
 * `takeInUse` and the words of a card, `card:`, by `cardTextOf`.
 */
export function keyItems(film: Film, key: string): FilmItem[] {
  const [kind, id = ''] = key.split(':');
  if (kind === 'all') {
    return film.scenes.map((scene) => scene.picture).filter((picture) => picture.tries > 0);
  }
  if (kind === 'sheet' || kind === 'look') {
    const entries = [...film.characters, ...film.places];
    return entries.filter((entry) => entry.id === id).map((entry) => entry.picture);
  }
  if (kind === 'voice') return linesOf(film, id).map((line) => line.sound);
  if (kind === 'line') {
    const lines = film.scenes.flatMap((scene) => scene.lines);
    return lines.filter((line) => line.id === id).map((line) => line.sound);
  }
  const scenes = film.scenes.filter((scene) => scene.id === id);
  if (kind === 'try') return scenes.map(drawingOf);
  return scenes.map((scene) => (kind === 'clip' || kind === 'apply' ? scene.clip : scene.picture));
}

export function takeInUse(film: Film, sceneId: string): string | undefined {
  return film.scenes.find((scene) => scene.id === sceneId)?.takes.find((take) => take.inUse)?.id;
}

export function cardTextOf(film: Film, sceneId: string): string | null | undefined {
  return film.scenes.find((scene) => scene.id === sceneId)?.cardText;
}

/** The first card whose typed words, kept under `card:` and its id, the server does not have yet. */
export function unsavedCard(film: Film, typed: Readonly<Record<string, string>>) {
  return film.scenes.find((scene) => {
    const text = typed[`card:${scene.id}`];
    return scene.cardTextOpen && text !== undefined && plainText(text) !== scene.cardText;
  });
}

/** What was typed as the server keeps it when it takes it whole: composed accents, single spaces. */
export function plainText(typed: string): string {
  return typed.normalize('NFC').replace(/\s+/g, ' ').trim();
}

/** The items a finished press is announced by: a look is done once its pictures are drawn too. */
export function newsItems(film: Film, key: string): FilmItem[] {
  const [kind, id = ''] = key.split(':');
  if (kind !== 'look') return keyItems(film, key);
  return [...keyItems(film, key), ...showing(film, id).map(drawingOf)];
}

function boardItems(film: Film): FilmItem[] {
  return [
    ...[...film.characters, ...film.places].map((entry) => entry.picture),
    ...film.scenes.flatMap((scene) => [scene.picture, ...scene.lines.map((line) => line.sound)]),
  ];
}

/** A storyboard item of a partly shot film is made again: the shoot waits for it. */
export function shotChanging(film: Film): boolean {
  if (film.status !== 'STORYBOARD' || film.offers.length > 0 || !shootBegan(film)) return false;
  return boardItems(film).some((item) => item.tries > 0 && isMaking(item));
}

/** Something of a storyboard is made again, so the shoot is not offered until it is finished. */
export function redoing(film: Film): boolean {
  if (film.status !== 'STORYBOARD' && film.status !== 'DRAFTING') return false;
  if (film.offers.length > 0 || film.scenes.length === 0 || shootBegan(film)) return false;
  return boardItems(film).some(isMaking);
}

interface Standing {
  readonly status: Film['status'];
  readonly progress: { readonly clipsDone: number; readonly clipsTotal: number };
}

export function statusText(film: Standing, t: TFunction): string {
  const { clipsDone, clipsTotal } = film.progress;
  return film.status === 'STORYBOARD' && clipsDone > 0
    ? t('film.status.partShot', { done: clipsDone, total: clipsTotal })
    : t(`film.status.${film.status}`);
}

export function offerLabel(film: Film, offer: FilmOffer, t: TFunction): string {
  if (offer.action === 'REBUILD') return t('film.action.rebuild');
  if (offer.action === 'STORYBOARD') return t('film.action.storyboard');
  if (offer.action === 'SHOOT') return t('film.action.shoot', { seconds: film.seconds });
  if (film.scenes.length === 0) return t('film.action.rewrite');
  if (film.scenes.every((scene) => scene.clip.state === 'DONE'))
    return t('film.action.resumeFinish');
  return t(shootBegan(film) ? 'film.action.resumeShoot' : 'film.action.resume');
}

/** The member's sentence for a failure code; an unknown one also names the code. */
export function failureText(code: string | null | undefined, t: TFunction): string {
  if (code && FILM_CODES.has(code)) return t(`film.failure.${code}`);
  const sentence = stepErrorSentence(code ?? undefined, undefined, true, t, activeLocale());
  return code ? t('film.failure.code', { sentence, code }) : sentence;
}

/** Codes whose usual sentence says that the film stopped, which a failed redo does not do. */
const REDO_REASON: Readonly<Record<string, string>> = {
  price_changed: 'film.redo.priceChanged',
  picture_unfit: 'film.redo.pictureUnfit',
};

/** As `failureText`, for something made again whose earlier one stays. */
export function redoFailureText(code: string, t: TFunction): string {
  const own = REDO_REASON[code];
  return own ? t(own) : failureText(code, t);
}

/** Why the last rebuild stopped; nothing while the next one runs. */
export function rebuildFailure(film: Film, t: TFunction): string | undefined {
  const code = film.status === 'DONE' ? film.rebuild?.failureCode : undefined;
  return code ? `${t('film.rebuild.failed')} ${redoFailureText(code, t)}` : undefined;
}

// shortcut: the view names no language, so it is read from the letters; use the field once there is one.
const VIETNAMESE = /[ăâđêôơưĂÂĐÊÔƠƯ\u1EA0-\u1EF9]/;

/** The language of the film's own words. */
export function filmLang(film: Film): 'vi' | 'en' {
  const words = [film.title ?? '', ...film.scenes.map((scene) => scene.summary)].join(' ');
  return VIETNAMESE.test(words.normalize('NFC')) ? 'vi' : 'en';
}

export function speakerName(film: Film, speakerId: string | null | undefined): string | undefined {
  return film.characters.find((character) => character.id === speakerId)?.name;
}

/** A clip the credits did not reach is waiting, not failed. */
export function clipFailed({ clip }: FilmScene): boolean {
  return clip.state === 'FAILED' && clip.failureCode !== 'insufficient_credits';
}

export function sceneFailed(scene: FilmScene): boolean {
  return (
    clipFailed(scene) ||
    [scene.picture, ...scene.lines.map((line) => line.sound)].some(
      (item) => item.state === 'FAILED',
    )
  );
}

/** The scene a resting film opens on: the first failed one, or `null`. */
export function failedScene(film: Film): number | null {
  if (film.status !== 'STORYBOARD' && film.status !== 'FAILED') return null;
  const index = film.scenes.findIndex(sceneFailed);
  return index < 0 ? null : index;
}

const LINE_LEAD_SECONDS = 0.25;
const LINE_GAP_SECONDS = 0.2;
const LINE_TAIL_SECONDS = 0.4;
const SILENT_LINE_SECONDS = 1.5;
const CHARACTERS_READ_A_SECOND = 14;

/**
 * When each line of a scene starts on the storyboard and how long it lasts, and how long the scene
 * lasts there: longer than planned when its lines need it. A line without a sound is shown for as
 * long as it takes to read.
 */
export function boardTimes(scene: FilmScene) {
  const lengths = scene.lines.map((line) =>
    line.durationMs
      ? line.durationMs / 1000
      : Math.max(SILENT_LINE_SECONDS, line.words.length / CHARACTERS_READ_A_SECOND),
  );
  let next = LINE_LEAD_SECONDS;
  const starts = lengths.map((length) => {
    const start = next;
    next += length + LINE_GAP_SECONDS;
    return start;
  });
  const end = next - LINE_GAP_SECONDS + LINE_TAIL_SECONDS;
  return { seconds: Math.max(scene.seconds, end), starts, lengths };
}

/** The scene at `time` seconds of `scenes` played in a row, its start and the time within it. */
export function sceneAt<Scene extends { readonly seconds: number }>(
  scenes: readonly Scene[],
  time: number,
) {
  let start = 0;
  for (const [index, scene] of scenes.entries()) {
    if (time < start + scene.seconds || index === scenes.length - 1) {
      return { scene, start, into: time - start };
    }
    start += scene.seconds;
  }
  return undefined;
}

type TimedScene = Pick<FilmScene, 'id'> & ReturnType<typeof boardTimes>;

/** A line that its own sound puts at its start must not fall just before it. */
const ROUNDING_SECONDS = 0.001;

/** The last line of the scene that has begun `into` it, by index; -1 before the first one. */
export function lineAt(scene: TimedScene, into: number): number {
  return scene.starts.filter((from) => into + ROUNDING_SECONDS >= from).length - 1;
}

/** Where the moment `time` of the board `before` lies on the board `after`: in the same line. */
export function samePlace(
  before: readonly TimedScene[],
  after: readonly TimedScene[],
  time: number,
): number {
  const was = sceneAt(before, time);
  const index = after.findIndex((scene) => scene.id === was?.scene.id);
  const scene = after[index];
  if (!was || !scene) return 0;
  const start = after.slice(0, index).reduce((sum, { seconds }) => sum + seconds, 0);
  if (was.into + ROUNDING_SECONDS >= was.scene.seconds) return start + scene.seconds;
  const line = lineAt(was.scene, was.into);
  const moved = (scene.starts[line] ?? 0) - (was.scene.starts[line] ?? 0);
  return start + Math.min(was.into + moved, scene.starts[line + 1] ?? scene.seconds);
}

export function clock(seconds: number): string {
  const whole = Math.floor(seconds);
  return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`;
}
