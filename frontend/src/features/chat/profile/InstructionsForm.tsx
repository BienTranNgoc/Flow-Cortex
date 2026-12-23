import { strippedLength } from '@flow-cortex/ui-kit';
import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { chatProblem } from '../chatProblem';
import { useSaveInstructions } from './useMemberProfile';

/** Matches the backend, which counts code points of the stripped text. */
export const MAX_INSTRUCTIONS_LENGTH = 1500;

/** What the member wants the assistant to keep in mind; saving an empty box removes it. */
export function InstructionsForm({ saved }: Readonly<{ saved: string }>) {
  const { t } = useTranslation();
  const inputId = useId();
  const hintId = useId();
  const counterId = useId();
  const [draft, setDraft] = useState(saved);
  const save = useSaveInstructions();
  const length = strippedLength(draft);
  const over = length > MAX_INSTRUCTIONS_LENGTH;
  const changed = draft.trim() !== saved;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (over || !changed || save.isPending) return;
    // What was typed since the press is not saved yet, so only the text sent gives way to the stored one.
    save.mutate(draft, {
      onSuccess: ({ text }) => setDraft((current) => (current === draft ? text : current)),
    });
  };

  return (
    <form className="chat-edit" onSubmit={submit}>
      <label className="chat-field__label" htmlFor={inputId}>
        {t('chat.profile.instructions.label')}
      </label>
      <p id={hintId} className="chat-profile__hint">
        {t('chat.profile.instructions.hint')}
      </p>
      <textarea
        id={inputId}
        className="chat-edit__input"
        rows={5}
        value={draft}
        placeholder={t('chat.profile.instructions.placeholder')}
        aria-describedby={`${hintId} ${counterId}`}
        aria-invalid={over || undefined}
        onChange={(event) => {
          setDraft(event.target.value);
          if (!save.isPending) save.reset();
        }}
      />
      <div className="chat-edit__row">
        <span id={counterId} className={over ? 'chat-counter chat-counter--over' : 'chat-counter'}>
          {over
            ? t('chat.profile.instructions.over', { max: MAX_INSTRUCTIONS_LENGTH })
            : t('chat.composer.counter', { length, max: MAX_INSTRUCTIONS_LENGTH })}
        </span>
        <button
          type="submit"
          className="chat-button chat-button--primary"
          disabled={over || !changed || save.isPending}
        >
          {save.isPending ? t('chat.profile.saving') : t('chat.profile.save')}
        </button>
      </div>
      {save.isSuccess && !changed && (
        <output className="chat-profile__hint">
          {t(saved === '' ? 'chat.profile.instructions.removed' : 'chat.profile.instructions.saved')}
        </output>
      )}
      {save.isError && (
        <p role="alert" className="form-error">
          {chatProblem(save.error, t).message}
        </p>
      )}
    </form>
  );
}
