import type { StartRunRequest, WorkflowInputField } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useTransitionNavigate } from '../../../app/useTransitionNavigate';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { invalidateBalance } from '../../credits/useBalance';
import { imageUploadName } from '../imageUploadName';
import { startProblem, type IncompleteWorkflow } from '../startProblem';
import { uploadFile } from '../uploadFile';
import { useCreateUploadMutation, useStartRunMutation } from '../useWorkflows';
import {
  answerErrors,
  FILE_RULES,
  initialAnswers,
  isFormStale,
  missingFields,
  valuesOf,
  type Answers,
  type FileMode,
  type FormValues,
} from './inputForm';
import { InputFormFields } from './InputFormFields';

type Phase = { kind: 'uploading'; percent: number } | { kind: 'starting' };
type Failure =
  | { kind: 'alert'; message: string }
  | { kind: 'credits'; message: string; resend: StartRunRequest | null };

interface FieldsStartFormProps {
  readonly workflowId: string;
  readonly fields: readonly WorkflowInputField[];
  readonly fileMode: FileMode;
  readonly disabled: boolean;
  readonly onIncomplete: (problem: IncompleteWorkflow | null) => void;
}

/**
 * Start form of a workflow with an input form. Pressing Start uploads each picked file once, then starts the run;
 * a refused answer is shown at its field. When the form changed since the page loaded, the page reads it again.
 */
export function FieldsStartForm({
  workflowId,
  fields,
  fileMode,
  disabled,
  onIncomplete,
}: Readonly<FieldsStartFormProps>) {
  const { t } = useTranslation();
  const { go } = useTransitionNavigate();
  const queryClient = useQueryClient();
  const createUpload = useCreateUploadMutation();
  const startRun = useStartRunMutation(workflowId);
  // Only what was typed is kept, so a form read again keeps it and fills in a new field's default.
  const [typed, setTyped] = useState<Answers>({});
  const answers = { ...initialAnswers(fields), ...typed };
  const [files, setFiles] = useState<Record<string, File | undefined>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [phase, setPhase] = useState<Phase | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  const busy = useRef(false);
  /** A file that reached the store is not sent again when only the start is repeated. */
  const uploaded = useRef(new Map<File, string>());

  // A run started from here still starts after the member left, but must not pull them back to it.
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const refuse = (refused: Record<string, string>) => {
    setErrors(refused);
    const first = fields.find((field) => refused[field.key]);
    if (first) formRef.current?.querySelector<HTMLElement>(`#run-field-${first.key}`)?.focus();
  };

  const clear = (key: string) =>
    setErrors((shown) => Object.fromEntries(Object.entries(shown).filter(([name]) => name !== key)));

  const upload = async (file: File): Promise<string> => {
    const known = uploaded.current.get(file);
    if (known) return known;
    setPhase({ kind: 'uploading', percent: 0 });
    const grant = await createUpload.mutateAsync({
      fileName: await imageUploadName(file),
      size: file.size,
    });
    await uploadFile(grant.url, file, grant.headers, (percent) =>
      setPhase({ kind: 'uploading', percent }),
    );
    uploaded.current.set(file, grant.uploadId);
    return grant.uploadId;
  };

  const uploadAll = async (values: FormValues): Promise<FormValues | null> => {
    const all = { ...values };
    for (const [key, file] of Object.entries(files)) {
      if (!file) continue;
      try {
        all[key] = { uploadId: await upload(file), name: file.name };
      } catch (error) {
        const problem = startProblem(error, t('workflow.start.uploadUnfinished'), t, activeLocale());
        refuse({ [key]: problem.kind === 'incomplete' ? problem.summary : problem.message });
        return null;
      }
    }
    return all;
  };

  const showRefusal = (error: unknown, body: StartRunRequest) => {
    if (isFormStale(error, fields)) {
      setFailure({ kind: 'alert', message: t('workflow.form.changed') });
      void queryClient.invalidateQueries({ queryKey: ['workflows', workflowId] });
      return;
    }
    const refused = answerErrors(error);
    if (Object.keys(refused).length > 0) {
      refuse(refused);
      return;
    }
    const problem = startProblem(error, undefined, t, activeLocale());
    if (problem.kind === 'incomplete') {
      onIncomplete(problem);
    } else if (problem.kind === 'credits') {
      setFailure({
        kind: 'credits',
        message: problem.message,
        resend: problem.canRunAnyway ? { ...body, acknowledgeCost: true } : null,
      });
    } else {
      setFailure({ kind: 'alert', message: problem.message });
    }
  };

  /** `body` is null when the values still have to be put together, the files' uploads included. */
  const run = async (body: StartRunRequest | null) => {
    if (busy.current) return;
    busy.current = true;
    setFailure(null);
    setErrors({});
    onIncomplete(null);
    try {
      let request = body;
      if (!request) {
        const values = await uploadAll(valuesOf(fields, answers));
        if (!values) return;
        request = { values };
      }
      setPhase({ kind: 'starting' });
      try {
        const started = await startRun.mutateAsync(request);
        void invalidateBalance(queryClient);
        if (started.id && mounted.current) go(`/workflows/${workflowId}/runs/${started.id}`);
      } catch (error) {
        showRefusal(error, request);
      }
    } finally {
      busy.current = false;
      setPhase(null);
    }
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (busy.current) return;
    const refused = Object.fromEntries(
      missingFields(fields, answers, files).map((key) => [key, t('workflow.form.required')]),
    );
    for (const [key, file] of Object.entries(files)) {
      const problem = file && FILE_RULES[fileMode].problem(file);
      if (problem) refused[key] = t(problem.messageKey, problem.values ?? {});
    }
    if (Object.keys(refused).length > 0) {
      refuse(refused);
      return;
    }
    void run(null);
  };

  const resend = failure?.kind === 'credits' ? failure.resend : null;
  let label = t('workflow.start.button');
  if (phase?.kind === 'uploading') {
    label = t('workflow.start.uploadingPercent', { percent: phase.percent });
  } else if (phase) {
    label = t('workflow.start.starting');
  }

  return (
    <form ref={formRef} onSubmit={submit} noValidate aria-label={t('workflow.start.formLabel')}>
      <InputFormFields
        fields={fields}
        idPrefix="run-field"
        answers={answers}
        errors={errors}
        readOnly={phase !== null}
        accept={FILE_RULES[fileMode].accept}
        onChange={(key, answer) => {
          setTyped((current) => ({ ...current, [key]: answer }));
          clear(key);
        }}
        onPick={(key, file) => {
          setFiles((current) => ({ ...current, [key]: file }));
          clear(key);
        }}
      />
      {phase && (
        <progress
          className="upload-progress"
          max={100}
          value={phase.kind === 'uploading' ? phase.percent : 100}
          aria-label={t('workflow.start.uploadProgress')}
        />
      )}
      {failure?.kind === 'alert' && (
        <div role="alert">
          <p>{failure.message}</p>
        </div>
      )}
      {failure?.kind === 'credits' && (
        <CreditsRefusal
          message={failure.message}
          busy={phase !== null}
          onRunAnyway={resend ? () => void run(resend) : undefined}
        />
      )}
      <button
        type="submit"
        className="cortex-btn cortex-btn--primary"
        aria-busy={phase !== null}
        disabled={disabled}
      >
        {label}
      </button>
    </form>
  );
}
