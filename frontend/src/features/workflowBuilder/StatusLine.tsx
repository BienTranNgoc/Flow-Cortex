import { useTranslation } from 'react-i18next';
import type { WorkflowResponse } from '@flow-cortex/api-client';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { draftChangeCount, pointerVersion, useDraftDiff } from './useDraftDiff';

interface StatusLineProps {
  readonly workflow: Pick<WorkflowResponse, 'id' | 'status' | 'visibility' | 'publishedVersionId'>;
}

/** What members run, in words: the draft, the private published copy, or a version and how far the draft is from it. */
export function StatusLine({ workflow }: Readonly<StatusLineProps>) {
  const { t } = useTranslation();
  const shared = workflow.status === 'published' && workflow.visibility !== 'private';
  const hasPointer = Boolean(workflow.publishedVersionId);
  const diff = useDraftDiff(workflow.id ?? '', shared && hasPointer);

  if (workflow.status !== 'published')
    return <p className="wb-status">{t('workflowBuilder.status.draft')}</p>;
  if (!shared) return <p className="wb-status">{t('workflowBuilder.status.privatePublished')}</p>;
  if (!hasPointer)
    return <p className="wb-status wb-status--warn">{t('workflowBuilder.status.noPointer')}</p>;
  if (diff.isError) {
    return (
      <StatusBlock
        kind="error"
        message={t('workflowBuilder.status.failed')}
        action={{ label: t('workflowBuilder.status.retry'), onClick: () => void diff.refetch() }}
      />
    );
  }
  if (diff.isPending) {
    return (
      <BusyRegion label={t('workflowBuilder.status.loading')} className="wb-status">
        <Skeleton shape="row" />
      </BusyRegion>
    );
  }
  if (diff.data === null)
    return <p className="wb-status">{t('workflowBuilder.status.noVersion')}</p>;
  const count = draftChangeCount(diff.data);
  const n = pointerVersion(diff.data);
  return (
    <p className="wb-status" role="status">
      {count === 0
        ? t('workflowBuilder.status.same', { n })
        : t('workflowBuilder.status.differs', { n, count })}
    </p>
  );
}
