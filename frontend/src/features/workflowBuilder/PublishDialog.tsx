import { useQueryClient } from '@tanstack/react-query';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowReadinessResponse, WorkflowResponse } from '@flow-cortex/api-client';
import { useModalDialog } from '../../lib/useModalDialog';
import { builderUpdateWorkflow } from './builderApi';
import { invalidateWorkflow } from './builderKeys';
import './WorkflowBuilderPage.css';

interface PublishControlProps {
  readonly workflow: Pick<WorkflowResponse, 'id' | 'status' | 'visibility' | 'estimatedCredits'>;
  readonly readiness: {
    readonly data?: WorkflowReadinessResponse | undefined;
    readonly isError: boolean;
  };
  /** Sends any text typed in a step panel before the request leaves (WB-611). */
  readonly flush: () => void;
}

/**
 * Publish a ready draft, or take a published workflow back to draft. Publishing is enabled only
 * when the readiness read says ready; an unknown readiness blocks it with the reason.
 */
export function PublishControl({ workflow, readiness, flush }: Readonly<PublishControlProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [failed, setFailed] = useState(false);
  // A second press while the request is out is dropped; state alone updates too late for two presses in one tick.
  const sending = useRef(false);
  const [busy, setBusy] = useState(false);
  const confirmRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, confirmRef);
  const titleId = useId();
  const reasonId = useId();

  const published = workflow.status === 'published';
  const faults = readiness.data?.faults.length ?? 0;
  const known = readiness.data !== undefined;
  const blocked = !published && !(known && readiness.data?.ready);
  const reason = !published
    ? readiness.isError || !known
      ? t('workflowBuilder.publish.unknown')
      : faults > 0
        ? t('workflowBuilder.publish.faults', { count: faults })
        : null
    : null;
  const credits = workflow.estimatedCredits;

  const close = () => {
    if (!busy) setOpen(false);
  };

  const confirm = async () => {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setFailed(false);
    flush();
    try {
      await builderUpdateWorkflow(workflow.id ?? '', {
        status: published ? 'draft' : 'published',
      });
      await invalidateWorkflow(queryClient, workflow.id ?? '');
      setOpen(false);
    } catch {
      setFailed(true);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  return (
    <div className="wb-publish">
      <button
        type="button"
        aria-disabled={blocked || undefined}
        aria-describedby={blocked && reason ? reasonId : undefined}
        onClick={() => {
          if (blocked) return;
          setFailed(false);
          setOpen(true);
        }}
      >
        {published ? t('workflowBuilder.publish.unpublish') : t('workflowBuilder.publish.publish')}
      </button>
      {blocked && reason && (
        <span id={reasonId} className="wb-publish__reason">
          {reason}
        </span>
      )}
      <dialog
        ref={dialogRef}
        className="wb-dialog"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          close();
        }}
        onClose={() => {
          if (open) close();
        }}
      >
        <h2 id={titleId} className="wb-dialog__title">
          {published
            ? t('workflowBuilder.publish.unpublishTitle')
            : t('workflowBuilder.publish.publishTitle')}
        </h2>
        {published ? (
          <p>{t('workflowBuilder.publish.unpublishMessage')}</p>
        ) : (
          <>
            <p>{t('workflowBuilder.publish.visibility', { visibility: workflow.visibility })}</p>
            {typeof credits === 'number' && credits > 0 && (
              <p>{t('workflowBuilder.publish.cost', { count: credits })}</p>
            )}
          </>
        )}
        {failed && <p role="alert">{t('workflowBuilder.publish.failed')}</p>}
        <div className="wb-dialog__actions">
          <button type="button" disabled={busy} onClick={close}>
            {t('workflowBuilder.publish.cancel')}
          </button>
          <button
            ref={confirmRef}
            type="button"
            aria-disabled={busy || undefined}
            onClick={() => void confirm()}
          >
            {published
              ? t('workflowBuilder.publish.unpublishConfirm')
              : t('workflowBuilder.publish.publishConfirm')}
          </button>
        </div>
      </dialog>
    </div>
  );
}
