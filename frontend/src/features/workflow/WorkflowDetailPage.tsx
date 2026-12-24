import { zodResolver } from '@hookform/resolvers/zod';
import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState, type ReactNode } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useLocation, useParams } from 'react-router-dom';
import { ApiError, type StartRunRequest, type WorkflowStepResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useTransitionNavigate } from '../../app/useTransitionNavigate';
import { activeLocale } from '../../lib/i18n';
import { formatNumber } from '../../lib/format';
import { problemDetailOf } from '../../lib/problemMessage';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import { formatCredits } from '../credits/formatCredits';
import { invalidateBalance, useBalance } from '../credits/useBalance';
import { SimilarWorkflows } from '../marketplace/SimilarWorkflows';
import { sampleInputFrom } from '../onboarding/sampleHandoff';
import './WorkflowPages.css';
import './WorkflowDetailRedesign.css';
import './ad-video/AdVideoStudio.css';
import { WorkflowAfterStart } from './detailSlots/WorkflowAfterStart';
import { WorkflowHeaderActions } from './detailSlots/WorkflowHeaderActions';
import { FieldsStartForm } from './inputForm/FieldsStartForm';
import { MediaStartForm } from './MediaStartForm';
import { Pipeline } from './Pipeline';
import { WorkflowStepTimeline } from './WorkflowStepTimeline';
import { AdVideoStartForm } from './ad-video/AdVideoStartForm';
import type { AdVideoWizardStep } from './ad-video/AdVideoStepper';
import { AD_VIDEO_MC_WORKFLOW_ID } from './ad-video/adVideoSchemas';
import { isDubWorkflow } from './dubWorkflow';
import { useReviewSummary } from './reviews/useReviews';
import { stepKey, stepName } from './stepDisplay';
import { startProblem, type IncompleteStep, type IncompleteWorkflow } from './startProblem';
import {
  linkProblem,
  startRunSchema,
  type FileProblem,
  type StartRunFormValues,
} from './startRunSchema';
import { useCapabilitiesQuery } from './useCapabilities';
import { useStartRunMutation, useWorkflowQuery } from './useWorkflows';

/**
 * Start form of a workflow whose first step takes text: an optional input, or in `link` mode a
 * required link that is checked here before any request.
 */
