import type { ImportReviewResponse } from '@flow-cortex/api-client';
import { useId, useRef, useState, type ChangeEvent, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { StatusPill } from '../../app/StatusPill';
import { useModalDialog } from '../../app/useModalDialog';
import { formatDateTime, formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import {
  IMPORT_MAX_BYTES,
  problemDetailOf,
  useImportWorkflow,
  useReviewImport,
} from './workflowTransfer';
import './workflowTransfer.css';

/** `File.text()` is left out so the dialog also works where it is missing. */
function readText(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(typeof reader.result === 'string' ? reader.result : '');
    reader.onerror = () => reject(reader.error ?? new Error('read failed'));
    reader.readAsText(file);
  });
}

/** Picks a file, shows what the server found in it, and imports it only after that preview. */
export function ImportWorkflowDialog({ onClose }: Readonly<{ onClose: () => void }>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const dialogRef = useModalDialog();
  const review = useReviewImport();
  const create = useImportWorkflow();
  const [fileProblem, setFileProblem] = useState<'tooLarge' | 'notJson' | 'unreadable' | null>(
    null,
  );
  const [fileName, setFileName] = useState<string | null>(null);
  const [acknowledged, setAcknowledged] = useState(false);
  // A slower read of an earlier pick must not replace the preview of the current one.
  const pick = useRef(0);
  const titleId = useId();
  const fileId = useId();
  const hintId = useId();
  const preview = review.data;
  const ready = preview !== undefined && !preview.blocked && (!preview.outbound || acknowledged);

  const choose = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    // Browsers fire no change for the file already in the field, so a corrected file could not be picked again.
    event.target.value = '';
    const current = ++pick.current;
    setFileName(file?.name ?? null);
    review.reset();
    create.reset();
    setAcknowledged(false);
    setFileProblem(null);
    if (!file) return;
    if (file.size > IMPORT_MAX_BYTES) {
      setFileProblem('tooLarge');
      return;
    }
    let text: string;
    try {
      text = await readText(file);
    } catch {
      if (current === pick.current) setFileProblem('unreadable');
      return;
    }
    if (current !== pick.current) return;
    try {
      JSON.parse(text);
    } catch {
      setFileProblem('notJson');
      return;
    }
    review.mutate(text);
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (!preview || !ready || create.isPending) return;
    create.mutate(
      { token: preview.token, acknowledgeOutboundTargets: acknowledged },
      { onSuccess: (workflow) => void navigate(`/workflows/${workflow.id}`) },
    );
  };

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog workflow-import"
      aria-labelledby={titleId}
      onClose={onClose}
    >
      <form className="workflow-import__body" onSubmit={submit} noValidate>
        <h2 id={titleId}>{t('workflows.transfer.importTitle')}</h2>
        <div className="cortex-admin-field">
          <label htmlFor={fileId}>{t('workflows.transfer.file')}</label>
          <input
            id={fileId}
            type="file"
            accept="application/json,.json"
            aria-describedby={hintId}
            disabled={create.isPending}
            onChange={(event) => void choose(event)}
          />
          <p id={hintId}>
            {t('workflows.transfer.fileHint', { max: IMPORT_MAX_BYTES / (1024 * 1024) })}
          </p>
        </div>
        {fileName && (
          <p className="workflow-import__file">
            {t('workflows.transfer.chosen', { name: fileName })}
          </p>
        )}
        {review.isPending && <p role="status">{t('workflows.transfer.reviewing')}</p>}
        {fileProblem && (
          <p className="cortex-admin-form-error" role="alert">
            {t(`workflows.transfer.${fileProblem}`)}
          </p>
        )}
        {review.isError && (
          <p className="cortex-admin-form-error" role="alert">
            {problemDetailOf(review.error) ?? t('workflows.transfer.reviewFailed')}
          </p>
        )}
        {preview && <Preview preview={preview} />}
        {preview?.outbound && !preview.blocked && (
          <label className="workflow-import__acknowledge">
            <input
              type="checkbox"
              checked={acknowledged}
              onChange={(event) => setAcknowledged(event.target.checked)}
            />
            <span>{t('workflows.transfer.acknowledge')}</span>
          </label>
        )}
        {create.isError && (
          <p className="cortex-admin-form-error" role="alert">
            {problemDetailOf(create.error) ?? t('workflows.transfer.importFailed')}
          </p>
        )}
        <div className="workflow-import__actions">
          <button
            type="button"
            className="cortex-admin-btn"
            onClick={() => dialogRef.current?.close()}
          >
            {t('workflows.transfer.cancel')}
          </button>
          <button
            type="submit"
            className="cortex-admin-btn cortex-admin-btn--primary"
            disabled={!ready || create.isPending}
          >
            {t(create.isPending ? 'workflows.transfer.importing' : 'workflows.transfer.confirm')}
          </button>
        </div>
      </form>
    </dialog>
  );
}

function Preview({ preview }: Readonly<{ preview: ImportReviewResponse }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    <section aria-label={t('workflows.transfer.preview')}>
      <h3>{preview.workflowName}</h3>
      <p>
        {t('workflows.transfer.steps', {
          count: preview.stepCount,
          n: formatNumber(preview.stepCount, locale),
        })}
      </p>
      <p role="status">
        {preview.blocked
          ? t('workflows.transfer.blocked')
          : t('workflows.transfer.canImport', {
              time: formatDateTime(preview.expiresAt, locale, { timeStyle: 'short' }),
            })}
      </p>
      {preview.issues.length > 0 && (
        <>
          <h4>{t('workflows.transfer.issues')}</h4>
          <ul>
            {preview.issues.map((issue, index) => (
              <li key={`${issue.code}-${issue.stepOrder ?? 'workflow'}-${index}`}>
                <StatusPill
                  tone={issue.severity === 'blocking' ? 'error' : 'warning'}
                  label={t(`workflows.transfer.severity.${issue.severity}`)}
                />{' '}
                {typeof issue.stepOrder === 'number'
                  ? t('workflows.transfer.atStep', { n: issue.stepOrder, message: issue.message })
                  : issue.message}
              </li>
            ))}
          </ul>
        </>
      )}
      {preview.dataStoreKeys.length > 0 && (
        <>
          <h4>
            {t('workflows.transfer.dataStore', {
              count: preview.dataStoreKeys.length,
              n: formatNumber(preview.dataStoreKeys.length, locale),
            })}
          </h4>
          <ul>
            {preview.dataStoreKeys.map((key, index) => (
              <li key={`${key}-${index}`}>{key}</li>
            ))}
          </ul>
        </>
      )}
      {preview.outboundTargets.length > 0 && (
        <>
          <h4>{t('workflows.transfer.outbound')}</h4>
          <ul>
            {preview.outboundTargets.map((target, index) => (
              <li key={`${target.stepOrder}-${target.field}-${index}`}>
                {t('workflows.transfer.atStep', { n: target.stepOrder, message: target.value })}
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}
