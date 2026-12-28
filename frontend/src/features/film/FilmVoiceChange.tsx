import type { Film, FilmVoice } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { isMaking, linesOf } from './filmModel';
import { PaidButton } from './FilmRedoParts';
import type { useFilmPress } from './useFilm';
import type { Drafts } from './useFilmDrafts';

interface FilmVoiceChangeProps {
  readonly film: Film;
  /** A character's id, or `narrator`. */
  readonly who: string;
  readonly name: string;
  readonly pressing: ReturnType<typeof useFilmPress>;
  readonly drafts: Drafts;
}

/** Another voice for everything one speaker says, at one price. */
export function FilmVoiceChange({ film, who, name, pressing, drafts }: FilmVoiceChangeProps) {
  const { t } = useTranslation();
  const key = `voice:${who}`;
  const lines = linesOf(film, who);
  const making = lines.some((line) => isMaking(line.sound));
  /** The price of the lines that have another voice than `voice`, when each of them is offered. */
  const priceOf = (voice: string) => {
    const others = lines.filter((line) => line.voice !== voice);
    const offered = others.length > 0 && others.every((line) => line.sound.retryCredits != null);
    return offered
      ? others.reduce((sum, line) => sum + (line.sound.retryCredits as number), 0)
      : undefined;
  };
  const offered = !making && film.voices.some((voice) => priceOf(voice.id) !== undefined);
  if (!offered && !(making && pressing.started.has(key))) return null;

  const chosen = drafts.values[key] ?? lines[0]?.voice ?? '';
  const another = lines.filter((line) => line.voice !== chosen).length;
  const sum = making ? undefined : priceOf(chosen);
  const change = async (credits: number) => {
    const taken = await pressing.press({ action: 'VOICE', who, voice: chosen, credits });
    if (taken) drafts.set(key, undefined);
  };
  const optionName = ({ id, gender }: FilmVoice) =>
    gender === 'female' || gender === 'male' ? t(`film.redo.${gender}`, { name: id }) : id;
  return (
    <div className="film-redo">
      <label htmlFor={`film-voice-${who}`}>{t('film.redo.voice', { who: name })}</label>
      <select
        id={`film-voice-${who}`}
        className="film-field"
        value={chosen}
        onChange={(event) => drafts.set(key, event.target.value)}
      >
        {/* A line may still be read in a voice the list no longer has. */}
        {!film.voices.some((voice) => voice.id === chosen) && (
          <option value={chosen} disabled>
            {chosen}
          </option>
        )}
        {film.voices.map((voice) => (
          <option key={voice.id} value={voice.id}>
            {optionName(voice)}
          </option>
        ))}
      </select>
      {!making && another === 0 && <p className="film-muted">{t('film.redo.chooseVoice')}</p>}
      <PaidButton
        label={
          making
            ? t('film.redo.changingVoice')
            : t('film.redo.changeVoice', { count: another || lines.length })
        }
        of={t('film.redo.ofWho', { who: name })}
        // A voice that changes nothing has no price, which is not an unknown one.
        price={sum === undefined ? undefined : pressing.itemPrice(key, sum)}
        held={pressing.sending || sum === undefined}
        sending={pressing.sendingKey === key}
        onPay={(credits) => void change(credits)}
      />
    </div>
  );
}
