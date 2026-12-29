import type { Film, FilmEntry, FilmScene } from '@flow-cortex/api-client';
import { formatDateTime } from '@flow-cortex/i18n';
import { useState, type KeyboardEvent, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import {
  clipFailed,
  failureText,
  filmItems,
  filmLang,
  isMadeAgain,
  linesOf,
  shootBegan,
  showing,
} from './filmModel';
import { FilmCardWords } from './FilmCardWords';
import { FilmLineRow } from './FilmLineRow';
import { FilmAllScenes, FilmLookChange } from './FilmLookChange';
import { FilmPicture } from './FilmPicture';
import { FilmPictureRedo } from './FilmPictureRedo';
import { RedoFailed } from './FilmRedoParts';
import { FilmTakes } from './FilmTakes';
import { FilmTryChange, FilmTryLook } from './FilmTryChange';
import { FilmVoiceChange } from './FilmVoiceChange';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

const TABS = ['scene', 'script', 'cast', 'assistant'] as const;
type Tab = (typeof TABS)[number];

interface PanelProps {
  readonly film: Film;
  readonly onExpired: () => void;
}

interface RedoProps extends PanelProps {
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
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
      {scene.cardText && (
        <p>
          {t('film.panel.cardText')} <span lang={lang}>{`“${scene.cardText}”`}</span>
        </p>
      )}
    </>
  );
}

function SceneLines({ scene, ...props }: RedoProps & { readonly scene: FilmScene }) {
  return scene.lines.map((line) => (
    <FilmLineRow key={line.id} scene={scene} line={line} {...props} />
  ));
}

interface ReshootProps {
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly onReshoot: (credits: number) => void;
  /** A change of the storyboard is made first. */
  readonly changing: boolean;
}

/** A failed scene's own offer; the same button stays while the clip it started is made. */
function Reshoot({
  film,
  scene,
  pressing,
  onReshoot,
  changing,
}: ReshootProps & { readonly film: Film; readonly scene: FilmScene }) {
  const { t } = useTranslation();
  const key = `clip:${scene.id}`;
  const price = pressing.itemPrice(key, scene.clip.retryCredits);
  const making =
    price === undefined &&
    pressing.started.has(key) &&
    film.status === 'SHOOTING' &&
    (scene.clip.state === 'PENDING' || scene.clip.state === 'RUNNING');
  if (price === undefined && !making) return null;
  const sending = pressing.sendingKey === key;
  return (
    <div className="film-reshoot">
      <button
        type="button"
        className="cortex-btn cortex-btn--primary film-btn"
        aria-disabled={price == null || pressing.sending || changing}
        aria-busy={sending}
        aria-describedby="film-reshoot-why"
        onClick={() => {
          if (price != null && !changing) onReshoot(price);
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
        {t(changing ? 'film.redo.waitShot' : 'film.panel.joins')}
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
  drafts,
  onReshoot,
  changing,
  onExpired,
}: RedoProps & ReshootProps & { readonly scene: FilmScene }) {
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
  // Once the shoot began, words can be cut only while the server offers it.
  const wordsOpen =
    !shootBegan(film) || scene.lines.some((line) => line.sound.retryCredits != null);
  return (
    <>
      <h2>{t(scene.cardText ? 'film.panel.card' : 'film.strip.scene', { n: scene.position })}</h2>
      <SceneFacts film={film} scene={scene} />
      {scene.cardText && <p className="film-muted">{t('film.panel.cardHelp')}</p>}
      <FilmCardWords film={film} scene={scene} pressing={pressing} drafts={drafts} />
      {wordsOpen && scene.lineFit === 'FASTER' && (
        <div className="film-note film-note--warn">
          <p>{t('film.panel.faster')}</p>
        </div>
      )}
      {wordsOpen && scene.lineFit === 'CUT_WORDS' && (
        <div className="film-note film-note--warn">
          <p>{t('film.panel.cutWords')}</p>
        </div>
      )}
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
      {film.film && scene.takes.length > 0 && (
        <FilmTryChange
          film={film}
          scene={scene}
          pressing={pressing}
          drafts={drafts}
          onExpired={onExpired}
        />
      )}
      {scene.takes.length > 0 ? (
        <FilmTakes
          film={film}
          scene={scene}
          pressing={pressing}
          drafts={drafts}
          onExpired={onExpired}
        />
      ) : (
        <Reshoot
          film={film}
          scene={scene}
          pressing={pressing}
          onReshoot={onReshoot}
          changing={changing}
        />
      )}
      <FilmPictureRedo film={film} scene={scene} pressing={pressing} drafts={drafts} />
      <h3>{t('film.panel.lines')}</h3>
      {scene.lines.length === 0 ? (
        <p className="film-muted">{t('film.panel.noLines')}</p>
      ) : (
        <SceneLines
          film={film}
          scene={scene}
          pressing={pressing}
          drafts={drafts}
          onExpired={onExpired}
        />
      )}
    </>
  );
}

function ScriptTab({ onOpen, ...props }: RedoProps & { onOpen: (index: number) => void }) {
  const { t } = useTranslation();
  const { film } = props;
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
      <SceneLines scene={scene} {...props} />
    </section>
  ));
}

