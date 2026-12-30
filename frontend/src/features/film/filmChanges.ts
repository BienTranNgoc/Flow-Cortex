import type { Film, FilmEntry, FilmItem, FilmScene } from '@flow-cortex/api-client';
import { drawingOf, isMadeAgain, isMaking, keyItems, shootBegan, showing } from './filmModel';

/** As the server compares two changes: case and outer spacing do not count. */
export const norm = (text: string | null | undefined) => (text ?? '').trim().toLowerCase();

/** The price of drawing all of `items` again, when each of them is offered. */
function sumOf(items: readonly FilmItem[]): number | undefined {
  return items.every((item) => item.retryCredits != null)
    ? items.reduce((sum, item) => sum + (item.retryCredits as number), 0)
    : undefined;
}

/** Another look before the shoot: the sheet and every tried picture that shows it, at one price. */
export function boardLook(film: Film, entry: FilmEntry) {
  const pictures = showing(film, entry.id).map((scene) => scene.picture);
  const tried = pictures.filter((item) => item.tries > 0);
  const reached = [entry.picture, ...tried];
  const making = reached.some((item) => isMadeAgain(film, item));
  return { pictures, tried, making, sum: making ? undefined : sumOf(reached) };
}

/** One change for all scene pictures already tried; `differ` are those it would draw again. */
export function allScenes(film: Film, text: string) {
  const tried = keyItems(film, 'all');
  const making = tried.some((item) => isMadeAgain(film, item));
  // A sheet is offered only before the shoot, which is when the server takes this change too.
  const offered =
    !shootBegan(film) &&
    [...film.characters, ...film.places].some((entry) => entry.picture.retryCredits != null) &&
    tried.some((item) => item.retryCredits != null);
  const differ = norm(text) ? tried.filter((item) => norm(item.allScenes) !== norm(text)) : [];
  const sum = making || differ.length === 0 ? undefined : sumOf(differ);
  return { making, offered, differ, sum };
}

/** Another look in a finished film: the scenes that get a preview, and why it has to wait. */
export function triedLook(film: Film, entry: FilmEntry) {
  const scenes = showing(film, entry.id).filter((scene) => !scene.cardText);
  let busy: string | undefined;
  if (isMaking(entry.picture) || scenes.some((scene) => isMaking(drawingOf(scene)))) {
    busy = 'film.try.lookDrawing';
  } else if (scenes.some((scene) => isMaking(scene.clip))) busy = 'film.try.lookShooting';
  else if (film.status === 'FINISHING') busy = 'film.try.building';
  // The previews these scenes have now make way for the new ones.
  const replaces = scenes.some((scene) => scene.preview?.id);
  return { scenes, busy, replaces };
}

/** Why no change can be tried on a shot scene now. */
export function tryBusy(film: Film, scene: FilmScene): string | undefined {
  if (scene.preview && isMaking(scene.preview.drawing)) return 'film.try.drawing';
  if (isMaking(scene.clip)) return 'film.try.shooting';
  return film.status === 'FINISHING' ? 'film.try.building' : undefined;
}
