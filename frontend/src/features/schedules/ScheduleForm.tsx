import type { ScheduleResponse, WorkflowInputField } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useMemo, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import {
  answerErrors,
  initialAnswers,
  isFormStale,
  missingFields,
  valuesOf,
  type Answers,
} from '../workflow/inputForm/inputForm';
import { InputFormFields } from '../workflow/inputForm/InputFormFields';
import { scheduleProblem, type ScheduleField, type ScheduleProblem } from './errorMap';
import {
  DAYS_OF_MONTH,
  FREQUENCIES,
  TIME_OPTIONS,
  WEEKDAYS,
  buildPayload,
  formFromSchedule,
  overInputLimit,
  timeZoneOptions,
  type Frequency,
  type ScheduleFormValues,
  type Weekday,
} from './schedulePanelRules';
import type { ScheduleReports } from './ScheduleSummary';
import { useSetSchedule } from './useSchedules';
import './schedules.css';

interface ScheduleFormProps extends ScheduleReports {
  readonly workflowId: string;
  /** The saved schedule the fields start from, or `null` for the empty form. */
  readonly schedule: ScheduleResponse | null;
  /** The workflow's input form; empty for a workflow whose runs take one text. */
  readonly fields?: readonly WorkflowInputField[];
}

/** Shown under its field while the server names it; other fields keep what the member typed. */
function FieldError({ id, message }: Readonly<{ id: string; message: string | undefined }>) {
  return message ? (
    <p id={id} role="alert" className="sched-error">
      {message}
    </p>
  ) : null;
}

