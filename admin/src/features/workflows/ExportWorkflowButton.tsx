import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { downloadWorkflow, problemDetailOf } from './workflowTransfer';

/** Downloads one workflow as a file that the import on another environment reads. */
export function ExportWorkflowButton({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const download = useMutation({ mutationFn: () => downloadWorkflow(workflowId) });
  return (
    <>
      <button
        type="button"
        className="cortex-admin-btn"
        disabled={download.isPending}
        onClick={() => download.mutate()}
      >
        {t(download.isPending ? 'workflows.transfer.exporting' : 'workflows.transfer.export')}
      </button>
      {download.isError && (
        <p className="cortex-admin-form-error" role="alert">
          {problemDetailOf(download.error) ?? t('workflows.transfer.exportFailed')}
        </p>
      )}
    </>
  );
}
