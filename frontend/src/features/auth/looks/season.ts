import type { ComponentType } from 'react';

export type SeasonLook = 'christmas' | 'tet';

export interface SeasonArt {
  /** Full-bleed banner art, in place of the default banner image. */
  Stage: ComponentType;
  /** Decoration on the card's edge; positioned absolutely, never part of the layout. */
  Edge: ComponentType;
  /** Drawn on the card mascot, in the mascot's own viewBox. */
  Hat: ComponentType;
}

/** `art` is null while the chunk of the look remembered from the last visit is still loading. */
export interface Season {
  look: SeasonLook;
  art: SeasonArt | null;
}

export const seasonLoaders: Record<SeasonLook, () => Promise<SeasonArt>> = {
  christmas: () => import('./christmas'),
  tet: () => import('./tet'),
};
