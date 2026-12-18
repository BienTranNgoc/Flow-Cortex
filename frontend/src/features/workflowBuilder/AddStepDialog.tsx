import { useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import type { ParamField, StepFiles } from '@flow-cortex/api-client';
import { useModalDialog } from '../../lib/useModalDialog';
import type { StepConfig } from './builderApi';
import { fileFaultOf, type FieldRefusal, type Refusal } from './builderErrors';
import {
  emptyRequired,
  initialModel,
  listOf,
  slotsOf,
  unreachableSlots,
  type EarlierStep,
  type FileEnv,
} from './fileRefs';
import { FileRefsSection, type FileReport } from './FileRefsSection';
import { ParamForm, type ParamFormResult } from './ParamForm';
import { checkConfig } from './paramRules';
import { RefusalLine } from './RefusalLine';
import { stepTypeLabel } from './stepCatalog';
import './WorkflowBuilderPage.css';

interface AddStepDialogProps {
  readonly open: boolean;
  /** The step type being added. */
  readonly type: string;
  /** The type's declared top-level fields; only the required ones are asked for. */
  readonly fields: readonly ParamField[];
  /** The add request is in flight. */
  readonly busy: boolean;
  /** The server's refusal of the last add; a rule line shows under the field it names. */
  readonly refusal: Refusal | null;
  /** 1-based position the new step will take. */
  readonly order?: number;
  /** Steps that run before the new step. */
  readonly steps?: readonly EarlierStep[];
  /** File ports declared by the step type being added. */
  readonly files?: StepFiles | undefined;
  /** Looks up the declared file ports of any earlier step's type. */
  readonly filesOf?: (type: string | undefined) => StepFiles | undefined;
  readonly onConfirm: (config: StepConfig) => void;
  readonly onCancel: () => void;
  readonly onRetry: () => void;
  readonly onReload: () => void;
}

const NO_FILES = (): StepFiles | undefined => undefined;
const EMPTY_STEPS: readonly EarlierStep[] = [];
const EMPTY_FILES: StepFiles = {
  inputs: [],
  outputs: [],
  source: false,
  remoteSourcesOnly: false,
};

/** «Add step»: asks for the required fields of a type before the step is created. */
export function AddStepDialog({
  open,
  type,
  fields,
  busy,
  refusal,
  order = 1,
  steps = EMPTY_STEPS,
  files,
  filesOf = NO_FILES,
  onConfirm,
  onCancel,
  onRetry,
  onReload,
}: Readonly<AddStepDialogProps>) {
  const { t } = useTranslation();
  const titleRef = useRef<HTMLHeadingElement>(null);
  const dialogRef = useModalDialog(open, titleRef);
  const titleId = useId();

  const cancel = () => {
    if (!busy) onCancel();
  };

  return (
    <dialog
      ref={dialogRef}
      className="wb-dialog wb-dialog--wide"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        cancel();
      }}
      onClose={() => {
        if (open) cancel();
      }}
    >
      <h2 id={titleId} ref={titleRef} tabIndex={-1} className="wb-dialog__title">
        {t('workflowBuilder.addDialog.title', { type: stepTypeLabel(t, type) })}
      </h2>
      {/* Mounted only while open, so every opening starts from empty values. */}
      {open && (
        <AddStepForm
          type={type}
          fields={fields}
          busy={busy}
          refusal={refusal}
          order={order}
          steps={steps}
          files={files}
          filesOf={filesOf}
          onConfirm={onConfirm}
          onCancel={cancel}
          onRetry={onRetry}
          onReload={onReload}
        />
      )}
    </dialog>
  );
}

interface FormProps {
  readonly type: string;
  readonly fields: readonly ParamField[];
  readonly busy: boolean;
  readonly refusal: Refusal | null;
  readonly order: number;
  readonly steps: readonly EarlierStep[];
  readonly files: StepFiles | undefined;
  readonly filesOf: (type: string | undefined) => StepFiles | undefined;
  readonly onConfirm: (config: StepConfig) => void;
  readonly onCancel: () => void;
  readonly onRetry: () => void;
  readonly onReload: () => void;
}

