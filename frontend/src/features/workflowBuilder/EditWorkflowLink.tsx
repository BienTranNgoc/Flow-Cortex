import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';

interface EditWorkflowLinkProps {
  readonly workflow: { readonly id?: string | undefined; readonly owned: boolean };
}

/** Shown to the owner only; visibility says nothing about who owns a workflow. */
export function EditWorkflowLink({ workflow }: Readonly<EditWorkflowLinkProps>) {
  const { t } = useTranslation();
  if (!workflow.owned || !workflow.id) return null;
  return (
    <Link to={`/workflows/${workflow.id}/edit`} className="action-link">
      {t('workflowBuilder.editLink.label')}
    </Link>
  );
}
