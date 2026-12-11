import { ApiError, type RunResponse, type RunStepResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import {
  useEffect,
  useId,
  useRef,
  useState,
  type CSSProperties,
  type ReactNode,
  type RefObject,
} from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { problemDetailOf } from '../../lib/problemMessage';
import { useFeatures } from '../../app/useFeatures';
import { useRefreshOnboardingOnCompletion } from '../onboarding/useFirstResultClaim';
import './WorkflowPages.css';
import './product-video/ProductVideoStudio.css';
import { Pipeline } from './Pipeline';
import { ProductBriefBanner } from './product-video/ProductBriefBanner';
import { ProductVideoRunHeader } from './product-video/ProductVideoRunHeader';
import { ProductVideoShowcaseCard } from './product-video/ProductVideoShowcaseCard';
import {
  findFinalVideoArtifact,
  isMcProductVideoRun,
  isProductVideoRun,
  parseProductBrief,
} from './product-video/productVideoSchemas';
import { RunCanvas, useRunCanvasWide } from './RunCanvas';
import { RunEvalBar } from './RunEvalBar';
import { RunInputPanel } from './RunInputPanel';
import { RunInputs } from './RunInputs';
import { RunInsightCard } from './RunInsightCard';
import { RunLogPanel } from './RunLogPanel';
import { RetryRunControl } from './RetryRunControl';
import { RunMetaRow } from './RunMetaRow';
import { stepPosition } from './runResultModel';
import { RunSplitHandle } from './RunSplitHandle';
import { StepDetail } from './StepDetail';
import { StopRunDialog } from './StopRunDialog';
import { looksLikeJson } from './runCanvasModel';
import {
  RUN_INPUT_KEY,
  choiceTakenBack,
  inputPicked,
  needsYouStep,
  selectedStep,
  stateWord,
  stepKey,
  stepLabel,
  stepState,
  type StepChoice,
} from './stepDisplay';
import { NO_MESSAGE } from './stepErrorMessages';
import { useCapabilitiesQuery } from './useCapabilities';
import { useRunSplit } from './useRunSplit';
import { useCancelRunMutation, useRunQuery } from './useWorkflows';

const RUN_HEADING_KEYS: Record<string, string> = {
  pending: 'workflow.run.heading.pending',
  running: 'workflow.run.heading.running',
  waiting_approval: 'workflow.run.heading.waitingApproval',
  completed: 'workflow.run.heading.completed',
  error: 'workflow.run.heading.error',
  cancelling: 'workflow.run.heading.cancelling',
  cancelled: 'workflow.run.heading.cancelled',
};

const RUN_BADGE_KEYS: Record<string, string> = {
  running: 'workflow.step.state.running',
  cancelling: 'workflow.run.heading.cancelling',
  waiting_approval: 'workflow.step.state.needsYou',
  completed: 'workflow.step.state.completed',
  error: 'workflow.step.state.error',
  cancelled: 'workflow.step.state.stopped',
};

function runHeading(status: string | undefined, t: TFunction): string {
  const key = RUN_HEADING_KEYS[status ?? ''];
  return key ? t(key) : t('workflow.run.headingOther', { status });
}

const STOPPABLE: ReadonlySet<string> = new Set(['running', 'waiting_approval']);
const FINISHED: ReadonlySet<string> = new Set(['error', 'cancelled', 'completed']);

/** A refusal keeps the server's own sentence; a broken request or a server fault gets ours. */
function stopProblem(error: unknown, t: TFunction): string {
  const refusal =
    error instanceof ApiError && error.status < 500 ? error.problem?.detail : undefined;
  return refusal ?? t('workflow.stop.failed');
}

interface StopControlProps {
  runId: string;
  chargedCredits: number | null | undefined;
  onStopped: () => void;
}

/** "Stop workflow", its confirmation, and what a failed stop says. Mounted only on a stoppable run. */
function StopControl({ runId, chargedCredits, onStopped }: Readonly<StopControlProps>) {
  const { t } = useTranslation();
  const { runCancellation } = useFeatures();
  const cancel = useCancelRunMutation(runId);
  const [open, setOpen] = useState(false);
  const [creditsAtOpen, setCreditsAtOpen] = useState<number | null | undefined>();
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);

  if (!runCancellation) {
    return null;
  }

  const onOpen = () => {
    cancel.reset();
    setCreditsAtOpen(chargedCredits);
    setOpen(true);
  };
  const onStop = async () => {
    if (sending.current) return;
    sending.current = true;
    try {
      await cancel.mutateAsync();
      setOpen(false);
      onStopped();
    } catch {
      // The mutation holds the error, which the alert below reads.
      setOpen(false);
    } finally {
      sending.current = false;
    }
  };

  return (
    <div className="run-stop">
      <button type="button" className="run-stop-button" aria-haspopup="dialog" onClick={onOpen}>
        {t('workflow.stop.open')}
      </button>
      {cancel.isError && (
        <p role="alert" className="run-stop-error">
          {stopProblem(cancel.error, t)}
        </p>
      )}
      <StopRunDialog
        open={open}
        chargedCredits={creditsAtOpen}
        stopping={cancel.isPending}
        onKeep={() => setOpen(false)}
        onStop={() => void onStop()}
      />
    </div>
  );
}

