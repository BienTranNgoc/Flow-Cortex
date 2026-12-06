import { EditWorkflowLink } from '../../workflowBuilder/EditWorkflowLink';
import { BookmarkButton } from '../BookmarkButton';
import { ForkButton, ForkedFromLink } from '../ForkButton';
import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point in the actions area of the workflow detail heading, in this fixed order:
 * EditWorkflowLink (workflow-builder), BookmarkButton, ForkButton, ForkedFromLink (member-ui).
 */
export function WorkflowHeaderActions({ workflow, productVideo }: Readonly<WorkflowSlotProps>) {
  return (
    <>
      <EditWorkflowLink workflow={workflow} />
      {workflow.id && (
        <BookmarkButton
          workflowId={workflow.id}
          name={workflow.name ?? ''}
          bookmarked={workflow.bookmarked}
        />
      )}
      <ForkButton workflow={workflow} productVideo={productVideo} />
      <ForkedFromLink workflow={workflow} />
    </>
  );
}
