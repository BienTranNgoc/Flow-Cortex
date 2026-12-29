import type { Film } from '@flow-cortex/api-client';
import { useEffect, useRef, type FormEvent, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { isSubmitKey } from '../chat/composerKeys';
import { filmLang } from './filmModel';
import { pressOf, proposalNow, type Proposal } from './filmProposals';
import { PaidButton } from './FilmRedoParts';
import type { TalkEntry } from './filmTalk';
import { pressKey, type useFilmPress } from './useFilm';
import type { FilmTalk } from './useFilmTalk';

const MAX_QUESTION = 600;

interface PressingProps {
  readonly film: Film;
  readonly pressing: ReturnType<typeof useFilmPress>;
}

/** A proposed press with the page's own button for it, or what became of it. */
function ProposalCard({
  film,
  pressing,
  proposal,
}: PressingProps & { readonly proposal: Proposal }) {
  const { t } = useTranslation();
  const now = proposalNow(film, proposal);
  const lang = filmLang(film);
  if (!now) return <p className="film-muted">{t('film.assistant.state.changed')}</p>;

  const { state, count, n } = now;
  const key = pressKey(pressOf(proposal, 0)) ?? '';
  const who = now.who ?? t('film.panel.narrator');
  const label = t(now.label, { count, n });
  let title = <strong>{t('film.strip.scene', { n })}</strong>;
  // The button for the first clip of a scene names the scene itself.
  let of = now.label === 'film.panel.reshoot' ? '' : t('film.redo.ofScene', { n });
  if (proposal.kind === 'LINE') {
    title = <strong>{`${t('film.strip.scene', { n })} · ${who}`}</strong>;
    of = t('film.redo.ofLine', { who, n });
  } else if (proposal.kind === 'LOOK') {
    title = proposal.id ? (
      <strong lang={lang}>{who}</strong>
    ) : (
      <strong>{t('film.all.title')}</strong>
    );
    of = proposal.id ? t('film.redo.ofWho', { who }) : '';
  }
  const pressable = state === 'ready' || state === 'making';
  return (
    <div className="film-proposal">
      <p>
        {title}
        {!pressable && ` · ${label}`}
      </p>
      {proposal.words && (
        <p>
          {proposal.kept && `${t('film.assistant.keeps')} `}
          <span lang={lang}>{`“${proposal.words}”`}</span>
        </p>
      )}
      {state === 'ready' && now.replaces && (
        <p className="film-muted">{t('film.try.lookReplaces')}</p>
      )}
      {pressable ? (
        <PaidButton
          label={state === 'making' ? t('film.assistant.state.making') : label}
          of={of}
          price={pressing.itemPrice(key, now.price)}
          held={pressing.sending}
          sending={pressing.sendingKey === key}
          onPay={(credits) => void pressing.press(pressOf(proposal, credits))}
        />
      ) : (
        <p className="film-muted">{t(`film.assistant.state.${state}`)}</p>
      )}
    </div>
  );
}

function Entry({ film, pressing, entry }: PressingProps & { readonly entry: TalkEntry }) {
  const { t } = useTranslation();
  const said = (
    <>
      <span className="visually-hidden">
        {t(entry.mine ? 'film.assistant.you' : 'film.assistant.it')}{' '}
      </span>
      {entry.text}
    </>
  );
  // Only a reply is read out: not what the member wrote, nor what becomes of a proposal later.
  if (entry.mine) {
    return (
      <p className="film-talk__mine" aria-live="off">
        {said}
      </p>
    );
  }
  return (
    <div className="film-talk__reply">
      <p>{said}</p>
      {entry.dropped && <p className="film-muted">{t('film.assistant.dropped')}</p>}
      {entry.proposals.length > 0 && (
        <div className="film-talk__reply" aria-live="off">
          {entry.proposals.map((proposal) => (
            <ProposalCard
              key={`${proposal.kind}:${proposal.id ?? ''}`}
              film={film}
              pressing={pressing}
              proposal={proposal}
            />
          ))}
        </div>
      )}
    </div>
  );
}

interface FilmAssistantProps extends PressingProps {
  readonly talk: FilmTalk;
  /** The index of the scene the member picked, `null` for the whole film. */
  readonly picked: number | null;
}

/** Answers questions about the film and proposes presses; nothing runs before one is pressed. */
export function FilmAssistant({ film, pressing, talk, picked }: FilmAssistantProps) {
  const { t } = useTranslation();
  const log = useRef<HTMLDivElement>(null);
  const field = useRef<HTMLTextAreaElement>(null);
  const { entries, running, unanswered } = talk;
  const scene = picked === null ? undefined : film.scenes[picked];

  // The newest entry stays in sight; the focus is left where it is.
  useEffect(() => {
    if (log.current) log.current.scrollTop = log.current.scrollHeight;
  }, [entries, running, unanswered]);

  const submit = (event: FormEvent | KeyboardEvent) => {
    event.preventDefault();
    talk.ask(scene?.id);
    field.current?.focus();
  };
  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    const { key, shiftKey } = event;
    if (isSubmitKey({ key, shiftKey, isComposing: event.nativeEvent.isComposing })) submit(event);
  };
  return (
    <section className="film-assistant" aria-labelledby="film-assistant-title">
      <div className="film-assistant__head">
        <h2 id="film-assistant-title">{t('film.assistant.title')}</h2>
        <span className="film-chip">{t('film.assistant.free')}</span>
      </div>
      {/* It scrolls, so the keyboard must reach it. */}
      <div
        ref={log}
        className="film-talk"
        role="log"
        aria-label={t('film.assistant.talk')}
        tabIndex={0}
      >
        {entries.length === 0 && <p className="film-muted">{t('film.assistant.start')}</p>}
        {entries.map((entry) => (
          <Entry key={entry.id} film={film} pressing={pressing} entry={entry} />
        ))}
        {running && <p className="film-muted">{t('film.assistant.answering')}</p>}
        {unanswered && (
          <div className="film-talk__reply">
            <p>{talk.problem ?? t('film.assistant.unanswered')}</p>
            <button
              type="button"
              className="cortex-btn cortex-btn--secondary film-btn"
              onClick={() => {
                talk.askAgain();
                field.current?.focus();
              }}
            >
              {t('film.assistant.again')}
            </button>
          </div>
        )}
      </div>
      <form className="film-assistant__ask" onSubmit={submit}>
        <label htmlFor="film-ask">
          {scene
            ? t('film.assistant.aboutScene', { n: scene.position })
            : t('film.assistant.aboutFilm')}
        </label>
        <textarea
          ref={field}
          id="film-ask"
          className="film-field"
          rows={2}
          maxLength={MAX_QUESTION}
          placeholder={t('film.assistant.placeholder')}
          aria-describedby="film-ask-help"
          value={talk.question}
          onChange={(event) => talk.setQuestion(event.target.value)}
          onKeyDown={onKeyDown}
        />
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary film-btn"
          aria-disabled={running || !talk.question.trim()}
        >
          {t('film.assistant.send')}
        </button>
        <p id="film-ask-help" className="film-muted">
          {t('film.assistant.proposes')} {t('film.assistant.sent')}
        </p>
      </form>
    </section>
  );
}
