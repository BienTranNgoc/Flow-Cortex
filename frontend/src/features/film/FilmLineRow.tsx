import type { Film, FilmLine, FilmScene } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { failureText, filmLang, isMadeAgain, isMaking, speakerName } from './filmModel';
import { PaidButton, RedoFailed } from './FilmRedoParts';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';
import { useStableUrl } from './useStableUrl';

const MAX_WORDS = 240;

interface FilmLineRowProps {
  readonly film: Film;
  readonly scene: FilmScene;
  readonly line: FilmLine;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
  readonly onExpired: () => void;
}

interface LineRedoProps extends Pick<FilmLineRowProps, 'film' | 'line' | 'pressing' | 'drafts'> {
  readonly who: string;
  /** The line, for the accessible names. */
  readonly of: string;
}

/** A line's words rewritten or read again. */
function LineRedo({ film, line, who, of, pressing, drafts }: LineRedoProps) {
  const { t } = useTranslation();
  const key = `line:${line.id}`;
  const draft = drafts.values[key];
  const price = pressing.itemPrice(key, line.sound.retryCredits);
  const making = isMaking(line.sound);
  const sending = pressing.sendingKey === key;
  const form = useRef<HTMLDivElement>(null);
  const field = useRef<HTMLTextAreaElement>(null);
  const opener = useRef<HTMLButtonElement>(null);
  const [focus, setFocus] = useState<'field' | 'opener'>();

  useEffect(() => {
    if (!focus) return;
    (focus === 'field' ? field : opener).current?.focus();
    setFocus(undefined);
  }, [focus]);

  const close = () => {
    drafts.set(key, undefined);
    setFocus('opener');
  };
  const save = async (credits: number, words: string) => {
    const taken = await pressing.press({
      action: 'WORDS',
      itemId: line.id,
      words,
      after: line.sound.tries,
      credits,
    });
    if (!taken) return;
    // The focus stays where the member moved it in the meantime.
    const here = form.current?.contains(document.activeElement);
    if (here || document.activeElement === document.body) close();
    else drafts.set(key, undefined);
  };

  if (draft !== undefined) {
    const id = `film-words-${line.id}`;
    return (
      <div className="film-redo" ref={form}>
        <label htmlFor={id}>
          {t('film.redo.words', { who })}
          <span className="visually-hidden"> {of}</span>
        </label>
        <textarea
          ref={field}
          id={id}
          className="film-field"
          rows={2}
          maxLength={MAX_WORDS}
          lang={filmLang(film)}
          aria-describedby={`${id}-count`}
          value={draft}
          onChange={(event) => drafts.set(key, event.target.value)}
        />
        <p id={`${id}-count`} className="film-muted">
          {t('film.redo.used', { used: draft.length, max: MAX_WORDS })}
        </p>
        <PaidButton
          label={t('film.redo.save')}
          of={of}
          price={price}
          held={pressing.sending}
          sending={sending}
          onPay={(credits) => void save(credits, draft)}
        />
        <button type="button" className="cortex-btn cortex-btn--secondary" onClick={close}>
          {t('film.redo.cancel')}
          <span className="visually-hidden"> {of}</span>
        </button>
      </div>
    );
  }
  // Both buttons stay while a line redone from this page is made.
  if (price === undefined && !(making && pressing.started.has(key))) return null;
  return (
    <div className="film-redo film-redo--row">
      <button
        ref={opener}
        type="button"
        className="cortex-btn cortex-btn--secondary"
        aria-disabled={price === undefined}
        onClick={() => {
          if (price === undefined) return;
          drafts.set(key, line.words);
          setFocus('field');
        }}
      >
        {t('film.redo.edit')}
        <span className="visually-hidden"> {of}</span>
      </button>
      <PaidButton
        label={t(making ? 'film.redo.readingAgain' : 'film.redo.again')}
        of={of}
        price={price}
        held={pressing.sending}
        sending={sending}
        onPay={(credits) =>
          void pressing.press({
            action: 'REDO',
            kind: 'LINE',
            itemId: line.id,
            after: line.sound.tries,
            credits,
          })
        }
      />
    </div>
  );
}

export function FilmLineRow({ film, scene, line, pressing, drafts, onExpired }: FilmLineRowProps) {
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
      <RedoFailed item={line.sound} />
      {isMadeAgain(film, line.sound) && (
        <p className="film-muted">
          {t(line.sound.url ? 'film.redo.reading' : 'film.redo.readingNew')}
        </p>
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
      {line.check && (
        <p className={line.check === 'BAD' ? undefined : 'film-muted'}>
          {t(`film.check.${line.check}`)}
        </p>
      )}
      <LineRedo
        film={film}
        line={line}
        who={who}
        of={t('film.redo.ofLine', { who, n: scene.position })}
        pressing={pressing}
        drafts={drafts}
      />
    </div>
  );
}
