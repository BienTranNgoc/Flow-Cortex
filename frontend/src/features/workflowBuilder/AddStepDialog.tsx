import { useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import type { ParamField } from '@flow-cortex/api-client';
import { useModalDialog } from '../../lib/useModalDialog';
import type { StepConfig } from './builderApi';
import type { Refusal } from './builderErrors';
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
  readonly onConfirm: (config: StepConfig) => void;
  readonly onCancel: () => void;
  readonly onRetry: () => void;
  readonly onReload: () => void;
}

/** «Add step»: asks for the required fields of a type before the step is created. */
export function AddStepDialog({
  open,
  type,
  fields,
  busy,
  refusal,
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
          onConfirm={onConfirm}
          onCancel={cancel}
          onRetry={onRetry}
          onReload={onReload}
        />
      )}
    </dialog>
  );
}

type FormProps = Omit<AddStepDialogProps, 'open'>;

function AddStepForm({
  type,
  fields,
  busy,
  refusal,
  onConfirm,
  onCancel,
  onRetry,
  onReload,
}: Readonly<FormProps>) {
  const { t } = useTranslation();
  const formRef = useRef<HTMLFormElement>(null);
  const [attempted, setAttempted] = useState(false);
  const required = fields.filter((field) => field.required);
  const [result, setResult] = useState<ParamFormResult>({
    ok: checkConfig(required, {}, false).length === 0,
    value: {},
  });

  // A rule line of the refusal goes under the dialog's field it names; the rest is one sentence.
  const shown = new Set(required.map((field) => field.key));
  const entries = refusal?.fields.filter((entry) => entry.field === 'config') ?? [];
  const placed = entries.filter(
    (entry) => entry.configFault && shown.has(entry.configFault.path.split(/[.[]/)[0] ?? ''),
  );
  const serverFaults = placed.flatMap((entry) => entry.configFault ?? []);
  const general = refusal && placed.length === 0 ? refusal : null;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    if (!result.ok) {
      setAttempted(true);
      // The first invalid control gets focus once the messages are drawn.
      queueMicrotask(() =>
        formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus(),
      );
      return;
    }
    onConfirm(result.value);
  };

  return (
    <form ref={formRef} onSubmit={submit} noValidate>
      <p className="wb-dialog__help">{t('workflowBuilder.addDialog.help')}</p>
      <RefusalLine refusal={general} onRetry={onRetry} onReload={onReload} />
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
        <button type="submit" aria-disabled={busy || undefined}>
          {t('workflowBuilder.addDialog.confirm')}
        </button>
      </div>
    </form>
  );
}
