import type { FilmItem } from '@flow-cortex/api-client';
import { useStableUrl } from './useStableUrl';

interface FilmPictureProps {
  readonly item: FilmItem;
  /** Crop to the face of a character's sheet. */
  readonly face?: boolean;
  readonly onExpired: () => void;
}

/** A made picture, or an empty box of the same place while there is none. */
export function FilmPicture({ item, face, onExpired }: FilmPictureProps) {
  const { src, renew } = useStableUrl(item.url, onExpired);
  const names = face ? 'film-pic film-pic--face' : 'film-pic';
  return src ? (
    <img className={names} src={src} alt="" onError={renew} />
  ) : (
    <span className={`${names} film-pic--empty`} aria-hidden="true" />
  );
}
