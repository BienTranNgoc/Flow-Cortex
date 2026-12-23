import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { BatchStartDialog } from './BatchStartDialog';
import './batches.css';

interface BatchSlotProps {
  readonly workflow: WorkflowResponse;
  /** The caller knows which workflow is Ad Video (capabilities id or the fixed id). */
  readonly adVideo: boolean;
}

/**
 * The batch entry of the workflow page, mounted after the start form: "Run a batch" and "View
 * batches", only for a workflow that starts from `text` and is not Ad Video. A refusal that
 * says the workflow cannot run as a batch (422 `textInputOnly`, 400 Ad Video, 404) removes the
 * entry once the dialog that explains it is closed.
 */
export function BatchSlot({ workflow, adVideo }: Readonly<BatchSlotProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [unavailable, setUnavailable] = useState(false);
  const workflowId = workflow.id ?? '';
  const placed = workflow.startInput === 'text' && !adVideo && workflowId !== '';

  if (!placed || (unavailable && !open)) return null;

  return (
    <section className="batch-entry" aria-label={t('batches.entry.label')}>
      {!unavailable && (
        <button type="button" className="batch-btn" onClick={() => setOpen(true)}>
          {t('batches.entry.button')}
        </button>
      )}
      <Link className="batch-link" to={`/runs/batches?workflowId=${encodeURIComponent(workflowId)}`}>
        {t('batches.entry.viewBatches')}
      </Link>
      <BatchStartDialog
        open={open}
        workflowId={workflowId}
        fields={workflow.inputFields}
        onClose={() => setOpen(false)}
        onUnavailable={() => setUnavailable(true)}
      />
    </section>
  );
}
