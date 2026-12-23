import type { ChatMemoryFact } from '@flow-cortex/api-client';
import { strippedLength } from '@flow-cortex/ui-kit';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { fieldErrorsFrom } from '../../auth/useAuth';
import { chatProblem } from '../chatProblem';
import { FACT_TOPICS, type FactTopic } from './factTopics';
import { useEditFact } from './useChatMemory';

/** Match the backend, which counts code points of the stripped text. */
const MAX_LABEL = 80;
const MAX_VALUE = 300;

const wrongLength = (text: string, max: number) => {
  const length = strippedLength(text);
  return length === 0 || length > max;
};

/** Rewrites one fact in place; the server keeps the text it replaces as an earlier version. */
export function FactForm({ fact, onClose }: Readonly<{ fact: ChatMemoryFact; onClose: () => void }>) {
  const { t } = useTranslation();
  const id = useId();
  const valueRef = useRef<HTMLTextAreaElement>(null);
  const [topic, setTopic] = useState<FactTopic>(fact.topic ?? 'other');
  const [label, setLabel] = useState(fact.label ?? '');
  const [value, setValue] = useState(fact.value ?? '');
  const save = useEditFact();
  const labelWrong = wrongLength(label, MAX_LABEL);
  const valueWrong = wrongLength(value, MAX_VALUE);
  const refused = Object.values(fieldErrorsFrom(save.error));

  useEffect(() => valueRef.current?.focus(), []);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (labelWrong || valueWrong || save.isPending) return;
    save.mutate({ id: fact.id ?? '', edit: { topic, label, value } }, { onSuccess: onClose });
  };

  return (
    <form className="chat-edit chat-memory__form" onSubmit={submit}>
      <label className="chat-field__label" htmlFor={`${id}-topic`}>
        {t('chat.memory.edit.topic')}
      </label>
      <select
        id={`${id}-topic`}
        className="chat-edit__input"
        value={topic}
        onChange={(event) => setTopic(event.target.value as FactTopic)}
      >
        {FACT_TOPICS.map((name) => (
          <option key={name} value={name}>
            {t(`chat.memory.topics.${name}`)}
          </option>
        ))}
      </select>
      <label className="chat-field__label" htmlFor={`${id}-label`}>
        {t('chat.memory.edit.label')}
      </label>
      <input
        id={`${id}-label`}
        className="chat-edit__input"
        value={label}
        aria-invalid={labelWrong || undefined}
        aria-describedby={labelWrong ? `${id}-label-error` : undefined}
        onChange={(event) => setLabel(event.target.value)}
      />
      {labelWrong && (
        <p id={`${id}-label-error`} className="form-error">
          {t('chat.memory.edit.length', { max: MAX_LABEL })}
        </p>
      )}
      <label className="chat-field__label" htmlFor={`${id}-value`}>
        {t('chat.memory.edit.value')}
      </label>
      <textarea
        ref={valueRef}
        id={`${id}-value`}
        className="chat-edit__input"
        rows={3}
        value={value}
        aria-invalid={valueWrong || undefined}
        aria-describedby={valueWrong ? `${id}-value-error` : undefined}
        onChange={(event) => setValue(event.target.value)}
      />
      {valueWrong && (
        <p id={`${id}-value-error`} className="form-error">
          {t('chat.memory.edit.length', { max: MAX_VALUE })}
        </p>
      )}
      {save.isError && (
        <p role="alert" className="form-error">
          {refused.length > 0 ? refused.join(' ') : chatProblem(save.error, t).message}
        </p>
      )}
      <div className="chat-edit__row">
        <button type="button" className="chat-button" disabled={save.isPending} onClick={onClose}>
          {t('chat.memory.edit.cancel')}
        </button>
        <button
          type="submit"
          className="chat-button chat-button--primary"
          disabled={labelWrong || valueWrong || save.isPending}
        >
          {save.isPending ? t('chat.memory.edit.saving') : t('chat.memory.edit.save')}
        </button>
      </div>
    </form>
  );
}
