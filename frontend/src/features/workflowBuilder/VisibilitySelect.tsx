import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import type { SetVisibilityRequest } from '@flow-cortex/api-client';
import { mapRefusal, type Refusal } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import './VisibilitySelect.css';
import { useWorkflowVisibility, visibilityBody } from './useWorkflowVisibility';

type Choice = SetVisibilityRequest['visibility'];

const CHOICES: readonly Choice[] = ['private', 'unlisted', 'public'];

interface VisibilitySelectProps {
  readonly workflowId: string;
  /** The stored choice; the group shows it again after a refusal. */
  readonly visibility: Choice;
  /** The stored link expiry, an ISO instant. */
  readonly expiresAt?: string | null;
}

const pad = (n: number) => String(n).padStart(2, '0');

/** An instant as the `datetime-local` field reads it, in the viewer's own zone. */
function toLocalValue(iso: string | null | undefined): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** Private, Unlisted or Public for the workflow; the expiry belongs to Unlisted only. */
export function VisibilitySelect({
  workflowId,
  visibility,
  expiresAt,
}: Readonly<VisibilitySelectProps>) {
  const { t } = useTranslation();
  const mutation = useWorkflowVisibility(workflowId);
  const [choice, setChoice] = useState<Choice>(visibility);
  const [expiry, setExpiry] = useState(toLocalValue(expiresAt));
  const [clientError, setClientError] = useState(false);
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const [saved, setSaved] = useState(false);
  const name = useId();
  const expiryId = useId();
  const errorId = useId();

  const expiryRefusal = refusal?.fields.find((field) => field.field === 'expiresAt');
  const otherRefusal = expiryRefusal ? null : refusal;
  const showExpiry = choice === 'unlisted' || Boolean(expiryRefusal);
  const expiryInvalid = clientError || Boolean(expiryRefusal);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (mutation.isPending) return;
    setSaved(false);
    setRefusal(null);
    const when = choice === 'unlisted' && expiry ? new Date(expiry) : null;
    // Not `<= now`: an unparseable date is NaN, and every comparison with NaN is false, so it must fail here.
    if (when && !(when.getTime() > Date.now())) {
      setClientError(true);
      return;
    }
    setClientError(false);
    const body = visibilityBody(
      { visibility, expiresAt },
      { visibility: choice, expiresAt: when ? when.toISOString() : null },
    );
    if (!body) return;
    try {
      await mutation.mutateAsync(body);
      setSaved(true);
    } catch (error) {
      setRefusal(mapRefusal('loadWorkflow', error));
      setChoice(visibility);
    }
  };

  return (
    <form className="wb-visibility" onSubmit={(event) => void submit(event)} noValidate>
      <fieldset>
        <legend>{t('workflowBuilder.visibility.legend')}</legend>
        {CHOICES.map((value) => (
          <label key={value} className="wb-visibility__option">
            <input
              type="radio"
              name={name}
              value={value}
              checked={choice === value}
              onChange={() => {
                setChoice(value);
                setClientError(false);
              }}
            />
            <span>{t(`workflowBuilder.visibility.${value}`)}</span>
            <span className="wb-visibility__effect">
              {t(`workflowBuilder.visibility.${value}Effect`)}
            </span>
          </label>
        ))}
      </fieldset>
      {showExpiry && (
        <div className="wb-visibility__expiry">
          <label htmlFor={expiryId}>{t('workflowBuilder.visibility.expiresLabel')}</label>
          <input
            id={expiryId}
            type="datetime-local"
            value={expiry}
            onChange={(event) => {
              setExpiry(event.target.value);
              setClientError(false);
            }}
            aria-invalid={expiryInvalid || undefined}
            aria-describedby={expiryInvalid ? errorId : undefined}
          />
          {clientError ? (
            <p id={errorId} role="alert" className="wb-refusal">
              {t('workflowBuilder.errors.expiresAt')}
            </p>
          ) : (
            <RefusalLine refusal={expiryRefusal} id={errorId} />
          )}
        </div>
      )}
      <RefusalLine refusal={otherRefusal} />
      <button
        type="submit"
        disabled={mutation.isPending}
        aria-busy={mutation.isPending || undefined}
      >
        {mutation.isPending
          ? t('workflowBuilder.visibility.applying')
          : t('workflowBuilder.visibility.apply')}
      </button>
      <output className="wb-visibility__status">
        {saved ? t('workflowBuilder.visibility.saved') : ''}
      </output>
    </form>
  );
}
