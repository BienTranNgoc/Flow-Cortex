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
import { PassportCard } from '../passport/PassportCard';
import { WordingCard } from '../wording/WordingCard';
import './WorkflowPages.css';
import './ad-video/AdVideoStudio.css';
import { Pipeline } from './Pipeline';
import { AdVideoCompletedInputs } from './ad-video/AdVideoCompletedInputs';
import {
  AD_VIDEO_COMPLETION_DELAY_MS,
  AdVideoCompletionBanner,
} from './ad-video/AdVideoCompletionBanner';
import { ProductBriefBanner } from './ad-video/ProductBriefBanner';
import { AdVideoRunHeader } from './ad-video/AdVideoRunHeader';
import { AdVideoShowcaseCard } from './ad-video/AdVideoShowcaseCard';
import {
  findFinalVideoArtifact,
  isMcAdVideoRun,
  isAdVideoRun,
  parseProductBrief,
} from './ad-video/adVideoSchemas';
import { DubResultVideo } from './DubResultVideo';
import { dubVideo, isDubWorkflow } from './dubWorkflow';
import { RunCanvas, useRunCanvasWide } from './RunCanvas';
import { CvCheckHistoryView } from '../cvCheck/CvCheckHistoryView';
import { RunEvalBar } from './RunEvalBar';
import { RunInputPanel } from './RunInputPanel';
import { RunInputs } from './RunInputs';
import { RunInsightCard } from './RunInsightCard';
import { RunLogPanel } from './RunLogPanel';
import { RetryRunControl } from './RetryRunControl';
import { RunMetaRow } from './RunMetaRow';
import { PinSampleControl } from './showcase/PinSampleControl';
import { CompletedRunReviews } from './reviews/WorkflowReviews';
import { useRefreshReviewsOnCompletion } from './reviews/useReviews';
import { stepPosition } from './runResultModel';
import { RunSplitHandle } from './RunSplitHandle';
import { CompletedAdVideoStepDetail, StepDetail } from './StepDetail';
import { StopRunDialog } from './StopRunDialog';
import { looksLikeJson } from './runCanvasModel';
import {
  RUN_INPUT_KEY,
  choiceTakenBack,
  inputPicked,
  needsYouStep,
  reviewApproved,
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
        <svg
          className="run-stop-icon"
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="currentColor"
          aria-hidden="true"
        >
          <rect x="6" y="6" width="12" height="12" rx="2" />
        </svg>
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
  isAdVideo: boolean;
  headingRef: RefObject<HTMLHeadingElement>;
  stopButton: ReactNode;
  showAdVideoProgress: boolean;
}