/** The state `useTransitionNavigate` attaches when a member has just started this run. */
function isFocusRequest(state: unknown): boolean {
  return (
    typeof state === 'object' && state !== null && 'focusHeading' in state && !!state.focusHeading
  );
}

/** The uploaded file's name when the run starts from an upload and its input is a plain name. */
function uploadedFileName(run: RunResponse, steps: readonly RunStepResponse[]): string | undefined {
  const startsWithUpload = steps[0]?.mode === 'remote';
  return startsWithUpload && run.input && !looksLikeJson(run.input) ? run.input : undefined;
}

/** A run that failed without any step carrying the error, so the page must say so itself. */
function hasErrorWithoutStep(run: RunResponse, steps: readonly RunStepResponse[]): boolean {
  return run.status === 'error' && !steps.some((step) => step.status === 'error');
}

function prefersReducedMotion(): boolean {
  return (
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

interface RunHeaderProps {
  run: RunResponse;
  steps: readonly RunStepResponse[];
  isProductVideo: boolean;
  headingRef: RefObject<HTMLHeadingElement>;
  stopButton: ReactNode;
}

/** The run's heading (the product-video run gets its own header with the status pill) and the stop control. */
function RunHeader({
  run,
  steps,
  isProductVideo,
  headingRef,
  stopButton,
}: Readonly<RunHeaderProps>) {
  const { t } = useTranslation();
  if (isProductVideo) {
    return (
      <ProductVideoRunHeader
        title={runHeading(run.status, t)}
        headingRef={headingRef}
        status={run.status}
        statusLabel={t(RUN_BADGE_KEYS[run.status ?? ''] ?? 'workflow.step.state.pending')}
        startedAt={run.startedAt}
        finishedAt={run.finishedAt}
        steps={steps}
        stopControl={stopButton}
      />
    );
  }
  return (
    <>
      <PageHeading ref={headingRef} title={runHeading(run.status, t)} />
      <RunMetaRow run={run} />
      {stopButton}
    </>
  );
}

function findMcKeyframeStep(
  steps: NonNullable<RunResponse['steps']>,
  isMcTemplate: boolean,
  waitingStep: NonNullable<RunResponse['steps']>[number] | undefined,
) {
  if (
    !isMcTemplate ||
    waitingStep?.type !== 'APPROVAL_CHECKPOINT' ||
    waitingStep.stepOrder === undefined
  ) {
    return undefined;
  }
  return steps.find(
    (s) => s.stepOrder === waitingStep.stepOrder! - 1 && s.type === 'generate_keyframe',
  );
}

function isSingleShotProductVideo(
  steps: NonNullable<RunResponse['steps']>,
  isProductVideo: boolean,
  isMcTemplate: boolean,
): boolean {
  return (
    isProductVideo && !isMcTemplate && steps.filter((s) => s.type === 'generate_video').length === 1
  );
}

interface RunViewProps {
  run: RunResponse;
  runId: string;
  workflowId: string | undefined;
}

function RunView({ run, runId, workflowId }: Readonly<RunViewProps>) {
  const { t } = useTranslation();
  const panelId = useId();
  const panelRef = useRef<HTMLElement>(null);
  const inputPanelRef = useRef<HTMLElement>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const location = useLocation();
  const navigate = useNavigate();
  const wide = useRunCanvasWide();
  const split = useRunSplit();
  const [choice, setChoice] = useState<StepChoice>();
  const steps = run.steps ?? [];
  if (choice && choiceTakenBack(steps, run.status, choice)) {
    setChoice(undefined);
  }
  const selected = selectedStep(steps, run.status, choice);

  const asksForFocus = isFocusRequest(location.state);
  useEffect(() => {
    if (asksForFocus) {
      headingRef.current?.focus();
      // The request lives in the history entry, so a reload would repeat it.
      navigate(location.pathname + location.search + location.hash, {
        replace: true,
        state: null,
      });
    }
  }, [asksForFocus, location.pathname, location.search, location.hash, navigate]);
  // "Stop workflow" leaves with the status it was offered under, so focus moves to the heading.
  const [stopped, setStopped] = useState(false);
  useEffect(() => {
    if (stopped) headingRef.current?.focus();
  }, [stopped]);

  const capabilitiesQuery = useCapabilitiesQuery();
  const isProductVideo = isProductVideoRun(run, capabilitiesQuery.data?.productVideoWorkflowId);
  const isMcTemplate = isMcProductVideoRun(run);
  const waitingStep = needsYouStep(steps, run.status);
  const keyframeStep = findMcKeyframeStep(steps, isMcTemplate, waitingStep);
  const selectedState = selected ? stepState(selected, steps, run.status) : undefined;
  // The run input is shown only where the canvas is, and never on a Product Video run.
  const inputShown = wide && !isProductVideo && inputPicked(steps, run.status, choice);
  let announcement = '';
  if (inputShown) {
    announcement = t('workflow.inputPanel.title');
  } else if (selected && selectedState) {
    announcement = `${stepLabel(selected, t, steps, isProductVideo)}, ${stateWord(selectedState, t)}`;
  }

  const shownKey = inputShown ? RUN_INPUT_KEY : selected && stepKey(selected);
  const [announced, setAnnounced] = useState('');
  const previousKey = useRef(shownKey);
  useEffect(() => {
    if (previousKey.current !== shownKey) {
      previousKey.current = shownKey;
      setAnnounced(announcement);
    }
  }, [shownKey, announcement]);

  const fileName = uploadedFileName(run, steps);
  const failedWithoutStep = hasErrorWithoutStep(run, steps);
  const backTo = workflowId ?? run.workflowId;
  const brief = parseProductBrief(run.input);
  const finalVideo =
    isProductVideo && run.status === 'completed' ? findFinalVideoArtifact(steps) : null;

  // The panel that is shown after the pick is the one to bring into view, so the scroll waits for
  // the render the pick causes.
  const scrollPending = useRef(false);
  useEffect(() => {
    if (!scrollPending.current) {
      return;
    }
    scrollPending.current = false;
    (inputShown ? inputPanelRef : panelRef).current?.scrollIntoView({
      block: 'nearest',
      behavior: prefersReducedMotion() ? 'auto' : 'smooth',
    });
  });

  const onSelect = (stepId: string) => {
    const waitingOn = needsYouStep(steps, run.status);
    scrollPending.current = true;
    setChoice({
      stepId,
      runStatus: run.status,
      needsYouId: waitingOn && stepKey(waitingOn),
    });
  };

  const pipelineSteps = steps.map((step) => ({
    id: stepKey(step),
    name: stepLabel(step, t, steps, isProductVideo),
    run: step,
  }));
  // The step details stay mounted behind the input panel, so an unsaved approval edit survives a look
  // at the input.
  const detail = selected && (
    <div className="run-layout-detail">
      {inputShown && (
        <RunInputPanel id={panelId} panelRef={inputPanelRef} run={run} runId={runId} />
      )}
      <div hidden={inputShown}>
        <StepDetail
          id={inputShown ? `${panelId}-step` : panelId}
          panelRef={panelRef}
          runId={runId}
          step={selected}
          awaitingApproval={waitingStep !== undefined}
          needsYou={selectedState === 'needs-you'}
          state={stepState(selected, steps, run.status)}
          position={stepPosition(steps, selected)}
          name={stepLabel(selected, t, steps, isProductVideo)}
          runStatus={run.status}
          runStartedAt={run.startedAt}
          steps={steps}
          workflowId={backTo}
          fileName={fileName}
          isProductVideo={isProductVideo}
          isMcTemplate={isMcTemplate}
          isSingleShot={isSingleShotProductVideo(steps, isProductVideo, isMcTemplate)}
          keyframeStep={keyframeStep}
          stepTitle={stepLabel(selected, t, steps, isProductVideo)}
          productName={brief?.productName}
          onReopenScript={() => {
            const cp1 = steps.find((s) => s.stepOrder === 2 && s.type === 'APPROVAL_CHECKPOINT');
            if (cp1) {
              onSelect(stepKey(cp1));
            }
          }}
        />
      </div>
    </div>
  );

  const stopButton = STOPPABLE.has(run.status ?? '') ? (
    <StopControl
      runId={runId}
      chargedCredits={run.chargedCredits}
      onStopped={() => setStopped(true)}
    />
  ) : !isProductVideo && FINISHED.has(run.status ?? '') ? (
    <RetryRunControl runId={runId} workflowId={backTo} steps={steps} />
  ) : null;

  return (
    <div className={isProductVideo ? 'pv-run-shell' : undefined}>
      <RunHeader
        run={run}
        steps={steps}
        isProductVideo={isProductVideo}
        headingRef={headingRef}
        stopButton={stopButton}
      />
      <div role="status" className="visually-hidden">
        {announced}
      </div>
      {failedWithoutStep && (
        <p role="alert" className="run-step-error">
          {t(NO_MESSAGE)}
        </p>
      )}
      {fileName && <p className="run-file">{t('workflow.file', { name: fileName })}</p>}
      {brief ? (
        <ProductBriefBanner
          runId={runId}
          brief={brief}
          workflowId={backTo}
          showRetryAction={run.status === 'error' || run.status === 'cancelled'}
        />
      ) : (
        <RunInputs runId={runId} />
      )}
      {finalVideo && (
        <ProductVideoShowcaseCard
          runId={runId}
          workflowId={backTo}
          renderStep={finalVideo.step}
          artifact={finalVideo.artifact}
          steps={steps}
        />
      )}
      {selected && wide && (
        <div
          ref={split.gridRef}
          className="run-layout run-layout--canvas"
          style={{ '--run-split': `${split.percent}%` } as CSSProperties}
        >
          <div className="run-layout-canvas">
            <RunCanvas
              run={run}
              steps={pipelineSteps}
              selectedId={shownKey}
              onSelect={onSelect}
              panelId={panelId}
              inputSelectable={!isProductVideo}
            />
          </div>
          <RunSplitHandle binding={split.handle} />
          {detail}
        </div>
      )}
      {selected && !wide && (
        <div className="run-layout">
          <div className="run-layout-pipeline">
            <Pipeline
              steps={pipelineSteps}
              runStatus={run.status}
              selectedId={stepKey(selected)}
              onSelect={onSelect}
              panelId={panelId}
            />
          </div>
          {detail}
        </div>
      )}
      {run.status === 'completed' && (
        <div className="run-result">
          {run.insight && <RunInsightCard insight={run.insight} />}
          <RunEvalBar runId={runId} feedback={run.feedback} />
        </div>
      )}
      <RunLogPanel runId={runId} />
      {backTo && (
        <Link className="run-back-link action-link" to={`/workflows/${backTo}`}>
          {t('workflow.run.back')}
        </Link>
      )}
    </div>
  );
}

/**
 * `/workflows/:workflowId/runs/:runId` — follows the run by push until it reaches a terminal status: each
 * step advances pending -> running -> completed|error. Everything shown comes from the saved run,
 * so a run read long after it finished renders the same as it did then.
 */
export function RunProgressPage() {
  const { workflowId, runId } = useParams<{ workflowId: string; runId: string }>();
  const runQuery = useRunQuery(runId);
  const { t } = useTranslation();
  useRefreshOnboardingOnCompletion(runQuery.data?.status);

  if (!runId) {
    return <p role="alert">{t('workflow.run.noRun')}</p>;
  }
  if (runQuery.isLoading) {
    return (
      <BusyRegion label={t('workflow.run.loading')}>
        <Skeleton shape="card" />
        <Skeleton shape="row" count={3} />
      </BusyRegion>
    );
  }
  if (runQuery.isError || !runQuery.data) {
    // A run that is gone stays gone: retrying cannot help, so the way out is the list (R-012).
    if (runQuery.error instanceof ApiError && runQuery.error.status === 404) {
      return (
        <StatusBlock
          kind="error"
          message={problemDetailOf(runQuery.error) ?? t('workflow.run.notFound')}
          action={{ label: t('workflow.run.backToRuns'), to: '/runs' }}
        />
      );
    }
    return (
      <StatusBlock
        kind="error"
        message={problemDetailOf(runQuery.error) ?? t('workflow.run.loadError')}
        action={{ label: t('common.state.retry'), onClick: () => void runQuery.refetch() }}
      />
    );
  }
  return <RunView run={runQuery.data} runId={runId} workflowId={workflowId} />;
}
