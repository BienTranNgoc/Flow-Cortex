import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../../app/LazyDialog';

const loadShareDialog = () =>
  import('./ShareDialog').then((module) => ({ default: module.ShareDialog }));

interface ShareWorkflowButtonProps {
  readonly workflow: Pick<WorkflowResponse, 'id' | 'owned' | 'status'>;
}

/** Opens the owner's sharing dialog. */
export function ShareWorkflowButton({ workflow }: Readonly<ShareWorkflowButtonProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const workflowId = workflow.id;
  if (!workflow.owned || !workflowId) return null;
  const close = () => setOpen(false);

  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        {t('sharing.open')}
      </button>
      <LazyDialog open={open} load={loadShareDialog} onClose={close}>
        {(ShareDialog) => (
          <ShareDialog
            open={open}
            workflowId={workflowId}
            published={workflow.status === 'published'}
            onClose={close}
          />
        )}
      </LazyDialog>
    </>
  );
}
