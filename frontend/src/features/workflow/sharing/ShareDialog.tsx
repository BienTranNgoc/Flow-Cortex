import { useRef } from 'react';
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

interface ShareDialogProps {
  readonly open: boolean;
  readonly workflowId: string;
  readonly published: boolean;
  readonly onClose: () => void;
}

/** Who can open the workflow, its link, the people in it and the log. */
export function ShareDialog({ open, workflowId, published, onClose }: Readonly<ShareDialogProps>) {
  const { t } = useTranslation();
  const bodyRef = useRef<HTMLDivElement>(null);
  return (
    <ModalShell
      open={open}
      title={t('sharing.title')}
      initialFocus={bodyRef}
      busy={false}
      onCancel={onClose}
    >
      <div ref={bodyRef} tabIndex={-1} className="share-body">
        <ShareBody workflowId={workflowId} published={published} />
        <div className="assets-dialog__actions">
          <button type="button" onClick={onClose}>
            {t('sharing.close')}
          </button>
        </div>
      </div>
    </ModalShell>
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
