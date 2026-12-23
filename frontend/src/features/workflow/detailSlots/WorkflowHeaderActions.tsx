import { EditWorkflowLink } from '../../workflowBuilder/EditWorkflowLink';
import { BookmarkButton } from '../BookmarkButton';
import { ForkButton, ForkedFromLink } from '../ForkButton';
import { ReportWorkflowButton } from '../reviews/ReportWorkflowButton';
import { ShareWorkflowButton } from '../sharing/ShareWorkflowButton';
import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point in the actions area of the workflow detail heading, in this fixed order:
 * EditWorkflowLink (workflow-builder), ShareWorkflowButton (owner only), BookmarkButton, ForkButton,
 * ReportWorkflowButton (everyone but the owner), ForkedFromLink (member-ui).
 */
export function WorkflowHeaderActions({ workflow, adVideo }: Readonly<WorkflowSlotProps>) {
  return (
    <>
      <EditWorkflowLink workflow={workflow} />
      <ShareWorkflowButton workflow={workflow} />
      {workflow.id && (
        <BookmarkButton
          workflowId={workflow.id}
          name={workflow.name ?? ''}
          bookmarked={workflow.bookmarked}
        />
      )}
      <ForkButton workflow={workflow} adVideo={adVideo} />
      {workflow.id && !workflow.owned && (
        <ReportWorkflowButton workflowId={workflow.id} name={workflow.name ?? ''} />
      )}
      <ForkedFromLink workflow={workflow} />
    </>
  );
}