function InlineStartForm({
  workflowId,
  disabled,
  onIncomplete,
  link = false,
}: Readonly<{
  workflowId: string;
  disabled: boolean;
  onIncomplete: (problem: IncompleteWorkflow | null) => void;
  link?: boolean;
}>) {
  const { t } = useTranslation();
  const { go } = useTransitionNavigate();
  const queryClient = useQueryClient();
  const startRunMutation = useStartRunMutation(workflowId);
  // The refused start, so "Run anyway" resends exactly what the member submitted.
  const lastBody = useRef<StartRunRequest>({});
  const [linkRefusal, setLinkRefusal] = useState<FileProblem | null>(null);
  const { state: locationState } = useLocation();
  const { register, handleSubmit } = useForm<StartRunFormValues>({
    resolver: zodResolver(startRunSchema),
    defaultValues: { input: sampleInputFrom(locationState) },
  });

  // Execution-disabled (kill switch off) is a 503 — show the reason plus a concrete next action
  // rather than a bare error or a spinner that never resolves.
  const isExecutionDisabled =
    startRunMutation.error instanceof ApiError && startRunMutation.error.status === 503;
  const disabledReason = isExecutionDisabled ? t('workflow.start.executionDisabled') : undefined;
  const problem = startRunMutation.error
    ? startProblem(startRunMutation.error, disabledReason, t, activeLocale())
    : null;
  const alertMessage =
    problem?.kind === 'field' || problem?.kind === 'alert' ? problem.message : null;

  const start = (body: StartRunRequest) => {
    if (startRunMutation.isPending) {
      return;
    }
    onIncomplete(null);
    lastBody.current = body;
    startRunMutation.mutate(body, {
      onSuccess: (run) => {
        void invalidateBalance(queryClient);
        if (run.id) {
          go(`/workflows/${workflowId}/runs/${run.id}`);
        }
      },
      onError: (error) => {
        const refused = startProblem(error, undefined, t, activeLocale());
        if (refused.kind === 'incomplete') {
          onIncomplete(refused);
        }
      },
    });
  };

  const onStart = handleSubmit((values) => {
    const refusal = link ? linkProblem(values.input ?? '') : null;
    setLinkRefusal(refusal);
    if (refusal) {
      return;
    }
    const trimmedInput = values.input?.trim();
    start(trimmedInput ? { input: trimmedInput } : {});
  });

  return (
    <form onSubmit={onStart} noValidate aria-label={t('workflow.start.formLabel')}>
      <div className="field">
        <label htmlFor="run-input">
          {t(link ? 'workflow.start.linkLabel' : 'workflow.start.inputLabel')}
        </label>
        <input
          id="run-input"
          type={link ? 'url' : 'text'}
          aria-invalid={linkRefusal ? true : undefined}
          aria-describedby={linkRefusal ? 'run-input-problem' : undefined}
          {...register('input')}
        />
        {linkRefusal && (
          <div id="run-input-problem" className="field-error" role="alert">
            <p>{t(linkRefusal.messageKey, linkRefusal.values ?? {})}</p>
          </div>
        )}
      </div>
      {alertMessage && (
        <div role="alert">
          <p>{alertMessage}</p>
          <p>{t('workflow.start.nextActionLater')}</p>
        </div>
      )}
      {problem?.kind === 'credits' && (
        <CreditsRefusal
          message={problem.message}
          busy={startRunMutation.isPending}
          onRunAnyway={
            problem.canRunAnyway
              ? () => start({ ...lastBody.current, acknowledgeCost: true })
              : undefined
          }
        />
      )}
      <button
        type="submit"
        className="cortex-btn cortex-btn--primary"
        disabled={startRunMutation.isPending || disabled}
      >
        {startRunMutation.isPending ? t('workflow.start.starting') : t('workflow.start.button')}
      </button>
    </form>
  );
}

/**
 * `/workflows/:id` — steps + "start run". On a successful start, navigates straight to the
 * run-progress view so watching it progress is the very next turn. The form follows the
 * workflow's `startInput`: a link, one image, an uploaded file, or optional text.
 *
 * The Ad Video form renders as soon as the capabilities identify it, even while the workflow
 * fetch is in flight or has errored, disabled until the definition arrives. Any other form waits
 * for the workflow and for the capabilities to settle; a capabilities error does not block it.
 */
export function WorkflowDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { t } = useTranslation();

  if (!id) {
    return <p role="alert">{t('workflow.detail.noWorkflow')}</p>;
  }
  return <WorkflowDetailView key={id} workflowId={id} />;
}

/** "Step 2 · Echo step 2: reason", or "Step 2: reason" when the workflow has no such named step. */
function incompleteLine(
  step: IncompleteStep,
  steps: readonly WorkflowStepResponse[] | undefined,
  t: TFunction,
): string {
  const found = steps?.find((candidate) => candidate.stepOrder === step.order);
  return found?.name
    ? t('workflow.incomplete.lineNamed', {
        order: step.order,
        name: stepName(found, t, steps),
        reason: step.reason,
      })
    : t('workflow.incomplete.line', { order: step.order, reason: step.reason });
}

