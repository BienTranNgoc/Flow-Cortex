import type { Film, FilmLine, FilmScene } from '@flow-cortex/api-client';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { failureText, filmLang, speakerName } from './filmModel';
import { useStableUrl } from './useStableUrl';

interface FilmLineRowProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly line: FilmLine;
  readonly onExpired: () => void;
}

export function FilmLineRow({ film, scene, line, onExpired }: FilmLineRowProps) {
  const { t } = useTranslation();
  const audio = useRef<HTMLAudioElement>(null);
  const [playing, setPlaying] = useState(false);
  const { src, renew } = useStableUrl(line.sound.url, onExpired);
  const name = speakerName(film, line.speakerId);
  const who = name ?? t('film.panel.narrator');
  const toggle = () => {
    const element = audio.current;
    if (!element) return;
    if (playing) element.pause();
    else void element.play()?.catch(() => setPlaying(false));
  };
  return (
    <div className="film-line">
      <p className="film-muted">
        <strong lang={name ? filmLang(film) : undefined}>{who}</strong>
        {` · ${t('film.panel.voice', { voice: line.voice })}`}
      </p>
      <p lang={filmLang(film)}>{line.words}</p>
      {line.sound.state === 'FAILED' && (
        <p className="film-bad">{failureText(line.sound.failureCode, t)}</p>
      )}
      {src ? (
        <>
          <button
            type="button"
            className="cortex-btn cortex-btn--secondary"
            aria-label={t(playing ? 'film.panel.stopOf' : 'film.panel.listenTo', {
              who,
              n: scene.position,
            })}
            onClick={toggle}
          >
            {t(playing ? 'film.panel.stop' : 'film.panel.listen')}
          </button>
          <audio
            ref={audio}
            src={src}
            preload="none"
            onPlay={() => setPlaying(true)}
            onPause={() => setPlaying(false)}
            onEnded={() => setPlaying(false)}
            onError={renew}
          />
        </>
      ) : (
        <p className="film-muted">{t('film.panel.noSound')}</p>
      )}
    </div>
  );
}
