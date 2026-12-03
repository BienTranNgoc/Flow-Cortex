import { useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import type { RefusalText } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import { stepDisplayName } from './stepCatalog';
import type { StepReader } from './stepReaders';
import './WorkflowBuilderPage.css';

interface ReadersDialogProps {
  readonly open: boolean;
  /** The server's sentence for the refused delete. */
  readonly serverLine: string | undefined;
  readonly readers: readonly StepReader[];
  readonly busy: boolean;
  /** A refusal of the repeated delete other than another 409. */
  readonly refusal: RefusalText | null;
  readonly onEdit: (stepId: string) => void;
  readonly onRetry: () => void;
  readonly onReload: () => void;
  readonly onClose: () => void;
}

/** Why a step cannot be deleted: the steps that read it, each one click from its editor. */
export function ReadersDialog({
  open,
  serverLine,
  readers,
  busy,
  refusal,
  onEdit,
  onRetry,
  onReload,
  onClose,
}: Readonly<ReadersDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const retryRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, retryRef);
  const none = readers.length === 0;

  return (
    <dialog
      ref={dialogRef}
      className="wb-dialog wb-dialog--wide"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onClose();
      }}
      onClose={() => {
        if (open && !busy) onClose();
      }}
    >
      <h2 id={titleId} className="wb-dialog__title">
        {t('workflowBuilder.readers.title')}
      </h2>
      <p>{t('workflowBuilder.errors.referenced')}</p>
      {serverLine && <p className="wb-refusal__server">{serverLine}</p>}
      {!none && (
        <ul className="wb-readers__list" aria-label={t('workflowBuilder.readers.listLabel')}>
          {readers.map((reader) => {
            const name = stepDisplayName(t, reader);
            return (
              <li key={reader.id} className="wb-readers__row">
                <span>{t('workflowBuilder.readers.row', { order: reader.order, name })}</span>
                <button
                  type="button"
                  aria-label={t('workflowBuilder.readers.editLabel', {
                    order: reader.order,
                    name,
                  })}
                  onClick={() => onEdit(reader.id)}
                >
                  {t('workflowBuilder.readers.edit')}
                </button>
              </li>
            );
          })}
        </ul>
      )}
      <RefusalLine refusal={refusal} />
      <div className="wb-dialog__actions">
        <button type="button" disabled={busy} onClick={onClose}>
          {t('workflowBuilder.readers.close')}
        </button>
        {none ? (
          <button ref={retryRef} type="button" disabled={busy} onClick={onReload}>
            {t('workflowBuilder.readers.reload')}
          </button>
        ) : (
          <button
            ref={retryRef}
            type="button"
            aria-busy={busy || undefined}
            disabled={busy}
            onClick={onRetry}
          >
            {busy ? t('workflowBuilder.readers.retrying') : t('workflowBuilder.readers.retry')}
          </button>
        )}
      </div>
    </dialog>
  );
}
