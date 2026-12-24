/** The three scenes of a product film, in the order they are shown and joined. */
export const FILM_SCENES = [
  {
    id: 'pv-scene-1',
    labelKey: 'workflow.adVideo.film.scene1',
    placeholderKey: 'workflow.adVideo.film.scene1Placeholder',
  },
  {
    id: 'pv-scene-2',
    labelKey: 'workflow.adVideo.film.scene2',
    placeholderKey: 'workflow.adVideo.film.scene2Placeholder',
  },
  {
    id: 'pv-scene-3',
    labelKey: 'workflow.adVideo.film.scene3',
    placeholderKey: 'workflow.adVideo.film.scene3Placeholder',
  },
] as const;

export const FILM_SCENE_MIN_LENGTH = 10;
export const FILM_SCENE_MAX_LENGTH = 500;

export type FilmSceneProblem = 'missing' | 'short';

/** What stops this scene text from being sent, or null when it can be sent. */
export function filmSceneProblem(text: string | undefined): FilmSceneProblem | null {
  const length = (text ?? '').trim().length;
  if (length === 0) return 'missing';
  return length < FILM_SCENE_MIN_LENGTH ? 'short' : null;
}