/** The run's heading (the ad-video run gets its own header with the status pill) and the stop control. */
function RunHeader({
  run,
  steps,
  isAdVideo,
  headingRef,
  stopButton,
  showAdVideoProgress,
}: Readonly<RunHeaderProps>) {
  const { t } = useTranslation();
  if (isAdVideo) {
    return (
      <AdVideoRunHeader
        title={runHeading(run.status, t)}
        headingRef={headingRef}
        status={run.status}
        statusLabel={t(RUN_BADGE_KEYS[run.status ?? ''] ?? 'workflow.step.state.pending')}
        startedAt={run.startedAt}
        finishedAt={run.finishedAt}
        steps={steps}
        stopControl={stopButton}
        showProgress={showAdVideoProgress}
      />
    );
  }
  return (
    <>
      <PageHeading
        ref={headingRef}
        breadcrumbs={[
          { label: t('common.nav.runs'), to: '/runs' },
          { label: runHeading(run.status, t) },
        ]}
        title={runHeading(run.status, t)}
        actions={stopButton}
      />
      <RunMetaRow run={run} />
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

function isSingleShotAdVideo(
  steps: readonly RunStepResponse[],
  isAdVideo: boolean,
  isMcTemplate: boolean,
): boolean {
  return (
    isAdVideo && !isMcTemplate && steps.filter((s) => s.type === 'generate_video').length === 1
  );
}

function useAdVideoCompletionTransition(
  hasFinalVideo: boolean,
  runStatus: string | undefined,
  headingRef: RefObject<HTMLHeadingElement>,
) {
  const [sawActiveRun, setSawActiveRun] = useState(() => runStatus !== 'completed');
  const [transitionDone, setTransitionDone] = useState(false);
  const completionBannerRef = useRef<HTMLElement>(null);
  const focusAfterTransitionRef = useRef(false);

  if (runStatus && runStatus !== 'completed' && !sawActiveRun) {
    setSawActiveRun(true);
  }

  const celebratingCompletion = hasFinalVideo && sawActiveRun && !transitionDone;
  const showFinalShowcase = hasFinalVideo && !celebratingCompletion;

  useEffect(() => {
    if (!celebratingCompletion) return;
    const timer = window.setTimeout(() => {
      if (completionBannerRef.current?.contains(document.activeElement)) {
        focusAfterTransitionRef.current = true;
      }
      setTransitionDone(true);
    }, AD_VIDEO_COMPLETION_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [celebratingCompletion]);

  useEffect(() => {
    if (showFinalShowcase && focusAfterTransitionRef.current) {
      focusAfterTransitionRef.current = false;
      headingRef.current?.focus();
    }
  }, [showFinalShowcase, headingRef]);

  const viewNow = () => {
    focusAfterTransitionRef.current = true;
    setTransitionDone(true);
  };

  return { celebratingCompletion, showFinalShowcase, completionBannerRef, viewNow };
}

function buildAnnouncement(
  inputShown: boolean,
  selected: RunStepResponse | undefined,
  selectedState: ReturnType<typeof stepState> | undefined,
  steps: readonly RunStepResponse[],
  isAdVideo: boolean,
  t: TFunction,
): string {
  if (inputShown) return t('workflow.inputPanel.title');
  if (selected && selectedState) {
    return `${stepLabel(selected, t, steps, isAdVideo)}, ${stateWord(selectedState, t)}`;
  }
  return '';
}

function resolveStopControl(
  run: RunResponse,
  runId: string,
  backTo: string | undefined,
  steps: readonly RunStepResponse[],
  isAdVideo: boolean,
  onStopped: () => void,
): ReactNode {
  if (STOPPABLE.has(run.status ?? '')) {
    return (
      <StopControl runId={runId} chargedCredits={run.chargedCredits} onStopped={onStopped} />
    );
  }
  if (!isAdVideo && FINISHED.has(run.status ?? '')) {
    return <RetryRunControl runId={runId} workflowId={backTo} steps={steps} />;
  }
  return null;
}

interface RunDetailsProps {
  id: string;
  open: boolean;
  onToggle: () => void;
  children: ReactNode;
}

/** The steps and inputs of a finished run, folded under its result and mounted only while open. */
function RunDetails({ id, open, onToggle, children }: Readonly<RunDetailsProps>) {
  const { t } = useTranslation();
  return (
    <section className="run-log" aria-labelledby={`${id}-title`}>
      <h2 className="run-log-title" id={`${id}-title`}>
        <button
          type="button"
          className="run-log-toggle"
          aria-expanded={open}
          aria-controls={id}
          onClick={onToggle}
        >
          {t('workflow.run.details')}
        </button>
      </h2>
      <div id={id} className="run-log-body" hidden={!open}>
        {open && children}
      </div>
    </section>
  );
}

interface CompletedAdVideoViewProps {
  header: ReactNode;
  showcaseId: string;
  detailsId: string;
  panelId: string;
  panelRef: RefObject<HTMLElement>;
  run: RunResponse;
  runId: string;
  backTo: string | undefined;
  finalVideo: NonNullable<ReturnType<typeof findFinalVideoArtifact>>;
  steps: readonly RunStepResponse[];
  brief: ReturnType<typeof parseProductBrief>;
  announced: string;
  detailsOpen: boolean;
  onToggleDetails: () => void;
  wide: boolean;
  canvas: ReactNode;
  pipeline: ReactNode;
  selected: RunStepResponse | undefined;
  selectedState: ReturnType<typeof stepState> | undefined;
  isAdVideo: boolean;
  isMcTemplate: boolean;
  fileName: string | undefined;
}

function CompletedAdVideoView({
  header,
  showcaseId,
  detailsId,
  panelId,
  panelRef,
  run,
  runId,
  backTo,
  finalVideo,
  steps,
  brief,
  announced,
  detailsOpen,
  onToggleDetails,
  wide,
  canvas,
  pipeline,
  selected,
  selectedState,
  isAdVideo,
  isMcTemplate,
  fileName,
}: Readonly<CompletedAdVideoViewProps>) {
  const { t } = useTranslation();
  return (
    <div className="pv-run-shell">
      {header}
      <div className="pv-completed-run">
        <AdVideoShowcaseCard
          id={showcaseId}
          runId={runId}
          workflowId={backTo}
          renderStep={finalVideo.step}
          artifact={finalVideo.artifact}
          steps={steps}
          productName={brief?.productName}
          feedback={<RunEvalBar runId={runId} feedback={run.feedback} compact />}
        />
        <output className="visually-hidden">{announced}</output>
        {backTo && <CompletedRunReviews workflowId={backTo} />}
        {run.insight && <RunInsightCard insight={run.insight} />}
        <RunDetails id={detailsId} open={detailsOpen} onToggle={onToggleDetails}>
          <div className="pv-run-details">
            {wide ? canvas : pipeline}
            {selected && selectedState ? (
              <CompletedAdVideoStepDetail
                id={panelId}
                panelRef={panelRef}
                runId={runId}
                step={selected}
                name={stepLabel(selected, t, steps, isAdVideo)}
                state={selectedState}
                isSingleShot={isSingleShotAdVideo(steps, isAdVideo, isMcTemplate)}
                showcaseId={showcaseId}
              />
            ) : (
              <p className="run-canvas__hint pv-completed-step-hint">
                {t('workflow.pipeline.hint')}
              </p>
            )}
            <AdVideoCompletedInputs
              runId={runId}
              brief={brief}
              isMcTemplate={isMcTemplate}
              steps={steps}
              fileName={fileName}
            />
          </div>
        </RunDetails>
        <RunLogPanel runId={runId} />
      </div>
    </div>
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
  const detailsId = useId();
  const showcaseId = useId();
  const panelRef = useRef<HTMLElement>(null);
  const inputPanelRef = useRef<HTMLElement>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const location = useLocation();
  const navigate = useNavigate();
  const wide = useRunCanvasWide();
  const split = useRunSplit();
  const [choice, setChoice] = useState<StepChoice>();
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [completedStepId, setCompletedStepId] = useState<string>();
  const steps = run.steps ?? [];
  if (choice && choiceTakenBack(steps, run.status, choice)) {
    setChoice(undefined);
  }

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
  const isAdVideo = isAdVideoRun(run, capabilitiesQuery.data?.adVideoWorkflowId);
  // A completed run leads with its result; what started it and "Retry run" follow the steps.
  const resultFirst = run.status === 'completed' && !isAdVideo;
  // Completion can take away the control that had focus; the heading then says what happened.
  const lastFocused = useRef<EventTarget | null>(null);
  useEffect(() => {
    const remember = (event: FocusEvent) => {
      lastFocused.current = event.target;
    };
    document.addEventListener('focusin', remember);
    return () => document.removeEventListener('focusin', remember);
  }, []);
  useEffect(() => {
    const left = lastFocused.current;
    if (!resultFirst || !(left instanceof Element) || left.isConnected) return;
    if (document.activeElement === document.body) headingRef.current?.focus();
  }, [resultFirst]);
  const finalVideo =
    isAdVideo && run.status === 'completed' ? findFinalVideoArtifact(steps) : null;
  const { celebratingCompletion, showFinalShowcase, completionBannerRef, viewNow } =
    useAdVideoCompletionTransition(Boolean(finalVideo), run.status, headingRef);

  const selected = showFinalShowcase
    ? steps.find((step) => stepKey(step) === completedStepId)
    : selectedStep(steps, run.status, choice);
  const isMcTemplate = isMcAdVideoRun(run);
  const waitingStep = needsYouStep(steps, run.status);
  const keyframeStep = findMcKeyframeStep(steps, isMcTemplate, waitingStep);
  const selectedState = selected ? stepState(selected, steps, run.status) : undefined;
  // The run input is shown only where the canvas is, and never on a Ad Video run.
  const inputShown = wide && !isAdVideo && inputPicked(steps, run.status, choice);
  const announcement = buildAnnouncement(inputShown, selected, selectedState, steps, isAdVideo, t);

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
  const dub = isDubWorkflow(steps);
  // Without a video there is nothing to put first, so the steps stay in view.
  const foldDetails = resultFirst && dub && dubVideo(steps) !== null;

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
    if (showFinalShowcase) {
      const opening = shownKey !== stepId;
      scrollPending.current = opening;
      setCompletedStepId(opening ? stepId : undefined);
      return;
    }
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
    name: stepLabel(step, t, steps, isAdVideo),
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
          name={stepLabel(selected, t, steps, isAdVideo)}
          runStatus={run.status}
          runStartedAt={run.startedAt}
          steps={steps}
          workflowId={backTo}
          fileName={fileName}
          isAdVideo={isAdVideo}
          isMcTemplate={isMcTemplate}
          isSingleShot={isSingleShotAdVideo(steps, isAdVideo, isMcTemplate)}
          keyframeStep={keyframeStep}
          stepTitle={stepLabel(selected, t, steps, isAdVideo)}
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

  const inputs = brief ? (
    <ProductBriefBanner
      runId={runId}
      brief={brief}
      workflowId={backTo}
      isMcTemplate={isMcTemplate}
      showRetryAction={run.status === 'error' || run.status === 'cancelled'}
    />
  ) : (
    <RunInputs runId={runId} collapsible fileName={fileName} />
  );
  const canvas = (
    <RunCanvas
      run={run}
      steps={pipelineSteps}
      selectedId={shownKey}
      onSelect={onSelect}
      panelId={showFinalShowcase && !selected ? undefined : panelId}
      inputSelectable={!isAdVideo}
      compact={showFinalShowcase}
    />
  );
  const pipeline = (
    <Pipeline
      steps={pipelineSteps}
      runStatus={run.status}
      selectedId={selected && stepKey(selected)}
      onSelect={onSelect}
      panelId={showFinalShowcase && !selected ? undefined : panelId}
      showHint={!showFinalShowcase}
    />
  );

  const stopButton = resolveStopControl(run, runId, backTo, steps, isAdVideo, () =>
    setStopped(true),
  );

  const header = (
    <RunHeader
      run={run}
      steps={steps}
      isAdVideo={isAdVideo}
      headingRef={headingRef}
      stopButton={resultFirst ? null : stopButton}
      showAdVideoProgress={!showFinalShowcase}
    />
  );

  if (showFinalShowcase && finalVideo) {
    return (
      <CompletedAdVideoView
        header={header}
        showcaseId={showcaseId}
        detailsId={detailsId}
        panelId={panelId}
        panelRef={panelRef}
        run={run}
        runId={runId}
        backTo={backTo}
        finalVideo={finalVideo}
        steps={steps}
        brief={brief}
        announced={announced}
        detailsOpen={detailsOpen}
        onToggleDetails={() => {
          if (detailsOpen) setCompletedStepId(undefined);
          setDetailsOpen(!detailsOpen);
        }}
        wide={wide}
        canvas={canvas}
        pipeline={pipeline}
        selected={selected}
        selectedState={selectedState}
        isAdVideo={isAdVideo}
        isMcTemplate={isMcTemplate}
        fileName={fileName}
      />
    );
  }

  // A check made on the CV Checker page is recorded with its one step under the run's own id.
  if (steps.length === 1 && steps[0]?.type === 'evaluate_cv' && steps[0].id === run.id) {
    return <CvCheckHistoryView run={run} step={steps[0]} />;
  }

  const layout = (
    <>
      {selected && wide && (
        <div
          ref={split.gridRef}
          className="run-layout run-layout--canvas"
          style={{ '--run-split': `${split.percent}%` } as CSSProperties}
        >
          <div className="run-layout-canvas">{canvas}</div>
          <RunSplitHandle binding={split.handle} />
          {detail}
        </div>
      )}
      {selected && !wide && (
        <div className="run-layout">
          <div className="run-layout-pipeline">{pipeline}</div>
          {detail}
        </div>
      )}
    </>
  );
  const afterSteps = (
    <>
      {stopButton}
      {inputs}
    </>
  );

  return (
    <div className={isAdVideo ? 'pv-run-shell' : undefined}>
      {header}
      {celebratingCompletion && (
        <AdVideoCompletionBanner
          bannerRef={completionBannerRef}
          stepCount={steps.length}
          onViewNow={viewNow}
        />
      )}
      <output className="visually-hidden">{announced}</output>
      {failedWithoutStep && (
        <p role="alert" className="run-step-error">
          {t(NO_MESSAGE)}
        </p>
      )}
      {!resultFirst && inputs}
      {dub && run.status === 'error' && backTo && (
        <Link className="run-dub-again action-link" to={`/workflows/${backTo}`}>
          {t('dub.run.again')}
        </Link>
      )}
      {dub && run.status === 'completed' && (
        <div className="dub-result">
          <DubResultVideo runId={runId} steps={steps} />
          <PassportCard runId={runId} />
        </div>
      )}
      {/* One slot, so steps that are not folded stay mounted when the run completes. */}
      {foldDetails ? (
        <RunDetails id={detailsId} open={detailsOpen} onToggle={() => setDetailsOpen(!detailsOpen)}>
          {layout}
          {afterSteps}
        </RunDetails>
      ) : (
        layout
      )}
      {resultFirst && !foldDetails && afterSteps}
      {dub && reviewApproved(steps) && <WordingCard runId={runId} />}
      {run.status === 'completed' && (
        <div className="run-result">
          {run.insight && <RunInsightCard insight={run.insight} />}
          <RunEvalBar runId={runId} feedback={run.feedback} />
          {backTo && !isAdVideo && <PinSampleControl runId={runId} workflowId={backTo} />}
          {backTo && <CompletedRunReviews workflowId={backTo} />}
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
  useRefreshReviewsOnCompletion(workflowId ?? runQuery.data?.workflowId, runQuery.data?.status);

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
  return <RunView key={runId} run={runQuery.data} runId={runId} workflowId={workflowId} />;
}
