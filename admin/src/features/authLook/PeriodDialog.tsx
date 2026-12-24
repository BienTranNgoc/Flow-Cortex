import {
  authHeaders,
  createAuthLookPeriod,
  updateAuthLookPeriod,
  type AuthLookPeriod,
} from '@flow-cortex/api-client';
import { useId, useRef, useState, type FormEvent, type Ref } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../app/useModalDialog';
import { blockStrayEnter, useSingleSend } from './dialogGuard';
import type { FormDraft } from './draft';
import { FailureNotice } from './FailureNotice';
import {
  checkTimes,
  endReading,
  formatAt,
  formatClock,
  formatDay,
  fromVnInput,
  readRefusal,
  toVnInput,
  type Refusal,
  type TimeProblem,
  type TimeProblems,
} from './schedule';
import { useReloadSchedule, useScheduleWrite } from './useAuthLookSchedule';

interface PeriodDialogProps {
  readonly draft: FormDraft;
  /** The live period as the page last read it; turning another look on now ends it. */
  readonly live: AuthLookPeriod | null;
  /** The server's clock. */
  readonly now: () => number;
  /** The values come back from a save that the end of the session cut off. */
  readonly restored: boolean;
  readonly onSaved: (message: string) => void;
  readonly onClose: () => void;
}

interface TimeFieldProps {
  readonly label: string;
  readonly inputRef: Ref<HTMLInputElement>;
  readonly value: string;
  readonly error: string | undefined;
  readonly disabled: boolean;
  readonly onChange: (value: string) => void;
}

/** A Vietnam-time input, with the value read back in words and its refusal. */
function TimeField({
  label,
  inputRef,
  value,
  error,
  disabled,
  onChange,
}: Readonly<TimeFieldProps>) {
  const { t } = useTranslation();
  const id = useId();
  const ms = fromVnInput(value);
  return (
    <div className="cortex-admin-field">
      <label htmlFor={id}>{label}</label>
      <input
        id={id}
        ref={inputRef}
        type="datetime-local"
        value={value}
        disabled={disabled}
        aria-invalid={error ? true : undefined}
        aria-describedby={`${id}-reading${error ? ` ${id}-error` : ''}`}
        onChange={(event) => onChange(event.target.value)}
      />
      <span id={`${id}-reading`} className="auth-look-muted">
        {ms === null
          ? t('authLook.form.zone')
          : t('authLook.form.reading', { time: formatClock(ms), date: formatDay(ms) })}
      </span>
      {error && (
        <p id={`${id}-error`} role="alert" className="cortex-admin-form-error">
          {error}
        </p>
      )}
    </div>
  );
}

