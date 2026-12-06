import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { forkProblem } from './forkProblem';
import { useForkWorkflow } from './useBookmark';
import './workflowActions.css';

interface ForkButtonProps {
  readonly workflow: WorkflowResponse;
  /** The caller knows which workflow is Product Video (capabilities id or the fixed id). */
  readonly productVideo: boolean;
}

/**
 * Copies a shared workflow into the member's drafts. The button owns its own visibility rule so a
 * refusal's alert stays on screen after a refetch makes the rule false.
 */
export function ForkButton({ workflow, productVideo }: Readonly<ForkButtonProps>) {
  const { t } = useTranslation();
  const fork = useForkWorkflow(workflow.id ?? '');
  const problem = fork.isError ? forkProblem(fork.error, t) : undefined;
  const refusedForGood = problem?.effect === 'hide' || problem?.effect === 'gone';
  const canFork =
    Boolean(workflow.id) && !workflow.owned && workflow.allowFork && !productVideo && !refusedForGood;

  if (!canFork && !problem) return null;
  return (
    <div className="wf-fork">
      {canFork && (
        <button
          type="button"
          className="wf-fork__btn"
          aria-busy={fork.isPending}
          disabled={fork.isPending}
          onClick={() => fork.mutate()}
        >
          {t(fork.isPending ? 'workflowActions.fork.busy' : 'workflowActions.fork.button')}
        </button>
      )}
      {problem && (
        <div role="alert" className="wf-fork__alert">
          <p>{problem.message}</p>
          {problem.lines.length > 0 && (
            <ul>
              {problem.lines.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
          )}
          {problem.effect === 'gone' && (
            <Link to="/workflows" className="action-link wf-fork__link">
              {t('workflowActions.fork.backToList')}
            </Link>
          )}
        </div>
      )}
    </div>
  );
}

/** A read-only link to the workflow this one was copied from. */
export function ForkedFromLink({ workflow }: Readonly<{ workflow: WorkflowResponse }>) {
  const { t } = useTranslation();
  if (!workflow.forkedFromId) return null;
  return (
    <Link to={`/workflows/${workflow.forkedFromId}`} className="action-link wf-fork__link">
      {t('workflowActions.fork.forkedFrom')}
    </Link>
  );
}