function initialFileReport(env: FileEnv): FileReport {
  const model = initialModel(env);
  const missingSource = unreachableSlots(env, model).length > 0;
  return {
    list: listOf(env.files, model),
    ok: !missingSource && emptyRequired(env.files, model).length === 0,
    missingSource,
    touched: false,
  };
}

function AddStepForm({
  type,
  fields,
  busy,
  refusal,
  order,
  steps,
  files,
  filesOf,
  onConfirm,
  onCancel,
  onRetry,
  onReload,
}: Readonly<FormProps>) {
  const { t } = useTranslation();
  const formRef = useRef<HTMLFormElement>(null);
  const noSourceId = useId();
  const [attempted, setAttempted] = useState(false);
  const required = fields.filter((field) => field.required && field.key !== 'outputInputs');
  const hasSlots = slotsOf(files).length > 0;
  const fileEnv = useMemo<FileEnv>(
    () => ({
      files: files ?? EMPTY_FILES,
      order: Math.max(order, ...steps.map((step) => step.order + 1)),
      steps,
      filesOf,
    }),
    [files, order, steps, filesOf],
  );
  const [result, setResult] = useState<ParamFormResult>({
    ok: checkConfig(required, {}, false).length === 0,
    value: {},
  });
  const [fileReport, setFileReport] = useState<FileReport>(() =>
    hasSlots
      ? initialFileReport(fileEnv)
      : { list: undefined, ok: true, missingSource: false, touched: false },
  );

  // Only refusals for this new step go under its controls; refusals about other steps stay above the form.
  const shown = new Set(required.map((field) => field.key));
  const isOwnStep = (entry: FieldRefusal) => entry.order === undefined || entry.order === order;
  const placedParams = (refusal?.fields ?? []).filter(
    (entry) =>
      entry.field === 'config' &&
      isOwnStep(entry) &&
      entry.configFault !== undefined &&
      shown.has(entry.configFault.path.split(/[.[]/)[0] ?? ''),
  );
  const placedFiles = hasSlots
    ? (refusal?.fields ?? []).filter(
        (entry) =>
          (entry.field === 'config' || entry.field === 'type') &&
          isOwnStep(entry) &&
          fileFaultOf(entry) !== null,
      )
    : [];
  const serverFaults = placedParams.flatMap((entry) => entry.configFault ?? []);
  const fileFaults = placedFiles.flatMap((entry) => fileFaultOf(entry) ?? []);
  const general = refusal && placedParams.length + placedFiles.length === 0 ? refusal : null;
  const blockedBySource = hasSlots && fileReport.missingSource;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (busy || blockedBySource) return;
    if (!result.ok || (hasSlots && !fileReport.ok)) {
      setAttempted(true);
      // The first invalid control gets focus once the messages are drawn.
      queueMicrotask(() =>
        formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus(),
      );
      return;
    }
    const merged: StepConfig = { ...result.value };
    delete merged.outputInputs;
    if (hasSlots && fileReport.list !== undefined) {
      merged.outputInputs = fileReport.list;
    }
    onConfirm(merged);
  };

  return (
    <form ref={formRef} onSubmit={submit} noValidate>
      <p className="wb-dialog__help">{t('workflowBuilder.addDialog.help')}</p>
      <RefusalLine refusal={general} onRetry={onRetry} onReload={onReload} />
      {hasSlots && (
        <FileRefsSection
          env={fileEnv}
          preselect
          revealAll={attempted}
          faults={fileFaults}
          describeId={noSourceId}
          onChange={setFileReport}
        />
      )}
      <ParamForm
        type={type}
        fields={fields}
        closed={false}
        config={{}}
        onChange={setResult}
        serverFaults={serverFaults}
        revealAll={attempted}
        showOther={false}
        requiredOnly
      />
      <div className="wb-dialog__actions">
        <button type="button" disabled={busy} onClick={onCancel}>
          {t('workflowBuilder.addDialog.cancel')}
        </button>
        <button
          type="submit"
          disabled={blockedBySource}
          aria-disabled={busy || undefined}
          aria-describedby={blockedBySource ? noSourceId : undefined}
        >
          {t('workflowBuilder.addDialog.confirm')}
        </button>
      </div>
    </form>
  );
}
