import type { Film, FilmScene } from '@flow-cortex/api-client';
import { WarningCircle } from '@phosphor-icons/react/dist/csr/WarningCircle';
import { useTranslation } from 'react-i18next';
import { formatFactTime } from '../chat/memory/factTime';
import { clipFailed, clipWaits, isMaking } from './filmModel';
import { FilmPicture } from './FilmPicture';

const CLIP_STATES = { RUNNING: 'shooting', DONE: 'shot', FAILED: 'shootFailed' } as const;

function stateKey(film: Film, scene: FilmScene) {
  if (scene.takes.length > 0) {
    if (isMaking(scene.clip)) return clipWaits(scene) ? 'waitingAgain' : 'shootingAgain';
    // The last try failed and the earlier clip stays in use.
    return scene.clip.failureCode ? 'againFailed' : 'shot';
  }
  // A clip nothing was heard of yet waits in the queue.
  if (scene.clip.state === 'RUNNING' && !scene.clip.heardAt) return 'queued';
  if (scene.clip.state === 'FAILED' && !clipFailed(scene)) return 'waiting';
  if (scene.clip.state !== 'PENDING') return CLIP_STATES[scene.clip.state];
  if (film.status === 'SHOOTING') return 'waiting';
  if (scene.picture.state === 'RUNNING') return 'drawing';
  if (scene.picture.state === 'FAILED') return 'drawFailed';
  return scene.lines.some((line) => line.sound.state === 'FAILED') ? 'lineFailed' : undefined;
}

const FAILED_STATES: ReadonlySet<string> = new Set([
  'againFailed',
  'shootFailed',
  'drawFailed',
  'lineFailed',
]);

interface FilmStripProps {
  readonly film: Film;
  readonly selected: number | null;
  readonly onPick: (index: number) => void;
  readonly onExpired: () => void;
}

export function FilmStrip({ film, selected, onPick, onExpired }: FilmStripProps) {
  const { t } = useTranslation();
  return (
    <ol className="film-strip" aria-label={t('film.strip.label')}>
      {film.scenes.map((scene, index) => {
        const state = stateKey(film, scene);
        return (
          <li key={scene.id}>
            <button type="button" aria-pressed={selected === index} onClick={() => onPick(index)}>
              <FilmPicture item={scene.picture} onExpired={onExpired} />
              <span className="film-strip__name">
                {t('film.strip.scene', { n: scene.position })}
              </span>
              <span className="film-strip__meta">
                {t('film.page.seconds', { count: scene.seconds })}
              </span>
              {state && FAILED_STATES.has(state) && (
                <span className="film-strip__meta film-strip__meta--failed">
                  <WarningCircle size={14} weight="fill" aria-hidden="true" />
                  {t(`film.strip.${state}`)}
                </span>
              )}
              {state && !FAILED_STATES.has(state) && (
                <span className="film-strip__meta">{t(`film.strip.${state}`)}</span>
              )}
              {scene.picture.behind && (
                <span className="film-strip__meta">{t('film.strip.behind')}</span>
              )}
              {scene.clip.state === 'RUNNING' && scene.clip.heardAt && (
                <span className="film-strip__meta">
                  {t('film.strip.heard', {
                    time: formatFactTime(scene.clip.heardAt, new Date(), (key, options) =>
                      t(`chat.${key}`, options ?? {}),
                    ),
                    interpolation: { escapeValue: false },
                  })}
                </span>
              )}
            </button>
          </li>
        );
      })}
    </ol>
  );
}
