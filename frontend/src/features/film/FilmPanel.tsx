import type { Film, FilmEntry, FilmScene } from '@flow-cortex/api-client';
import { formatDateTime } from '@flow-cortex/i18n';
import { useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import { clipFailed, failureText, filmItems, filmLang } from './filmModel';
import { FilmLineRow } from './FilmLineRow';
import { FilmPicture } from './FilmPicture';
import type { useFilmPress } from './useFilm';

const TABS = ['scene', 'script', 'cast'] as const;
type Tab = (typeof TABS)[number];

interface PanelProps {
  readonly film: Film;
  readonly onExpired: () => void;
}

function SceneFacts({ film, scene }: Readonly<{ film: Film; scene: FilmScene }>) {
  const { t } = useTranslation();
  const lang = filmLang(film);
  const names = [
    film.places.find((place) => place.id === scene.placeId)?.name,
    ...film.characters.filter((it) => scene.characterIds.includes(it.id)).map((it) => it.name),
  ].filter(Boolean);
  return (
    <>
      <p className="film-facts">
        <span>{t('film.page.seconds', { count: scene.seconds })}</span>
        <span>{t(`film.times.${scene.timeOfDay}`)}</span>
        {names.length > 0 && <span lang={lang}>{names.join(', ')}</span>}
      </p>
      <p lang={lang}>{scene.summary}</p>
    </>
  );
}

function SceneLines({ film, scene, onExpired }: PanelProps & { readonly scene: FilmScene }) {
  return scene.lines.map((line) => (
    <FilmLineRow key={line.id} film={film} scene={scene} line={line} onExpired={onExpired} />
  ));
}

interface ReshootProps {
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly onReshoot: (credits: number) => void;
}

/** A failed scene's own offer; the same button stays while the clip it started is made. */
function Reshoot({
  film,
  scene,
  pressing,
  onReshoot,
}: ReshootProps & { readonly film: Film; readonly scene: FilmScene }) {
  const { t } = useTranslation();
  const price = pressing.reshootPrice(scene);
  const making =
    price === undefined &&
    pressing.reshot.has(scene.id) &&
    film.status === 'SHOOTING' &&
    (scene.clip.state === 'PENDING' || scene.clip.state === 'RUNNING');
  if (price === undefined && !making) return null;
  const sending = pressing.sendingScene === scene.id;
  return (
    <div className="film-reshoot">
      <button
        type="button"
        className="cortex-btn cortex-btn--primary film-btn"
        aria-disabled={price == null || pressing.sending}
        aria-busy={sending}
        aria-describedby="film-reshoot-why"
        onClick={() => {
          if (price != null) onReshoot(price);
        }}
      >
        {t(making ? 'film.panel.reshooting' : 'film.panel.reshoot', { n: scene.position })}
        {price != null && (
          <span className="film-btn__price">
            {t('film.action.points', { price: formatCredits(price, activeLocale()) })}
          </span>
        )}
      </button>
      <p id="film-reshoot-why" className="film-muted">
        {t('film.panel.joins')}
      </p>
      <p className="film-muted" role="status">
        {price === null && t('film.action.noPrice')}
        {sending && t('film.action.sending')}
      </p>
    </div>
  );
}

function SceneTab({
  film,
  scene,
  pressing,
  onReshoot,
  onExpired,
}: PanelProps & ReshootProps & { readonly scene: FilmScene }) {
  const { t } = useTranslation();
  // A film that rests on one failure tells its reason above the player, so not here as well.
  const told =
    filmItems(film).filter((item) => item.state === 'FAILED').length === 1
      ? film.failureCode
      : undefined;
  const failed = [scene.picture, ...(clipFailed(scene) ? [scene.clip] : [])].find(
    (item) => item.state === 'FAILED' && !(told && item.failureCode === told),
  );
  // The server dates a failed clip only when it was given up for its silence.
  const silentSince = scene.clip.state === 'FAILED' ? scene.clip.heardAt : undefined;
  return (
    <>
      <h2>{t('film.strip.scene', { n: scene.position })}</h2>
      <SceneFacts film={film} scene={scene} />
      {failed && (
        <div className="film-note film-note--bad">
          <p>{failureText(failed.failureCode, t)}</p>
        </div>
      )}
      {silentSince && (
        <p className="film-muted">
          {t('film.panel.silentSince', {
            time: formatDateTime(silentSince, activeLocale(), {
              dateStyle: 'short',
              timeStyle: 'short',
            }),
            interpolation: { escapeValue: false },
          })}
        </p>
      )}
      <Reshoot film={film} scene={scene} pressing={pressing} onReshoot={onReshoot} />
      <h3>{t('film.panel.lines')}</h3>
      {scene.lines.length === 0 ? (
        <p className="film-muted">{t('film.panel.noLines')}</p>
      ) : (
        <SceneLines film={film} scene={scene} onExpired={onExpired} />
      )}
    </>
  );
}

function ScriptTab({ film, onExpired, onOpen }: PanelProps & { onOpen: (index: number) => void }) {
  const { t } = useTranslation();
  return film.scenes.map((scene, index) => (
    <section key={scene.id}>
      <h3>{t('film.strip.scene', { n: scene.position })}</h3>
      <button
        type="button"
        className="cortex-btn cortex-btn--secondary"
        aria-label={t('film.panel.openScene', { n: scene.position })}
        onClick={() => onOpen(index)}
      >
        {t('film.panel.open')}
      </button>
      <SceneFacts film={film} scene={scene} />
      <SceneLines film={film} scene={scene} onExpired={onExpired} />
    </section>
  ));
}

function CastList({
  film,
  entries,
  face = false,
  onExpired,
}: PanelProps & { readonly entries: readonly FilmEntry[]; readonly face?: boolean }) {
  const { t } = useTranslation();
  const lang = filmLang(film);
  return (
    <ul className="film-cast">
      {entries.map((entry) => {
        const scenes = film.scenes
          .filter((it) => it.placeId === entry.id || it.characterIds.includes(entry.id))
          .map((it) => it.position);
        return (
          <li key={entry.id}>
            {/* A character's sheet shows the face on its right. */}
            <FilmPicture item={entry.picture} face={face} onExpired={onExpired} />
            <div>
              <h4 lang={lang}>{entry.name}</h4>
              <p className="film-muted">{t('film.panel.inScenes', { list: scenes.join(', ') })}</p>
            </div>
          </li>
        );
      })}
    </ul>
  );
}

interface FilmPanelProps extends PanelProps {
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly onReshoot: (index: number, sceneId: string, credits: number) => void;
  readonly selected: number;
  readonly onOpen: (index: number) => void;
}

export function FilmPanel({
  film,
  pressing,
  onReshoot,
  selected,
  onOpen,
  onExpired,
}: FilmPanelProps) {
  const { t } = useTranslation();
  const [tab, setTab] = useState<Tab>('scene');
  const scene = film.scenes[selected];

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    if (!step) return;
    event.preventDefault();
    const next = TABS[(TABS.indexOf(tab) + step + TABS.length) % TABS.length] ?? 'scene';
    setTab(next);
    document.getElementById(`film-tab-${next}`)?.focus();
  };

  return (
    <section className="film-card film-panel">
      <div
        className="film-tabs"
        role="tablist"
        aria-label={t('film.tabs.label')}
        onKeyDown={onKeyDown}
      >
        {TABS.map((key) => (
          <button
            key={key}
            type="button"
            role="tab"
            id={`film-tab-${key}`}
            aria-selected={tab === key}
            aria-controls="film-tabpanel"
            tabIndex={tab === key ? 0 : -1}
            onClick={() => setTab(key)}
          >
            {t(`film.tabs.${key}`)}
          </button>
        ))}
      </div>
      <div
        className="film-tabpanel"
        id="film-tabpanel"
        role="tabpanel"
        aria-labelledby={`film-tab-${tab}`}
      >
        {tab === 'scene' && scene && (
          <SceneTab
            key={scene.id}
            film={film}
            scene={scene}
            pressing={pressing}
            onReshoot={(credits) => onReshoot(selected, scene.id, credits)}
            onExpired={onExpired}
          />
        )}
        {tab === 'script' && (
          <ScriptTab
            film={film}
            onExpired={onExpired}
            onOpen={(index) => {
              onOpen(index);
              setTab('scene');
            }}
          />
        )}
        {tab === 'cast' && (
          <>
            <h3>{t('film.panel.characters')}</h3>
            <CastList film={film} entries={film.characters} face onExpired={onExpired} />
            <h3>{t('film.panel.places')}</h3>
            <CastList film={film} entries={film.places} onExpired={onExpired} />
          </>
        )}
      </div>
    </section>
  );
}
