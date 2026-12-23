import type { ElementType } from 'react';

/** Where a link leads. An app passes its router's link as `as` together with `to`. */
export interface LinkTarget {
  readonly as?: ElementType | undefined;
  readonly href?: string | undefined;
  readonly to?: string | undefined;
}
