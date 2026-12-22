import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StatusBlock } from '../../../app/StatusBlock';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ModalShell } from '../../assets/components/ModalShell';
import '../../assets/assets.css';
import { VisibilitySelect } from '../../workflowBuilder/VisibilitySelect';
import { ShareAccessLog } from './ShareAccessLog';
import { ShareLinkSection } from './ShareLinkSection';
import { SharePeople } from './SharePeople';
import { useSharingSettings } from './useSharing';
import './sharing.css';

interface ShareWorkflowButtonProps {
  readonly workflow: Pick<WorkflowResponse, 'id' | 'owned' | 'status'>;
}

/** The owner's sharing dialog: who can open the workflow, its link, the people in it and the log. */
export function ShareWorkflowButton({ workflow }: Readonly<ShareWorkflowButtonProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const bodyRef = useRef<HTMLDivElement>(null);
  if (!workflow.owned || !workflow.id) return null;

  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        {t('sharing.open')}
      </button>
      <ModalShell
        open={open}
        title={t('sharing.title')}
        initialFocus={bodyRef}
        busy={false}
        onCancel={() => setOpen(false)}
      >
        <div ref={bodyRef} tabIndex={-1} className="share-body">
          <ShareBody workflowId={workflow.id} published={workflow.status === 'published'} />
          <div className="assets-dialog__actions">
            <button type="button" onClick={() => setOpen(false)}>
              {t('sharing.close')}
            </button>
          </div>
        </div>
      </ModalShell>
    </>
  );
}

function ShareBody({
  workflowId,
  published,
}: Readonly<{ workflowId: string; published: boolean }>) {
  const { t } = useTranslation();
  const sharing = useSharingSettings(workflowId);
  if (sharing.isPending) return <p role="status">{t('sharing.loading')}</p>;
  if (!sharing.data) {
    return (
      <StatusBlock
        kind="error"
        message={problemDetailOf(sharing.error) ?? t('sharing.loadError')}
        action={{ label: t('common.state.retry'), onClick: () => void sharing.refetch() }}
      />
    );
  }
  const settings = sharing.data;
  return (
    <>
      <VisibilitySelect
        workflowId={workflowId}
        visibility={settings.visibility}
        expiresAt={settings.keyExpiresAt ?? null}
      />
      <ShareLinkSection workflowId={workflowId} settings={settings} published={published} />
      {settings.visibility === 'unlisted' && (
        <>
          <SharePeople workflowId={workflowId} />
          <ShareAccessLog workflowId={workflowId} />
        </>
      )}
    </>
  );
}
