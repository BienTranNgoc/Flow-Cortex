import { authHeaders, getFilmSample, unwrap, type FilmSample } from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { isGone } from './useFilm';
import './film.css';

const STEPS = ['story', 'script', 'board', 'shoot', 'finish'] as const;

function Entries({ title, entries }: Readonly<{ title: string; entries: FilmSample['places'] }>) {
  return (
    <section className="film-shelf">
      <h2>{title}</h2>
      <ul>
        {entries.map((entry) => (
          <li key={entry.id} className="film-card film-shelf__card">
            <span className="film-shelf__picture">
              {entry.pictureUrl && <img src={entry.pictureUrl} alt="" />}
            </span>
            <strong>{entry.name}</strong>
          </li>
        ))}
      </ul>
    </section>
  );
}

function Sample({ sample }: Readonly<{ sample: FilmSample }>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  return (
    <div className="film-start">
      <p>
        <Link to="/films" className="action-link">
          {t('film.page.back')}
        </Link>
      </p>
      <h1 tabIndex={-1}>{sample.name}</h1>
      {sample.film && (
        <video
          className="film-sample__video"
          src={sample.film.playUrl}
          aria-label={t('film.player.film')}
          controls
          controlsList="nodownload"
          playsInline
          preload="metadata"
        />
      )}
      <section className="film-shelf">
        <h2>{t('film.sample.story')}</h2>
        <p className="film-sample__story">{sample.story}</p>
        <button
          type="button"
          className="cortex-btn cortex-btn--primary film-btn"
          onClick={() =>
            // The start form takes what it has a field for.
            navigate('/films', {
              state: { story: sample.story, style: sample.style, frame: sample.frame },
            })
          }
        >
          {t('film.sample.use')}
        </button>
      </section>
      <Entries title={t('film.panel.characters')} entries={sample.characters} />
      <Entries title={t('film.panel.places')} entries={sample.places} />
      <section className="film-shelf">
        <h2>{t('film.strip.label')}</h2>
        <ol className="film-sample__scenes">
          {sample.scenes.map((scene) => (
            <li key={scene.position} className="film-card film-shelf__card">
              <span className="film-shelf__picture">
                {scene.pictureUrl && <img src={scene.pictureUrl} alt="" />}
              </span>
              <strong>{t('film.strip.scene', { n: scene.position })}</strong>
              <span>{scene.summary}</span>
              {scene.lines.map((line, index) => (
                <span key={index} className="film-muted">
                  {`${line.speaker ?? t('film.panel.narrator')}: ${line.words}`}
                </span>
              ))}
            </li>
          ))}
        </ol>
      </section>
      <section className="film-shelf">
        <h2>{t('film.sample.made')}</h2>
        <ol className="film-sample__steps">
          {STEPS.map((step) => (
            <li key={step}>{t(`film.sample.steps.${step}`)}</li>
          ))}
        </ol>
      </section>
    </div>
  );
}

function SampleById({ id }: Readonly<{ id: string }>) {
  const { t } = useTranslation();
  const query = useQuery({
    queryKey: ['films', 'samples', id],
    queryFn: () => unwrap(getFilmSample(id, authHeaders())),
    retry: false,
  });
  if (query.data) return <Sample sample={query.data} />;
  if (isGone(query.error)) {
    return (
      <StatusBlock
        kind="empty"
        message={t('film.sample.notFound')}
        action={{ label: t('film.page.newFilm'), to: '/films' }}
      />
    );
  }
  if (query.isError) {
    return (
      <StatusBlock
        kind="error"
        message={t('film.page.readFailed')}
        action={{ label: t('film.page.retry'), onClick: () => void query.refetch() }}
      />
    );
  }
  return (
    <BusyRegion label={t('film.loading')}>
      <Skeleton shape="card" count={2} />
    </BusyRegion>
  );
}

/** A sample film as its maker sees it, with nothing to press but using its story. */
export function FilmSamplePage() {
  const { id = '' } = useParams();
  return <SampleById key={id} id={id} />;
}