function CastList({
  film,
  entries,
  place = false,
  pressing,
  drafts,
  onExpired,
}: RedoProps & { readonly entries: readonly FilmEntry[]; readonly place?: boolean }) {
  const { t } = useTranslation();
  const lang = filmLang(film);
  // In a finished film a look is only tried on the pictures of its scenes.
  const LookChange = film.film ? FilmTryLook : FilmLookChange;
  return (
    <ul className="film-cast">
      {entries.map((entry) => {
        const scenes = showing(film, entry.id).map((it) => it.position);
        const { picture } = entry;
        return (
          <li key={entry.id}>
            {/* A character's sheet shows the face on its right. */}
            <FilmPicture item={picture} face={!place} onExpired={onExpired} />
            <div>
              <h4 lang={lang}>{entry.name}</h4>
              <p className="film-muted">{t('film.panel.inScenes', { list: scenes.join(', ') })}</p>
              {picture.state === 'FAILED' && (
                <p className="film-bad">{failureText(picture.failureCode, t)}</p>
              )}
              <RedoFailed item={picture} />
              {isMadeAgain(film, picture) && (
                <p className="film-muted">
                  {t(picture.url ? 'film.look.drawing' : 'film.look.drawingNew')}
                </p>
              )}
              <details className="film-change">
                <summary>{t('film.look.open', { who: entry.name })}</summary>
                <LookChange
                  film={film}
                  entry={entry}
                  place={place}
                  pressing={pressing}
                  drafts={drafts}
                />
                <FilmVoiceChange
                  film={film}
                  who={entry.id}
                  name={entry.name}
                  pressing={pressing}
                  drafts={drafts}
                />
              </details>
            </div>
          </li>
        );
      })}
    </ul>
  );
}

interface FilmPanelProps extends PanelProps {
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
  readonly onReshoot: (index: number, sceneId: string, credits: number) => void;
  readonly changing: boolean;
  readonly selected: number;
  readonly onOpen: (index: number) => void;
  /** The assistant, while it has no column of its own. */
  readonly assistant: ReactNode | undefined;
}

export function FilmPanel({
  film,
  pressing,
  drafts,
  onReshoot,
  changing,
  selected,
  onOpen,
  onExpired,
  assistant,
}: FilmPanelProps) {
  const { t } = useTranslation();
  const [chosen, setTab] = useState<Tab>('scene');
  const tabs = TABS.filter((key) => key !== 'assistant' || assistant);
  const tab = tabs.includes(chosen) ? chosen : 'scene';
  const scene = film.scenes[selected];

  const onKeyDown = (event: KeyboardEvent<HTMLButtonElement>) => {
    const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
    if (!step) return;
    event.preventDefault();
    const next = tabs[(tabs.indexOf(tab) + step + tabs.length) % tabs.length] ?? 'scene';
    setTab(next);
    document.getElementById(`film-tab-${next}`)?.focus();
  };

  return (
    <section className="film-card film-panel">
      <div className="film-tabs" role="tablist" aria-label={t('film.tabs.label')}>
        {tabs.map((key) => (
          <button
            key={key}
            type="button"
            role="tab"
            id={`film-tab-${key}`}
            aria-selected={tab === key}
            aria-controls="film-tabpanel"
            tabIndex={tab === key ? 0 : -1}
            onClick={() => setTab(key)}
            onKeyDown={onKeyDown}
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
        {/* What these tabs show are parts of the tab; the others start with a heading of their own. */}
        {(tab === 'script' || tab === 'cast') && (
          <h2 className="visually-hidden">{t(`film.tabs.${tab}`)}</h2>
        )}
        {tab === 'assistant' && assistant}
        {tab === 'scene' && scene && (
          <SceneTab
            key={scene.id}
            film={film}
            scene={scene}
            pressing={pressing}
            drafts={drafts}
            onReshoot={(credits) => onReshoot(selected, scene.id, credits)}
            changing={changing}
            onExpired={onExpired}
          />
        )}
        {tab === 'script' && (
          <ScriptTab
            film={film}
            pressing={pressing}
            drafts={drafts}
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
            <CastList
              film={film}
              entries={film.characters}
              pressing={pressing}
              drafts={drafts}
              onExpired={onExpired}
            />
            {linesOf(film, 'narrator').length > 0 && (
              <FilmVoiceChange
                film={film}
                who="narrator"
                name={t('film.panel.narrator')}
                pressing={pressing}
                drafts={drafts}
              />
            )}
            <h3>{t('film.panel.places')}</h3>
            <CastList
              film={film}
              entries={film.places}
              place
              pressing={pressing}
              drafts={drafts}
              onExpired={onExpired}
            />
            <FilmAllScenes film={film} pressing={pressing} drafts={drafts} />
          </>
        )}
      </div>
    </section>
  );
}
