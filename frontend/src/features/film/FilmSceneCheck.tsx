import { FilmSceneCheckFindingsItem, type Film, type FilmTake } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { checkState, filmLang } from './filmModel';
import { PaidButton } from './FilmRedoParts';

interface FilmSceneCheckProps {
  readonly film: Film;
  readonly take: FilmTake;
  /** The scene, for the accessible name. */
  readonly of: string;
  /** The price of another clip of the scene, `undefined` while none can be shot. */
  readonly price: number | null | undefined;
  readonly held: boolean;
  readonly sending: boolean;
  readonly onReshoot: (direction: string, credits: number) => void;
}

/** What the check of one clip came to; a possible problem can be shot again with its direction. */
export function FilmSceneCheck({
  film,
  take,
  of,
  price,
  held,
  sending,
  onReshoot,
}: FilmSceneCheckProps) {
  const { t } = useTranslation();
  const state = checkState(take);
  if (!state) return null;
  if (state !== 'PROBLEM') {
    return <p className="film-muted film-take__check">{t(`film.sceneCheck.take.${state}`)}</p>;
  }
  // A finding of a newer server is told in general, and so is a problem without one.
  const codes = (take.check?.findings ?? []).map((code) =>
    code in FilmSceneCheckFindingsItem ? code : 'OTHER',
  );
  const found = [...new Set(codes.length > 0 ? codes : ['OTHER'])];
  const what = found.map((code) => t(`film.sceneCheck.found.${code}`)).join('; ');
  const direction = take.check?.direction;
  const open = take.inUse && price !== undefined;
  return (
    <div className="film-redo film-take__check">
      <div className="film-note film-note--warn">
        <p>{t('film.sceneCheck.take.PROBLEM', { what })}</p>
      </div>
      {open && direction && (
        <>
          <p>
            {t('film.sceneCheck.direction')} <span lang={filmLang(film)}>{direction}</span>
          </p>
          <PaidButton
            label={t('film.sceneCheck.again')}
            of={of}
            price={price}
            held={held}
            sending={sending}
            onPay={(credits) => onReshoot(direction, credits)}
          />
          <p className="film-muted">{t('film.sceneCheck.rebuild')}</p>
        </>
      )}
      {open && !direction && (
        <p className="film-muted">
          {t('film.sceneCheck.plain')} {t('film.sceneCheck.rebuild')}
        </p>
      )}
    </div>
  );
}
