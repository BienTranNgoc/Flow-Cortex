import type { ChatMemberAnswers } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import {
  AI_LEVELS,
  CONTENT_TYPES,
  INDUSTRIES,
  USAGE_TYPES,
} from '../../onboarding/onboardingVocabulary';
import { chatProblem } from '../chatProblem';
import { useSaveAnswers } from './useMemberProfile';

/** The onboarding questions the assistant is told the answers of, by their number in the quiz. */
const QUESTIONS = [
  { field: 'aiLevel', quiz: 'q3', options: AI_LEVELS, many: false },
  { field: 'industries', quiz: 'q4', options: INDUSTRIES, many: true },
  { field: 'contentTypes', quiz: 'q5', options: CONTENT_TYPES, many: true },
  { field: 'usageType', quiz: 'q6', options: USAGE_TYPES, many: false },
] as const;

type Field = (typeof QUESTIONS)[number]['field'];
type Picks = Record<Field, readonly string[]>;

const picksOf = (answers: ChatMemberAnswers): Picks => ({
  aiLevel: answers.aiLevel ? [answers.aiLevel] : [],
  industries: answers.industries ?? [],
  contentTypes: answers.contentTypes ?? [],
  usageType: answers.usageType ? [answers.usageType] : [],
});

/** The stored onboarding answers with a way to change them in place. */
export function AnswersSection({ answers }: Readonly<{ answers: ChatMemberAnswers }>) {
  const { t } = useTranslation();
  const [editing, setEditing] = useState(false);
  const editRef = useRef<HTMLButtonElement>(null);
  const wasEditing = useRef(false);
  const picks = picksOf(answers);

  useEffect(() => {
    if (wasEditing.current && !editing) editRef.current?.focus();
    wasEditing.current = editing;
  }, [editing]);

  if (editing) return <AnswersForm saved={picks} onClose={() => setEditing(false)} />;
  return (
    <>
      <dl className="chat-profile__answers">
        {QUESTIONS.map(({ field, quiz }) => (
          <div key={field}>
            <dt>{t(`onboarding.quiz.${quiz}.title`)}</dt>
            <dd>
              {picks[field].map((value) => t(`onboarding.quiz.${quiz}.options.${value}`)).join(', ') ||
                t('chat.profile.answers.none')}
            </dd>
          </div>
        ))}
      </dl>
      <div>
        <button ref={editRef} type="button" className="chat-button" onClick={() => setEditing(true)}>
          {t('chat.profile.answers.edit')}
        </button>
      </div>
    </>
  );
}

function AnswersForm({ saved, onClose }: Readonly<{ saved: Picks; onClose: () => void }>) {
  const { t } = useTranslation();
  const name = useId();
  const formRef = useRef<HTMLFormElement>(null);
  const [picks, setPicks] = useState(saved);
  const save = useSaveAnswers();

  useEffect(() => {
    formRef.current?.querySelector('input')?.focus();
  }, []);

  const pick = (field: Field, value: string, many: boolean) =>
    setPicks((current) => {
      const chosen = current[field];
      if (!many) return { ...current, [field]: [value] };
      const next = chosen.includes(value) ? chosen.filter((item) => item !== value) : [...chosen, value];
      return { ...current, [field]: next };
    });

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (save.isPending) return;
    // Only what the vocabulary offers is sent, so the types hold and a retired stored value cannot fail the save.
    const chosen = <T extends string>(options: readonly T[], field: Field) =>
      options.filter((option) => picks[field].includes(option));
    const industries = chosen(INDUSTRIES, 'industries');
    const contentTypes = chosen(CONTENT_TYPES, 'contentTypes');
    save.mutate(
      {
        aiLevel: chosen(AI_LEVELS, 'aiLevel')[0] ?? null,
        industries: industries.length > 0 ? industries : null,
        contentTypes: contentTypes.length > 0 ? contentTypes : null,
        usageType: chosen(USAGE_TYPES, 'usageType')[0] ?? null,
      },
      { onSuccess: onClose },
    );
  };

  return (
    <form ref={formRef} className="chat-edit" onSubmit={submit}>
      {QUESTIONS.map(({ field, quiz, options, many }) => (
        <fieldset key={field} className="chat-profile__choices">
          <legend>{t(`onboarding.quiz.${quiz}.title`)}</legend>
          {options.map((value) => (
            <label key={value}>
              <input
                type={many ? 'checkbox' : 'radio'}
                name={`${name}-${field}`}
                checked={picks[field].includes(value)}
                onChange={() => pick(field, value, many)}
              />
              {t(`onboarding.quiz.${quiz}.options.${value}`)}
            </label>
          ))}
        </fieldset>
      ))}
      {save.isError && (
        <p role="alert" className="form-error">
          {chatProblem(save.error, t).message}
        </p>
      )}
      <div className="chat-edit__row">
        <button type="button" className="chat-button" disabled={save.isPending} onClick={onClose}>
          {t('chat.profile.cancel')}
        </button>
        <button type="submit" className="chat-button chat-button--primary" disabled={save.isPending}>
          {save.isPending ? t('chat.profile.saving') : t('chat.profile.save')}
        </button>
      </div>
    </form>
  );
}
