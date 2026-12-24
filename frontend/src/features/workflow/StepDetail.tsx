import { ArrowCounterClockwise } from '@phosphor-icons/react';
import type { RunStepResponse } from '@flow-cortex/api-client';
import { useEffect, useReducer, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { ApprovalPanel } from './ApprovalPanel';
import {
  isFinalVideoStep,
  parseAdVideoScriptOutput,
  parseSpeechOutput,
  parseStoryboardOutput,
} from './ad-video/adVideoSchemas';
import { dubStepErrorKey, isDubWorkflow } from './dubWorkflow';
import { readText, runningAdvice } from './runResultModel';
import { StepActivityCard } from './StepActivityCard';
import { StepEditPanel } from './StepEditPanel';
import { StepFailureActions } from './StepFailureActions';
import { StepDownloads } from './StepDownloads';
import {
  formatSeconds,
  formatTime,
  stateWord,
  stepDuration,
  stepKey,
  stepNameId,
  type StepState,
} from './stepDisplay';
import { recoveryKey, stepErrorSentence } from './stepErrorMessages';
import { StatusGlyph, TypeGlyph } from './stepGlyphs';
import { StepOutcome } from './StepOutcome';
import { StepOutput } from './StepOutput';
import './StepResult.css';
import { StoredOutputDownload } from './StoredOutputDownload';
import { StoryboardOutputView } from './ad-video/StoryboardOutputView';
import { useReopenAdVideoScriptMutation } from './useWorkflows';

interface ResultHeaderProps {
  step: RunStepResponse;
  position: number;
  name: string;
  state: StepState;
}

/** "Result", the step's glyph, "N. name" and the status word the node shows. */
function ResultHeader({ step, position, name, state }: Readonly<ResultHeaderProps>) {
  const { t } = useTranslation();
  return (
    <div className="step-result-head">
      <span className="step-result-kicker">{t('workflow.result.label')}</span>
      <span className="step-result-title">
        <TypeGlyph type={step.type} />
        <span>{`${position}. ${name}`}</span>
      </span>
      <span className="run-step-status" data-state={state}>
        <StatusGlyph state={state} />
        {stateWord(state, t)}
      </span>
    </div>
  );
}

interface StepWorkingProps {
  step: RunStepResponse;
  state: StepState;
  runStatus: string | undefined;
  runStartedAt: string | undefined;
}

/**
 * A running step: waiting to start, or skeleton lines, the working line and its notes in one polite
 * region, and the progress bar outside it. One timer wakes the panel at the next note's threshold.
 */
function StepWorking({ step, state, runStatus, runStartedAt }: Readonly<StepWorkingProps>) {
  const { t } = useTranslation();
  const [wakeups, wake] = useReducer((count: number) => count + 1, 0);
  const advice = runningAdvice(
    { pickedUpAt: step.pickedUpAt, runStartedAt, runStatus, stepState: state },
    Date.now(),
  );
  const { nextChangeInMs } = advice;
  useEffect(() => {
    if (nextChangeInMs === null) {
      return;
    }
    const timer = setTimeout(wake, nextChangeInMs);
    return () => clearTimeout(timer);
  }, [nextChangeInMs, wakeups]);

  if (!step.pickedUpAt) {
    return <p className="run-step-waiting">{t('workflow.step.waitingToStart')}</p>;
  }
  const percent = step.progressPercent;
  return (
    <div className="step-result-working">
      <div className="step-result-skeleton" aria-hidden="true">
        <span className="step-result-skeleton-line" />
        <span className="step-result-skeleton-line" />
        <span className="step-result-skeleton-line" />
      </div>
      <output>
        <p className="step-result-working-line">{t('workflow.result.working')}</p>
        {advice.saved && <p className="step-result-note">{t('workflow.result.savedNote')}</p>}
        {advice.longRun === 1 && (
          <p className="step-result-note">{t('workflow.result.longRunNote')}</p>
        )}
        {advice.longRun === 2 && (
          <p className="step-result-note" data-tone="amber">
            {t('workflow.result.veryLongRunNote')}
          </p>
        )}
      </output>
      {percent !== undefined && percent !== null && (
        <p className="run-step-progress">
          <progress
            max={100}
            value={percent}
            aria-label={t('workflow.step.progress', { order: step.stepOrder })}
          />
          <span>{percent} %</span>
        </p>
      )}
    </div>
  );
}

function StepProgress({ step }: Readonly<{ step: RunStepResponse }>) {
  const { t } = useTranslation();
  if (step.status !== 'running') {
    return null;
  }
  if (!step.pickedUpAt) {
    return <p className="run-step-waiting">{t('workflow.step.waitingToStart')}</p>;
  }
  if (step.progressPercent === undefined || step.progressPercent === null) {
    return null;
  }
  return (
    <p className="run-step-progress">
      <progress
        max={100}
        value={step.progressPercent}
        aria-label={t('workflow.step.progress', { order: step.stepOrder })}
      />
      <span>{step.progressPercent} %</span>
    </p>
  );
}

interface StepDetailProps {
  id: string;
  panelRef: RefObject<HTMLElement>;
  runId: string;
  step: RunStepResponse;
  /** The run is paused for the member's approval, on this step or another. */
  awaitingApproval: boolean;
  /** The run is paused on this step: the panel shows the approval form. */
  needsYou: boolean;
  /** The state the node shows for this step. */
  state: StepState;
  /** The node's 1-based position and its label, for the result header. */
  position: number;
  name: string;
  runStatus: string | undefined;
  runStartedAt: string | undefined;
  /** Every step of the run and the run's workflow, for the retry, reset and execute actions. */
  steps?: readonly RunStepResponse[] | undefined;
  workflowId?: string | undefined;
  fileName: string | undefined;
  isAdVideo?: boolean | undefined;
  isMcTemplate?: boolean | undefined;
  isFilm?: boolean | undefined;
  isSingleShot?: boolean | undefined;
  keyframeStep?: RunStepResponse | undefined;
  stepTitle?: string | undefined;
  productName?: string | undefined;
  onReopenScript?: (() => void) | undefined;
}

function visibleAdVideoArtifacts(
  stepType: string | undefined,
  artifacts: readonly NonNullable<RunStepResponse['outputs']>[number][],
) {
  if (
    isFinalVideoStep(stepType) ||
    stepType === 'generate_video' ||
    stepType === 'lipsync_video'
  ) {
    return artifacts.filter((a) => a.mime?.startsWith('video/') || a.name.endsWith('.mp4'));
  }
  if (stepType === 'generate_speech') {
    return artifacts.filter(
      (a) => a.mime?.startsWith('audio/') || a.name.endsWith('.wav') || a.name.endsWith('.mp3'),
    );
  }
  if (stepType === 'generate_keyframe') {
    return artifacts.filter(
      (a) => a.mime?.startsWith('image/') || /\.(jpe?g|png|webp)$/i.test(a.name),
    );
  }
  return [];
}

type CompletedAdVideoStepDetailProps = Pick<
  StepDetailProps,
  'id' | 'panelRef' | 'runId' | 'step' | 'name' | 'state' | 'isSingleShot'
> & { showcaseId: string };

export function CompletedAdVideoStepDetail({
  id,
  panelRef,
  runId,
  step,
  name,
  state,
  isSingleShot,
  showcaseId,
}: Readonly<CompletedAdVideoStepDetailProps>) {
  const { t } = useTranslation();
  const headingId = `${id}-name`;
  const type = step.type;
  const completed = step.status === 'completed';
  const output = completed ? readText(step.editedOutput ?? step.output) : undefined;
  const script = type === 'generate_script' ? parseAdVideoScriptOutput(output) : null;
  const storyboard = type === 'generate_storyboard' ? parseStoryboardOutput(output) : null;
  const stepOrder = step.stepOrder;
  const artifacts =
    completed && stepOrder !== undefined && !isFinalVideoStep(type)
      ? visibleAdVideoArtifacts(type, step.outputs ?? [])
      : [];
  const audioDuration =
    type === 'generate_speech' && artifacts.length > 0
      ? parseSpeechOutput(output)?.durationMs
      : undefined;
  const isApproval = type === 'APPROVAL_CHECKPOINT';
  const isRender = isFinalVideoStep(type) && completed;

  return (
    <section id={id} ref={panelRef} className="step-detail" aria-labelledby={headingId}>
      <div className="step-result-head pv-completed-step-heading">
        <h3 id={headingId}>{name}</h3>
        <span className="run-step-status" data-state={state}>
          <StatusGlyph state={state} />
          {stateWord(state, t)}
        </span>
      </div>
      <div key={stepKey(step)} className="step-detail-body">
        {script && <p className="run-step-output">{script}</p>}
        {storyboard && <StoryboardOutputView storyboard={storyboard} isSingleShot={isSingleShot} />}
        {audioDuration !== undefined && (
          <p className="pv-completed-audio-duration">
            {t('workflow.run.audioDuration', {
              duration: formatSeconds(audioDuration / 1000, t, activeLocale()),
            })}
          </p>
        )}
        {stepOrder !== undefined &&
          artifacts.map((artifact) => (
            <StoredOutputDownload
              key={artifact.name}
              runId={runId}
              stepOrder={stepOrder}
              output={artifact}
              allowDownload={false}
            />
          ))}
        {isRender && (
          <a className="action-link" href={`#${showcaseId}`}>
            {t('workflow.run.viewFinalVideo')}
          </a>
        )}
        {!isApproval && !isRender && !script && !storyboard && artifacts.length === 0 && (
          <p className="step-result-pending">{t('workflow.run.noStepPreview')}</p>
        )}
      </div>
    </section>
  );
}

interface StepRunningSectionProps {
  step: RunStepResponse;
  status: string;
  state: StepState;
  needsYou: boolean;
  isAdVideo: boolean;
  isFilm: boolean | undefined;
  runStatus: string | undefined;
  runStartedAt: string | undefined;
  stepTitle: string | undefined;
  productName: string | undefined;
}

function StepRunningSection({
  step,
  status,
  state,
  needsYou,
  isAdVideo,
  isFilm,
  runStatus,
  runStartedAt,
  stepTitle,
  productName,
}: Readonly<StepRunningSectionProps>) {
  const { t } = useTranslation();
  if (isAdVideo && !needsYou && (status === 'running' || status === 'pending')) {
    return (
      <StepActivityCard
        step={step}
        stepTitle={stepTitle ?? t('workflow.step.fallback', { order: step.stepOrder })}
        productName={productName}
        isFilm={isFilm}
      />
    );
  }
  if (isAdVideo) {
    return <StepProgress step={step} />;
  }
  if (status === 'running') {
    return (
      <StepWorking
        step={step}
        state={state}
        runStatus={runStatus}
        runStartedAt={runStartedAt}
      />
    );
  }
  return null;
}

interface StepErrorSectionProps {
  runId: string;
  step: RunStepResponse;
  steps: readonly RunStepResponse[];
  runStatus: string | undefined;
  workflowId: string | undefined;
  isAdVideo: boolean;
  locale: ReturnType<typeof activeLocale>;
  onReopenScript: (() => void) | undefined;
}

function StepErrorSection({
  runId,
  step,
  steps,
  runStatus,
  workflowId,
  isAdVideo,
  locale,
  onReopenScript,
}: Readonly<StepErrorSectionProps>) {
  const { t } = useTranslation();
  const reopenScript = useReopenAdVideoScriptMutation(runId);
  if (step.errorCode === 'run_cancelled' || runStatus === 'cancelled') {
    return <p className="result-note run-step-stopped">{t('workflow.stepError.run_cancelled')}</p>;
  }
  const advice = recoveryKey(step.failure?.recovery);
  const dubKey = isDubWorkflow(steps) ? dubStepErrorKey(step.errorCode) : null;
  const canReopenScript =
    isAdVideo &&
    step.type === 'generate_speech' &&
    (step.errorCode === 'speech_too_long' || step.errorCode === 'provider_request_failed');

  return (
    <div className="run-step-failure">
      <p role="alert" className="run-step-error">
        {dubKey
          ? t(dubKey)
          : stepErrorSentence(
              step.errorCode,
              step.errorMessage,
              step.mode === 'remote',
              t,
              locale,
              step.type,
              step.failure?.category,
            )}
        {advice && (
          <>
            <br />
            {t(advice)}
          </>
        )}
      </p>
      <StepFailureActions
        runId={runId}
        step={step}
        steps={steps}
        runStatus={runStatus}
        workflowId={workflowId}
        isAdVideo={isAdVideo}
      />
      {canReopenScript && (
        <div className="run-step-failure-actions">
          <button
            type="button"
            className="btn-secondary"
            disabled={reopenScript.isPending}
            onClick={() => {
              reopenScript.mutate(undefined, {
                onSuccess: () => onReopenScript?.(),
              });
            }}
          >
            <ArrowCounterClockwise size={16} aria-hidden="true" />{' '}
            {reopenScript.isPending
              ? t('workflow.step.reopeningScript')
              : t('workflow.step.reopenScript')}
          </button>
          {reopenScript.isError && (
            <p role="alert" className="run-step-error">
              {t('workflow.step.reopenScriptFailed')}
            </p>
          )}
        </div>
      )}
    </div>
  );
}

/** The details of the selected step: progress, output, downloads, or the failure and its code. */
export function StepDetail({
  id,
  panelRef,
  runId,
  step,
  awaitingApproval,
  needsYou,
  state,
  position,
  name,
  runStatus,
  runStartedAt,
  steps = [],
  workflowId,
  fileName,
  isAdVideo = false,
  isMcTemplate = false,
  isFilm = false,
  isSingleShot = false,
  keyframeStep,
  stepTitle,
  productName,
  onReopenScript,
}: Readonly<StepDetailProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const status = step.status ?? 'pending';
  const outputs = step.outputs ?? [];
  const details = outputs.find((output) => output.mime === 'application/json');
  const artifacts = outputs.filter((output) => output.mime !== 'application/json');
  const displayedArtifacts = isAdVideo
    ? visibleAdVideoArtifacts(step.type, artifacts)
    : artifacts;
  const shownOutput = readText(step.editedOutput ?? step.output);
  const storyboard =
    isAdVideo && step.type === 'generate_storyboard'
      ? parseStoryboardOutput(shownOutput)
      : null;
  const allowDownloadForStep = !isAdVideo || isFinalVideoStep(step.type);
  const stepOrder = step.stepOrder;
  const duration = stepDuration(step, t, locale);
  const started = formatTime(step.startedAt, locale);
  const finished = formatTime(step.finishedAt, locale);
  const showCompletedAdVideoOutput = status === 'completed' && isAdVideo;
  const downloadLabelFor = (artifactName: string) =>
    isAdVideo && isFinalVideoStep(step.type)
      ? t('workflow.download.downloadFinalStepVideo', { name: artifactName })
      : undefined;

  return (
    <section
      id={id}
      ref={panelRef}
      className="step-detail"
      aria-labelledby={stepNameId(stepKey(step))}
    >
      {!isAdVideo && (
        <ResultHeader step={step} position={position} name={name} state={state} />
      )}
      {(duration || started || finished) && (
        <div className="step-timing-bar">
          {duration && (
            <span className="step-timing-pill" title={t('workflow.step.timing.timeTaken')}>
              <span className="timing-label">{t('workflow.step.timing.duration')}</span>
              <span className="timing-val">{duration}</span>
            </span>
          )}
          {started && (
            <span className="step-timing-pill" title={t('workflow.step.timing.startTime')}>
              <span className="timing-label">{t('workflow.step.timing.started')}</span>
              <span className="timing-val">{started}</span>
            </span>
          )}
          {finished && (
            <span className="step-timing-pill" title={t('workflow.step.timing.finishTime')}>
              <span className="timing-label">{t('workflow.step.timing.finished')}</span>
              <span className="timing-val">{finished}</span>
            </span>
          )}
        </div>
      )}

      {awaitingApproval && (
        // Stays mounted while another step is shown, so an unsaved edit is still there on return.
        <div className="step-detail-body" hidden={!needsYou}>
          <ApprovalPanel runId={runId} isMcTemplate={isMcTemplate} keyframeStep={keyframeStep} />
        </div>
      )}
      <div key={stepKey(step)} className="step-detail-body">
        <StepRunningSection
          step={step}
          status={status}
          state={state}
          needsYou={needsYou}
          isAdVideo={isAdVideo}
          isFilm={isFilm}
          runStatus={runStatus}
          runStartedAt={runStartedAt}
          stepTitle={stepTitle}
          productName={productName}
        />
        {!isAdVideo && status === 'pending' && !needsYou && (
          <p className="step-result-pending">{t('workflow.result.noResultYet')}</p>
        )}
        {status === 'pending' && !needsYou && (
          <StepFailureActions
            runId={runId}
            step={step}
            steps={steps}
            runStatus={runStatus}
            workflowId={workflowId}
            isAdVideo={isAdVideo}
          />
        )}
        {!isAdVideo && status === 'skipped' && (
          <p className="step-result-pending">{t('workflow.result.skipped')}</p>
        )}
        {status === 'completed' && !isAdVideo && (
          <StepOutcome step={step} text={shownOutput} />
        )}
        {showCompletedAdVideoOutput && storyboard && (
          <StoryboardOutputView storyboard={storyboard} isSingleShot={isSingleShot} />
        )}
        {showCompletedAdVideoOutput && !storyboard && shownOutput && (
          <StepOutput output={shownOutput} hideRaw />
        )}
        {!(isAdVideo && runStatus === 'completed') && (
          <StepEditPanel runId={runId} step={step} />
        )}
        {status === 'completed' && !isAdVideo && details && stepOrder !== undefined && (
          <StepDownloads
            runId={runId}
            stepOrder={stepOrder}
            output={readText(step.output)}
            details={details}
            fileName={fileName}
          />
        )}
        {status === 'completed' &&
          stepOrder !== undefined &&
          displayedArtifacts.map((artifact) => (
            <StoredOutputDownload
              key={artifact.name}
              runId={runId}
              stepOrder={stepOrder}
              output={artifact}
              allowDownload={allowDownloadForStep}
              downloadLabel={downloadLabelFor(artifact.name)}
              videoTitle={
                step.type === 'compose_sales_dub'
                  ? t('workflow.download.video', { name: artifact.name })
                  : undefined
              }
            />
          ))}
        {status === 'error' && (
          <StepErrorSection
            runId={runId}
            step={step}
            steps={steps}
            runStatus={runStatus}
            workflowId={workflowId}
            isAdVideo={isAdVideo}
            locale={locale}
            onReopenScript={onReopenScript}
          />
        )}
      </div>
    </section>
  );
}