/** The create-or-replace form of one workflow's schedule. */
export function ScheduleForm({
  workflowId,
  schedule,
  fields = [],
  onProblem,
  onClear,
}: Readonly<ScheduleFormProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const save = useSetSchedule(workflowId);
  const [typed, setTyped] = useState<Answers>({});
  const answers = { ...initialAnswers(fields, schedule?.values ?? undefined), ...typed };
  const [refused, setRefused] = useState<Record<string, string>>({});
  const answersId = useId();
  const [values, setValues] = useState<ScheduleFormValues>(() => formFromSchedule(schedule));
  const [fieldErrors, setFieldErrors] = useState<Partial<Record<ScheduleField, string>>>({});
  const ids = {
    frequency: useId(),
    dayOfWeek: useId(),
    dayOfMonth: useId(),
    time: useId(),
    timezone: useId(),
    input: useId(),
  };
  const zones = useMemo(() => timeZoneOptions(values.timezone), [values.timezone]);
  const tooLong = overInputLimit(values.input);

  function change(patch: Partial<ScheduleFormValues>) {
    setValues((current) => ({ ...current, ...patch }));
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    if (tooLong || save.isPending) return;
    setFieldErrors({});
    onClear();
    const missing = missingFields(fields, answers);
    setRefused(Object.fromEntries(missing.map((key) => [key, t('workflow.form.required')])));
    if (missing.length > 0) return;
    const body = buildPayload(values, fields.length > 0 ? valuesOf(fields, answers) : null);
    const attempt = () =>
      save.mutate(body, {
        onError: (error) => {
          const problem: ScheduleProblem = scheduleProblem(error, 'save', t);
          setFieldErrors(problem.fields);
          setRefused(answerErrors(error));
          if (isFormStale(error, fields)) {
            void queryClient.invalidateQueries({ queryKey: ['workflows', workflowId] });
          }
          onProblem(problem, attempt);
        },
      });
    attempt();
  }

  return (
    <form className="sched-form" onSubmit={submit} noValidate>
      <div className="sched-form__grid">
        <div className="sched-field">
          <label htmlFor={ids.frequency}>{t('schedules.form.frequency')}</label>
          <select
            id={ids.frequency}
            className="sched-select"
            value={values.frequency}
            aria-invalid={Boolean(fieldErrors.frequency)}
            onChange={(event) => change({ frequency: event.target.value as Frequency })}
          >
            {FREQUENCIES.map((frequency) => (
              <option key={frequency} value={frequency}>
                {t(`schedules.frequency.${frequency}`)}
              </option>
            ))}
          </select>
          <FieldError id={`${ids.frequency}-error`} message={fieldErrors.frequency} />
        </div>
        {values.frequency === 'weekly' && (
          <div className="sched-field">
            <label htmlFor={ids.dayOfWeek}>{t('schedules.form.dayOfWeek')}</label>
            <select
              id={ids.dayOfWeek}
              className="sched-select"
              value={values.dayOfWeek}
              aria-invalid={Boolean(fieldErrors.dayOfWeek)}
              onChange={(event) => change({ dayOfWeek: event.target.value as Weekday })}
            >
              {WEEKDAYS.map((day) => (
                <option key={day} value={day}>
                  {t(`schedules.weekday.${day}`)}
                </option>
              ))}
            </select>
            <FieldError id={`${ids.dayOfWeek}-error`} message={fieldErrors.dayOfWeek} />
          </div>
        )}
        {values.frequency === 'monthly' && (
          <div className="sched-field">
            <label htmlFor={ids.dayOfMonth}>{t('schedules.form.dayOfMonth')}</label>
            <select
              id={ids.dayOfMonth}
              className="sched-select"
              value={values.dayOfMonth}
              aria-invalid={Boolean(fieldErrors.dayOfMonth)}
              onChange={(event) => change({ dayOfMonth: Number(event.target.value) })}
            >
              {DAYS_OF_MONTH.map((day) => (
                <option key={day} value={day}>
                  {day}
                </option>
              ))}
            </select>
            <FieldError id={`${ids.dayOfMonth}-error`} message={fieldErrors.dayOfMonth} />
          </div>
        )}
        <div className="sched-field">
          <label htmlFor={ids.time}>{t('schedules.form.time')}</label>
          <select
            id={ids.time}
            className="sched-select"
            value={values.time}
            aria-invalid={Boolean(fieldErrors.time)}
            onChange={(event) => change({ time: event.target.value })}
          >
            {TIME_OPTIONS.map((time) => (
              <option key={time} value={time}>
                {time}
              </option>
            ))}
          </select>
          <FieldError id={`${ids.time}-error`} message={fieldErrors.time} />
        </div>
        <div className="sched-field">
          <label htmlFor={ids.timezone}>{t('schedules.form.timezone')}</label>
          <select
            id={ids.timezone}
            className="sched-select"
            value={values.timezone}
            aria-invalid={Boolean(fieldErrors.timezone)}
            onChange={(event) => change({ timezone: event.target.value })}
          >
            {zones.map((zone) => (
              <option key={zone} value={zone}>
                {zone}
              </option>
            ))}
          </select>
          <FieldError id={`${ids.timezone}-error`} message={fieldErrors.timezone} />
        </div>
      </div>
      {fields.length > 0 ? (
        <InputFormFields
          fields={fields}
          idPrefix={answersId}
          answers={answers}
          errors={refused}
          readOnly={save.isPending}
          onChange={(key, answer) => {
            setTyped((current) => ({ ...current, [key]: answer }));
            setRefused((shown) =>
              Object.fromEntries(Object.entries(shown).filter(([name]) => name !== key)),
            );
          }}
        />
      ) : (
        <div className="sched-field">
          <label htmlFor={ids.input}>{t('schedules.form.input')}</label>
          <textarea
            id={ids.input}
            className="sched-textarea"
            rows={4}
            value={values.input}
            aria-invalid={tooLong || Boolean(fieldErrors.input)}
            aria-describedby={`${ids.input}-count`}
            onChange={(event) => change({ input: event.target.value })}
          />
          <p id={`${ids.input}-count`} className="sched-counter" aria-live="polite">
            {t('schedules.form.counter', { count: values.input.length })}
          </p>
          <FieldError
            id={`${ids.input}-error`}
            message={tooLong ? t('schedules.form.tooLong') : fieldErrors.input}
          />
        </div>
      )}
      <label className="sched-check">
        <input
          type="checkbox"
          checked={values.acknowledgeCost}
          onChange={(event) => change({ acknowledgeCost: event.target.checked })}
        />
        <span>{t('schedules.form.acknowledge')}</span>
      </label>
      <label className="sched-check">
        <input
          type="checkbox"
          role="switch"
          checked={values.active}
          onChange={(event) => change({ active: event.target.checked })}
        />
        <span>{t('schedules.form.active')}</span>
      </label>
      <div className="sched-actions">
        <button
          type="submit"
          className="sched-btn sched-btn--primary"
          disabled={save.isPending}
          aria-busy={save.isPending}
        >
          {t(save.isPending ? 'schedules.form.saving' : 'schedules.form.save')}
        </button>
      </div>
    </form>
  );
}