function WorkflowMetaStrip({
  workflowId,
  visibility,
  owned,
  stepCount,
  estimatedCredits,
}: Readonly<{
  workflowId: string;
  visibility: string | undefined;
  owned: boolean;
  stepCount: number;
  estimatedCredits: number | null | undefined;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const reviewSummary = useReviewSummary(workflowId, visibility === 'public').data;

  return (
    <div className="wf-detail-meta">
      {visibility === 'public' && (
        <span className="wf-detail-pill wf-detail-pill--public">{t('workflow.detail.shared')}</span>
      )}
      {visibility !== 'public' && owned && (
        <span className="wf-detail-pill wf-detail-pill--neutral">
          {t('workflow.detail.privateBadge')}
        </span>
      )}
      {stepCount > 0 && (
        <span className="wf-detail-pill wf-detail-pill--neutral">
          {t('workflow.examples.stepCount', { count: stepCount, n: stepCount })}
        </span>
      )}
      {typeof estimatedCredits === 'number' && (
        <span className="wf-detail-pill wf-detail-pill--brand">
          {t('credits.estimatedCost', { amount: formatCredits(estimatedCredits, locale) })}
        </span>
      )}
      {reviewSummary && reviewSummary.total > 0 && (
        <span className="wf-detail-pill wf-detail-pill--warning">
          {t('workflow.detail.ratingBadge', {
            average: formatNumber(reviewSummary.average ?? 0, locale, {
              minimumFractionDigits: 1,
              maximumFractionDigits: 1,
            }),
            count: formatNumber(reviewSummary.total, locale),
          })}
        </span>
      )}
    </div>
  );
}

function IncompleteAlert({
  incomplete,
  steps,
}: Readonly<{
  incomplete: IncompleteWorkflow;
  steps: readonly WorkflowStepResponse[] | undefined;
}>) {
  const { t } = useTranslation();
  return (
    <div role="alert" className="form-error">
      <p>{incomplete.summary}</p>
      {incomplete.steps.length > 0 && (
        <ul>
          {incomplete.steps.map((step) => (
            <li key={step.order}>{incompleteLine(step, steps, t)}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

function WorkflowDetailView({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const workflowQuery = useWorkflowQuery(workflowId);
  const capabilitiesQuery = useCapabilitiesQuery();
  const wallet = useBalance();
  const workflow = workflowQuery.data;
  const [incomplete, setIncomplete] = useState<IncompleteWorkflow | null>(null);
  // Until the capabilities settle, no form renders: guessing would briefly show the generic form
  // (4 steps + plain input) before switching to the 5-field product form. If they fail, the
  // generic form is safe — the server refuses a Ad Video start through the generic route.
  const [adVideoStep, setAdVideoStep] = useState<AdVideoWizardStep>('choose');
  const adVideoWorkflowId = capabilitiesQuery.data?.adVideoWorkflowId;
  const isMcWorkflow = workflowId === AD_VIDEO_MC_WORKFLOW_ID;
  const isAdVideo =
    (adVideoWorkflowId !== undefined && workflowId === adVideoWorkflowId) || isMcWorkflow;
  // A start against a definition that is loading or failed to load would 404.
  const startDisabled = workflowQuery.isLoading || workflowQuery.isError || !workflow;
  let startForm: ReactNode = null;
  if (isAdVideo && !workflowQuery.isError) {
    startForm = (
      <AdVideoStartForm
        title={workflow?.name ?? t('workflow.detail.heading')}
        headerActions={
          workflow ? <WorkflowHeaderActions workflow={workflow} adVideo={isAdVideo} /> : undefined
        }
        disabled={startDisabled}
        onIncomplete={setIncomplete}
        onStepChange={setAdVideoStep}
        initialTemplateId={isMcWorkflow ? 'mc-v1' : 'showroom-v1'}
        defaultEstimatedCredits={workflow?.estimatedCredits ?? undefined}
      />
    );
  } else if (!isAdVideo && workflow && !capabilitiesQuery.isPending) {
    const startInput = workflow.startInput;
    const dub = isDubWorkflow(workflow.steps);
    const inputFields = workflow.inputFields ?? [];
    if (inputFields.length > 0) {
      startForm = (
        <FieldsStartForm
          workflowId={workflowId}
          fields={inputFields}
          fileMode={startInput === 'image' || startInput === 'document' ? startInput : 'media'}
          disabled={startDisabled}
          onIncomplete={setIncomplete}
        />
      );
    } else if (startInput === 'upload' || startInput === 'image' || startInput === 'document') {
      startForm = (
        <MediaStartForm
          workflowId={workflowId}
          disabled={startDisabled}
          onIncomplete={setIncomplete}
          mode={startInput === 'upload' ? 'media' : startInput}
          dub={dub}
          unavailable={dub && !workflow.available}
        />
      );
    } else {
      startForm = (
        <InlineStartForm
          workflowId={workflowId}
          disabled={startDisabled}
          onIncomplete={setIncomplete}
          link={startInput === 'link'}
        />
      );
    }
  }

  if (isAdVideo && !workflowQuery.isError) {
    return (
      <div>
        {(workflowQuery.isLoading || capabilitiesQuery.isPending) && (
          <BusyRegion label={t('workflow.detail.loading')}>
            <Skeleton shape="card" />
            <Skeleton shape="row" count={3} />
          </BusyRegion>
        )}
        {workflow?.steps && workflow.steps.length > 0 && incomplete && (
          <Pipeline
            steps={workflow.steps.map((step, _, steps) => ({
              id: stepKey(step),
              name: stepName(step, t, steps),
              order: step.stepOrder,
            }))}
            problemOrder={incomplete.firstOrder ?? undefined}
          />
        )}
        {incomplete && <IncompleteAlert incomplete={incomplete} steps={workflow?.steps} />}
        {startForm}
        {workflow && (
          <WorkflowAfterStart
            workflow={workflow}
            adVideo
            showReviews={adVideoStep === 'choose'}
            similarSlot={<SimilarWorkflows workflowId={workflowId} />}
          />
        )}
      </div>
    );
  }

  const locale = activeLocale();
  const steps = workflow?.steps ?? [];

  return (
    <div className="wf-detail-page">
      <PageHeading
        breadcrumbs={[
          { label: t('common.nav.workflows'), to: '/workflows' },
          { label: workflow?.name ?? t('workflow.detail.heading') },
        ]}
        title={workflow?.name ?? t('workflow.detail.heading')}
        actions={
          workflow && !isAdVideo && <WorkflowHeaderActions workflow={workflow} adVideo={false} />
        }
      />
      {workflow && (
        <WorkflowMetaStrip
          workflowId={workflowId}
          visibility={workflow.visibility}
          owned={workflow.owned}
          stepCount={steps.length}
          estimatedCredits={workflow.estimatedCredits}
        />
      )}
      {workflowQuery.isError &&
        (workflowQuery.error instanceof ApiError && workflowQuery.error.status === 404 ? (
          <StatusBlock
            kind="error"
            message={problemDetailOf(workflowQuery.error) ?? t('workflow.detail.notFound')}
            action={{ label: t('workflow.detail.backToWorkflows'), to: '/workflows' }}
          />
        ) : (
          <StatusBlock
            kind="error"
            message={problemDetailOf(workflowQuery.error) ?? t('workflow.detail.loadError')}
            action={{ label: t('common.state.retry'), onClick: () => void workflowQuery.refetch() }}
          />
        ))}
      {(workflowQuery.isLoading || capabilitiesQuery.isPending) && (
        <BusyRegion label={t('workflow.detail.loading')}>
          <Skeleton shape="card" />
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      )}
      {workflow && (startForm || steps.length > 0) && (
        <div className="wf-detail-split">
          {startForm && (
            <section
              className="wf-detail-card wf-detail-start-card"
              aria-label={t('workflow.detail.startHeading')}
            >
              <div className="wf-detail-start-header">
                <h2 className="wf-detail-start-title">{t('workflow.detail.startHeading')}</h2>
              </div>
              {incomplete && <IncompleteAlert incomplete={incomplete} steps={steps} />}
              {startForm}
              {typeof workflow.estimatedCredits === 'number' && (
                <div className="wf-detail-cost-bar">
                  <p className="wf-detail-cost-estimate">
                    {t('credits.estimatedCost', {
                      amount: formatCredits(workflow.estimatedCredits, locale),
                    })}
                  </p>
                  {wallet !== undefined && (
                    <p className="wf-detail-cost-balance">
                      {t('workflow.detail.currentBalance', {
                        amount: formatCredits(wallet.balance, locale),
                      })}
                    </p>
                  )}
                </div>
              )}
            </section>
          )}
          {steps.length > 0 && (
            <div className="wf-detail-steps-col">
              <WorkflowStepTimeline
                steps={steps}
                problemOrder={incomplete?.firstOrder ?? undefined}
              />
            </div>
          )}
        </div>
      )}
      {workflow && (
        <WorkflowAfterStart
          workflow={workflow}
          adVideo={isAdVideo}
          similarSlot={<SimilarWorkflows workflowId={workflowId} />}
        />
      )}
    </div>
  );
}
