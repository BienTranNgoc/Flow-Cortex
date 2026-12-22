import { ApiError } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { problemDetailOf } from '../../../lib/problemMessage';
import { AuthLink } from '../../auth/AuthLink';
import { PendingDeletionGate } from '../../auth/PendingDeletionGate';
import { PhoneGate } from '../../auth/PhoneGate';
import { useAuthToken, useSessionReady } from '../../auth/useAuth';
import { useEnterSharedWorkflow, useSharedWorkflow } from './useSharing';

type Failure = 'expired' | 'gone' | 'rateLimited' | 'error';

/** 404 covers a replaced link, one the owner stopped sharing and one that never existed. */
function failureOf(error: unknown): Failure {
  if (!(error instanceof ApiError)) return 'error';
  if (error.status === 410) return 'expired';
  if (error.status === 404) return 'gone';
  return error.status === 429 ? 'rateLimited' : 'error';
}

/**
 * `/w/:key` — what a share link opens. Anyone sees the name, the author and the steps; going on to
 * the workflow needs an account, and sign-in returns here. A signed-in member the server holds goes
 * through the same walls as on any other page, and verifying a phone number returns here too.
 */
export function SharedWorkflowPage() {
  const signedIn = useAuthToken() !== null;
  if (!signedIn) return <SharedWorkflow />;
  return (
    <PendingDeletionGate>
      <PhoneGate>
        <SharedWorkflow />
      </PhoneGate>
    </PendingDeletionGate>
  );
}

function SharedWorkflow() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { key = '' } = useParams();
  const signedIn = useAuthToken() !== null;
  const sessionReady = useSessionReady();
  const shared = useSharedWorkflow(key, sessionReady && key !== '');
  const enter = useEnterSharedWorkflow(key);
  const error = enter.error ?? shared.error;
  const failure = error ? failureOf(error) : null;
  const detail = failure === 'error' ? problemDetailOf(error) : undefined;
  // The link can die between the read and the press; then the button goes away with it.
  const dead = failure === 'expired' || failure === 'gone';
  const workflow = dead ? undefined : shared.data;

  const open = (workflowId: string) =>
    enter.mutate(workflowId, {
      onSuccess: () => void navigate(`/workflows/${workflowId}`, { replace: true }),
    });

  return (
    <>
      <h1 className="auth-title" tabIndex={-1}>
        {workflow?.name ?? t('sharing.page.title')}
      </h1>
      {!shared.data && !failure && <p role="status">{t('sharing.page.loading')}</p>}
      {failure && (
        <div role="alert" className="auth-alert">
          {t(`sharing.page.${failure}`)}
          {detail && ` ${detail}`}
        </div>
      )}
      {shared.isError && !dead && (
        <button
          type="button"
          className="auth-btn auth-btn--secondary"
          disabled={shared.isFetching}
          onClick={() => void shared.refetch()}
        >
          {t('common.state.retry')}
        </button>
      )}
      {workflow && (
        <>
          <p className="auth-subtitle">
            {workflow.authorName
              ? t('sharing.page.by', { name: workflow.authorName })
              : t('sharing.page.intro')}
          </p>
          <h2>{t('sharing.page.steps')}</h2>
          <ol>
            {(workflow.steps ?? []).map((step) => (
              <li key={step.stepOrder}>
                {step.name ?? t('workflow.step.fallback', { order: step.stepOrder })}
              </li>
            ))}
          </ol>
          {signedIn && workflow.id && (
            <button
              type="button"
              className="auth-btn auth-btn--primary"
              disabled={enter.isPending}
              aria-busy={enter.isPending}
              onClick={() => open(workflow.id as string)}
            >
              {t(enter.isPending ? 'sharing.page.opening' : 'sharing.page.open')}
            </button>
          )}
          {!signedIn && (
            <>
              <p>{t('sharing.page.signInHint')}</p>
              <Link
                to="/login"
                state={{ from: `/w/${encodeURIComponent(key)}` }}
                className="auth-btn auth-btn--primary"
              >
                {t('sharing.page.signIn')}
              </Link>
            </>
          )}
        </>
      )}
      {(dead || signedIn) && (
        <p className="auth-footnote">
          <AuthLink to="/">{t('sharing.page.home')}</AuthLink>
        </p>
      )}
    </>
  );
}
