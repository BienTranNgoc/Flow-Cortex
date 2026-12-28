import type { ReactNode } from 'react';

/** Small drawings for the tiles of the start form. Their colours are those of a picture, not of the theme. */
const scene = (shapes: ReactNode) => (
  <svg className="film-tile__art" viewBox="0 0 80 45" aria-hidden="true">
    {shapes}
  </svg>
);

export const STYLE_ART = {
  '3d': scene(
    <>
      <path d="M0 0h80v45H0z" fill="#b9dbe8" />
      <path d="M0 33h80v12H0z" fill="#79a875" />
      <circle cx="40" cy="24" r="13" fill="#c57f32" />
      <circle cx="38" cy="22" r="10" fill="#e6a752" />
      <circle cx="35" cy="18" r="4" fill="#f9dc9e" />
    </>,
  ),
  '2d': scene(
    <>
      <path d="M0 0h80v45H0z" fill="#f7ead0" />
      <path d="M0 33h80v12H0z" fill="#9dc7a3" stroke="#35271f" />
      <circle cx="40" cy="23" r="12" fill="#ef9d57" stroke="#35271f" />
    </>,
  ),
  folk: scene(
    <>
      <path d="M0 0h80v45H0z" fill="#ebdab0" />
      <path d="M0 34h80v11H0z" fill="#3d7858" stroke="#201712" strokeWidth="2.5" />
      <circle cx="40" cy="22" r="12" fill="#c43f2e" stroke="#201712" strokeWidth="2.5" />
      <circle cx="40" cy="22" r="6" fill="none" stroke="#201712" strokeWidth="1.5" />
    </>,
  ),
  live: scene(
    <>
      <path d="M0 0h80v45H0z" fill="#8c999b" />
      <path d="M0 30h80v15H0z" fill="#5c6156" />
      <path d="M29 45c0-18 22-18 22 0z" fill="#493f37" />
      <circle cx="40" cy="22" r="7" fill="#b88b6b" />
      <path d="M33 22c0-11 14-11 14 0-4-5-10-5-14 0z" fill="#2b221d" />
    </>,
  ),
} as const;

const outline = (width: number, height: number) => (
  <span className="film-tile__frame" aria-hidden="true">
    <span style={{ width, height }} />
  </span>
);

export const FRAME_ART = { '16:9': outline(48, 27), '9:16': outline(27, 48) } as const;
