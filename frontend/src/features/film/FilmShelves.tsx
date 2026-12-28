import {
  authHeaders,
  listFilms,
  listFilmSamples,
  unwrap,
  type FilmCard,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { statusText } from './filmModel';

const LISTED = 8;
const SAMPLES_SHOWN = 4;
export const FILM_LIST_KEY = ['films', 'list'] as const;

function Picture({ url }: Readonly<{ url: string | null | undefined }>) {
  return <span className="film-shelf__picture">{url && <img src={url} alt="" />}</span>;
}

function Samples() {
  const { t } = useTranslation();
  const query = useQuery({
    queryKey: ['films', 'samples'],
    queryFn: () => unwrap(listFilmSamples(authHeaders())),
    retry: false,
  });
  const samples = query.data?.samples.slice(0, SAMPLES_SHOWN) ?? [];
  if (samples.length === 0) return null;
  return (
    <section className="film-shelf" aria-labelledby="film-samples">
      <h2 id="film-samples">{t('film.shelf.samples')}</h2>
      <ul>
        {samples.map((sample) => (
          <li key={sample.id}>
            <Link to={`/films/samples/${sample.id}`} className="film-card film-shelf__card">
              <Picture url={sample.pictureUrl} />
              <strong>{sample.name}</strong>
              <span className="film-muted">
                {t(`film.sample.style.${sample.style}`, { defaultValue: sample.style })}
                {' · '}
                {t('film.page.seconds', { count: sample.seconds })}
              </span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}

function statusOf({ status, clipsDone, clipsTotal }: FilmCard) {
  return { status, progress: { clipsDone, clipsTotal } };
}

function Mine() {
  const { t } = useTranslation();
  const query = useQuery({
    queryKey: FILM_LIST_KEY,
    queryFn: () => unwrap(listFilms({ limit: LISTED }, authHeaders())),
    retry: false,
  });
  const films = query.data?.films ?? [];
  if (films.length === 0) return null;
  return (
    <section className="film-shelf" aria-labelledby="film-mine">
      <h2 id="film-mine">{t('film.shelf.mine')}</h2>
      <ul>
        {films.map((card) => (
          <li key={card.id}>
            <Link to={`/films/${card.id}`} className="film-card film-shelf__card">
              <Picture url={card.pictureUrl} />
              <strong>{card.title ?? t('film.page.untitled')}</strong>
              <span className="film-chip">{statusText(statusOf(card), t)}</span>
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}

/** The samples and the member's films under the start form; each is left out when it has nothing. */
export function FilmShelves() {
  return (
    <>
      <Samples />
      <Mine />
    </>
  );
}
