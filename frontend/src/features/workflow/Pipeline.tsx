import type { RunStepResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import { deliverySentence, parseDelivery } from './deliveryModel';
import './Pipeline.css';
import {
  edgeState,
  stateWord,
  stepDuration,
  stepNameId,
  stepState,
  type StepState,
} from './stepDisplay';
import { outputFields, parseReport } from './stepOutputFields';
import { StatusGlyph, TypeGlyph } from './stepGlyphs';
import { StepNodeMediaPreview } from './StepNodeMediaPreview';

export interface PipelineStep {
  id: string;
  name: string;
  /** The saved run step; a step without one is drawn as a plain list item. */
  run?: RunStepResponse;
  /** The step's own order in its workflow, when known; display position otherwise. */
  order?: number | undefined;
  /** Optional concise summary line shown inside the node when structured output fields are absent. */
  summary?: string | undefined;
}

interface PipelineProps {
  steps: readonly PipelineStep[];
  runStatus?: string | undefined;
  selectedId?: string | undefined;
  /** Present on a run: nodes become buttons that report the step to open. */
  onSelect?: (id: string) => void;
  panelId?: string | undefined;
  showHint?: boolean;
  /** Order (1-based) of the step a refused start names as not fully configured. */
  problemOrder?: number | undefined;
  /** Keeps the steps in one column where the list has only part of the page width. */
  stacked?: boolean;
}

const CURRENT_STATES: ReadonlySet<StepState> = new Set(['waiting', 'running', 'needs-you']);

/**
 * "Retried N×" for a redelivered job, else what a completed step gave: where a delivery went, nothing for a
 * chart, the first labelled field of any other report.
 */
function metaLine(step: RunStepResponse, t: TFunction): string {
  const deliveries = step.deliveryCount ?? 0;
  if (deliveries >= 1) {
    return t('workflow.pipeline.retried', { n: deliveries });
  }
  if (step.status !== 'completed' || !step.output || step.type === 'table.chart') {
    return '';
  }
  if (step.type?.endsWith('.deliver')) {
    const delivery = parseDelivery(step.output);
    return delivery ? deliverySentence(delivery, t) : '';
  }
  const report = parseReport(step.output);
  const first = report ? outputFields(report, t, activeLocale())[0] : undefined;
  return first ? `${first.label}: ${first.value}` : '';
}

/**
 * "Charged N / estimate M credits" for a step; "no estimate" in place of M when the step cannot be priced; null
 * while credits are off (the API then sends null, or nothing, for the charge).
 */
function creditsLine(step: RunStepResponse, t: TFunction): string | null {
  const charged = step.chargedCredits;
  if (typeof charged !== 'number') {
    return null;
  }
  const locale = activeLocale();
  const estimate = step.estimatedCredits;
  if (typeof estimate !== 'number') {
    return t('workflow.runStep.creditsNoEstimate', {
      count: charged,
      charged: formatCredits(charged, locale),
    });
  }
  return t('workflow.runStep.creditsBoth', {
    count: estimate,
    charged: formatCredits(charged, locale),
    estimate: formatCredits(estimate, locale),
  });
}

export interface PipelineNodeProps {
  step: PipelineStep;
  order: number;
  state: StepState | undefined;
  selected: boolean;
  panelId: string | undefined;
  onSelect: ((id: string) => void) | undefined;
  problem: boolean;
  /** Time since a worker picked the step up, shown where a finished duration would be. */
  elapsed?: string | undefined;
  /** Id of the element holding the name; the default is unique per step on a page. */
  nameId?: string | undefined;
  buttonRef?: ((button: HTMLButtonElement | null) => void) | undefined;
  runId?: string | undefined;
}

export function PipelineNode({
  step,
  order,
  state,
  selected,
  panelId,
  onSelect,
  problem,
  elapsed,
  nameId,
  buttonRef,
  runId,
}: Readonly<PipelineNodeProps>) {
  const { t } = useTranslation();
  const finished = step.run ? stepDuration(step.run, t, activeLocale()) : null;
  const duration = finished ?? elapsed ?? null;
  const durationTitle = finished
    ? t('workflow.step.timing.timeTaken')
    : t('workflow.canvas.elapsed', { time: elapsed });
  const credits = step.run ? creditsLine(step.run, t) : null;
  const content = (
    <>
      <span className="pipeline-order">{order}</span>
      <span className="pipeline-type">
        <TypeGlyph type={step.run?.type} />
      </span>
      <span className="pipeline-name" id={nameId ?? stepNameId(step.id)}>
        {step.name}
      </span>
      {state && (
        <span className="run-step-status" data-state={state}>
          <StatusGlyph state={state} />
          {stateWord(state, t)}
        </span>
      )}
      {problem && (
        <span className="run-step-status" data-state="error">
          <StatusGlyph state="error" />
          {t('workflow.pipeline.notConfigured')}
        </span>
      )}
      {duration && (
        <span className="pipeline-duration" title={durationTitle}>
          <svg
            className="pipeline-clock-icon"
            width="12"
            height="12"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <circle cx="12" cy="12" r="10" />
            <polyline points="12 6 12 12 16 14" />
          </svg>
          {duration}
        </span>
      )}
      {step.run && <span className="pipeline-meta">{metaLine(step.run, t) || step.summary}</span>}
      {step.run && <StepNodeMediaPreview runId={runId} step={step.run} />}
      {credits && <span className="pipeline-credits">{credits}</span>}
    </>
  );

  if (!onSelect || !state) {
    return (
      <div
        className="pipeline-node"
        data-state={state}
        data-problem={problem ? 'true' : undefined}
        data-credits={credits ? '' : undefined}
        aria-current={problem ? 'step' : undefined}
      >
        {content}
      </div>
    );
  }
  return (
    <button
      ref={buttonRef}
      type="button"
      className="pipeline-node"
      data-state={state}
      data-credits={credits ? '' : undefined}
      aria-pressed={selected}
      aria-current={CURRENT_STATES.has(state) ? 'step' : undefined}
      aria-controls={panelId}
      onClick={() => onSelect(step.id)}
    >
      {content}
    </button>
  );
}

function Connector({
  from,
  to,
}: Readonly<{ from: RunStepResponse | undefined; to: RunStepResponse | undefined }>) {
  const state = from && to ? edgeState(from, to) : 'pending';
  return (
    <span className="pipeline-connector" data-state={state} aria-hidden="true">
      {state === 'active' && <span className="pipeline-flow" />}
    </span>
  );
}

/**
 * The steps of a workflow or run as nodes joined by connectors. With `onSelect` the nodes are
 * buttons and carry the run's status; without it they are plain list items, and `problemOrder`
 * marks the one a refused start named as not fully configured.
 */
export function Pipeline({
  steps,
  runStatus,
  selectedId,
  onSelect,
  panelId,
  problemOrder,
  showHint = true,
  stacked = false,
}: Readonly<PipelineProps>) {
  const { t } = useTranslation();
  const runSteps = steps.flatMap((step) => (step.run ? [step.run] : []));
  const layout = stacked || steps.length > 4 ? 'stack' : 'row';

  return (
    <section className="pipeline" aria-label={t('workflow.pipeline.region')} data-layout={layout}>
      <ol className="pipeline-list">
        {steps.map((step, index) => {
          const next = steps[index + 1];
          return (
            <li key={step.id} className="pipeline-item">
              <PipelineNode
                step={step}
                order={index + 1}
                state={step.run && stepState(step.run, runSteps, runStatus)}
                selected={step.id === selectedId}
                panelId={panelId}
                onSelect={onSelect}
                problem={!onSelect && (step.order ?? index + 1) === problemOrder}
              />
              {next && <Connector from={step.run} to={next.run} />}
            </li>
          );
        })}
      </ol>
      {showHint && onSelect && steps.length > 1 && (
        <p className="pipeline-hint">{t('workflow.pipeline.hint')}</p>
      )}
    </section>
  );
}
