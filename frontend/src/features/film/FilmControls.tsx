import { Pause } from '@phosphor-icons/react/dist/csr/Pause';
import { Play } from '@phosphor-icons/react/dist/csr/Play';
import { SpeakerHigh } from '@phosphor-icons/react/dist/csr/SpeakerHigh';
import { SpeakerSlash } from '@phosphor-icons/react/dist/csr/SpeakerSlash';
import type { KeyboardEvent, ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { clock } from './filmModel';

interface FilmControlsProps {
  readonly playing: boolean;
  readonly muted: boolean;
  readonly time: number;
  readonly length: number;
  readonly onToggle: () => void;
  readonly onMute: () => void;
  readonly onSeek: (time: number) => void;
  readonly children?: ReactNode;
}

export function FilmControls(props: FilmControlsProps) {
  const { playing, muted, time, length, onToggle, onMute, onSeek, children } = props;
  const { t } = useTranslation();

  const onKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    const step = event.shiftKey ? 5 : 1;
    const targets: Record<string, number> = {
      ArrowLeft: time - step,
      ArrowDown: time - step,
      ArrowRight: time + step,
      ArrowUp: time + step,
      Home: 0,
      End: length,
    };
    const target = targets[event.key];
    if (target !== undefined) {
      event.preventDefault();
      onSeek(Math.min(length, Math.max(0, target)));
    } else if (event.key === ' ' || event.key.toLowerCase() === 'k') {
      event.preventDefault();
      onToggle();
    }
  };

  return (
    <div className="film-controls">
      <button
        type="button"
        className="film-icon-btn"
        aria-label={t(playing ? 'film.player.pause' : 'film.player.play')}
        onClick={onToggle}
      >
        {playing ? <Pause size={20} aria-hidden="true" /> : <Play size={20} aria-hidden="true" />}
      </button>
      <input
        type="range"
        min={0}
        max={length}
        step={0.1}
        value={Math.min(time, length)}
        aria-label={t('film.player.position')}
        aria-valuetext={t('film.player.time', { current: clock(time), total: clock(length) })}
        onChange={(event) => onSeek(Number(event.target.value))}
        onKeyDown={onKeyDown}
      />
      <span className="film-time" aria-hidden="true">
        {`${clock(time)} / ${clock(length)}`}
      </span>
      <button
        type="button"
        className="film-icon-btn"
        aria-label={t(muted ? 'film.player.unmute' : 'film.player.mute')}
        onClick={onMute}
      >
        {muted ? (
          <SpeakerSlash size={20} aria-hidden="true" />
        ) : (
          <SpeakerHigh size={20} aria-hidden="true" />
        )}
      </button>
      {children}
    </div>
  );
}