/** Turns a look on now, schedules it, or moves the end of a period. */
export function PeriodDialog({
  draft,
  live,
  now,
  restored,
  onSaved,
  onClose,
}: Readonly<PeriodDialogProps>) {
  const { t } = useTranslation();
  const id = useId();
  const dialogRef = useModalDialog();
  const startRef = useRef<HTMLInputElement>(null);
  const endRef = useRef<HTMLInputElement>(null);
  const [start, setStart] = useState(draft.start);
  const [end, setEnd] = useState(draft.end);
  const [period, setPeriod] = useState(draft.period);
  const [problems, setProblems] = useState<TimeProblems>({});
  const [refusal, setRefusal] = useState<Refusal | null>(restored ? { kind: 'session' } : null);
  const write = useScheduleWrite();
  const reload = useReloadSchedule();
  const single = useSingleSend();
  const pending = write.isPending;

  const { mode, look } = draft;
  const lookName = t(`authLook.looks.${look}.name`);
  const replaced = mode === 'now' && live && live.look !== look ? live : null;
  const fixedStart = () => (period ? Date.parse(period.startsAt) : now());
  const check = () =>
    checkTimes(mode === 'plan' ? { value: start } : null, fixedStart(), end, now());

  const overlap = refusal?.kind === 'overlap' ? refusal.period : null;
  const overlapField =
    overlap && mode === 'plan' && Date.parse(overlap.startsAt) <= (fromVnInput(start) ?? 0)
      ? 'start'
      : 'end';
  const stuck =
    refusal?.kind === 'stale' || refusal?.kind === 'changed' || refusal?.kind === 'unconfirmed';

  const problemText = (problem: TimeProblem) =>
    t(`authLook.errors.${problem}`, { time: formatAt(now()) });

  const errorOf = (field: 'start' | 'end'): string | undefined => {
    const problem = problems[field];
    if (problem) return problemText(problem);
    if (refusal?.kind === 'field' && refusal.field === field) return problemText(refusal.problem);
    if (!overlap || overlapField !== field) return undefined;
    return t(
      Date.parse(overlap.startsAt) <= now()
        ? 'authLook.errors.overlap'
        : 'authLook.errors.overlapFrom',
      {
        look: t(`authLook.looks.${overlap.look}.name`),
        start: formatAt(overlap.startsAt),
        end: formatAt(overlap.endsAt),
      },
    );
  };

  const summary = () => {
    const endMs = fromVnInput(end);
    if (endMs === null || Object.keys(check()).length > 0) return null;
    const startMs = mode === 'plan' ? (fromVnInput(start) ?? 0) : fixedStart();
    const reading = endReading(endMs);
    return t('authLook.form.summary', {
      look: lookName,
      from: startMs <= now() ? t('authLook.form.fromNow') : formatAt(startMs),
      until: t(reading.wholeDay ? 'authLook.form.untilDay' : 'authLook.form.untilTime', {
        value: reading.value,
      }),
    });
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (pending || stuck) return;
    const found = check();
    setProblems(found);
    setRefusal(null);
    if (found.start || found.end) {
      (found.start ? startRef : endRef).current?.focus();
      return;
    }
    if (!single.claim()) return;
    const endsAt = new Date(fromVnInput(end) ?? 0).toISOString();
    write.mutate(
      {
        draft: { mode, look, start, end, ...(period ? { period } : {}) },
        send: () =>
          period
            ? updateAuthLookPeriod(period.id, { endsAt, version: period.version }, authHeaders())
            : createAuthLookPeriod(
                {
                  look,
                  startsAt:
                    mode === 'plan' ? new Date(fromVnInput(start) ?? 0).toISOString() : null,
                  endsAt,
                  replaceLive: replaced !== null,
                },
                authHeaders(),
              ),
      },
      {
        onSuccess: () => {
          onSaved(
            t(`authLook.saved.${mode}`, {
              look: lookName,
              start: formatAt(fromVnInput(start) ?? now()),
              end: formatAt(endsAt),
            }),
          );
          dialogRef.current?.close();
        },
        onError: (error) => setRefusal(readRefusal(error)),
        onSettled: single.release,
      },
    );
  };

  const edit = (set: (value: string) => void, value: string) => {
    set(value);
    setProblems({});
    setRefusal((current) =>
      (['field', 'overlap', 'session'] as Refusal['kind'][]).includes(current?.kind ?? 'other')
        ? null
        : current,
    );
  };

  const take = () => {
    if (refusal?.kind !== 'stale') return;
    const latest = refusal.period;
    setPeriod({ id: latest.id, version: latest.version, startsAt: latest.startsAt });
    setEnd(toVnInput(Date.parse(latest.endsAt)));
    setRefusal(null);
    endRef.current?.focus();
  };

  const sentence = summary();

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog auth-look-dialog"
      aria-labelledby={`${id}-title`}
      onClose={onClose}
      onKeyDown={blockStrayEnter}
      onCancel={(event) => {
        // A sent change cannot be taken back, so Esc must not look like it abandons one.
        if (pending) event.preventDefault();
      }}
    >
      <form className="auth-look-dialog__form" onSubmit={submit} noValidate>
        <div className="auth-look-dialog__body">
          <h2 id={`${id}-title`}>{t(`authLook.form.title.${mode}`, { look: lookName })}</h2>
          {replaced && (
            <p className="auth-look-warning">
              {t('authLook.form.replaces', { look: t(`authLook.looks.${replaced.look}.name`) })}
            </p>
          )}
          {mode === 'plan' ? (
            <TimeField
              label={t('authLook.form.start')}
              inputRef={startRef}
              value={start}
              error={errorOf('start')}
              disabled={pending}
              onChange={(value) => edit(setStart, value)}
            />
          ) : (
            <div className="cortex-admin-field">
              <span className="auth-look-label">{t('authLook.form.start')}</span>
              <span>
                {t(mode === 'now' ? 'authLook.form.startNow' : 'authLook.form.startFixed', {
                  time: formatAt(fixedStart()),
                })}
              </span>
            </div>
          )}
          <TimeField
            label={t('authLook.form.end')}
            inputRef={endRef}
            value={end}
            error={errorOf('end')}
            disabled={pending}
            onChange={(value) => edit(setEnd, value)}
          />
          <p className="auth-look-summary" aria-live="polite" hidden={!sentence}>
            {sentence}
          </p>
          {refusal && (
            <FailureNotice
              refusal={refusal}
              onTake={take}
              onReload={() => {
                void reload();
                dialogRef.current?.close();
              }}
            />
          )}
        </div>
        <div className="auth-look-dialog__actions">
          <button
            type="button"
            className="cortex-admin-btn"
            disabled={pending}
            onClick={() => dialogRef.current?.close()}
          >
            {t('authLook.form.cancel')}
          </button>
          <button
            type="submit"
            className="cortex-admin-btn cortex-admin-btn--primary"
            disabled={pending || stuck}
          >
            {t(pending ? 'authLook.form.saving' : 'authLook.form.save')}
          </button>
        </div>
      </form>
    </dialog>
  );
}
