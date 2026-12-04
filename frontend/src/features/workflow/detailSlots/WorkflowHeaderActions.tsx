import { EditWorkflowLink } from '../../workflowBuilder/EditWorkflowLink';
import type { WorkflowSlotProps } from './slotProps';

/**
 * Mount point in the actions area of the workflow detail heading. Owners fill it in this fixed
 * order: EditWorkflowLink (workflow-builder), BookmarkButton, ForkButton (member-ui).
 */
export function WorkflowHeaderActions({ workflow }: Readonly<WorkflowSlotProps>) {
  return (
    <>
      <EditWorkflowLink workflow={workflow} />
    </>
  );
}
