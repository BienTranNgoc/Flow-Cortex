import { FrameCorners } from '@phosphor-icons/react/dist/csr/FrameCorners';
import { MagnifyingGlassMinus } from '@phosphor-icons/react/dist/csr/MagnifyingGlassMinus';
import { MagnifyingGlassPlus } from '@phosphor-icons/react/dist/csr/MagnifyingGlassPlus';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { EdgeKind } from '@flow-cortex/api-client';
import { MAX_ZOOM, MIN_ZOOM } from '../workflow/runCanvasModel';
import { EDGE_STYLES, type ProblemSummary as Summary } from './builderCanvasModel';
import { viewDuration } from './canvasMotion';
import './BuilderCanvas.css';

/** Distance a zoom button must be from a bound to count as reaching it. */
const ZOOM_BOUND_EPSILON = 1e-6;

const EDGE_KINDS: readonly EdgeKind[] = ['previous', 'reference', 'outputInput'];

export interface ViewOptions {
  readonly duration: number;
}

interface ZoomControlsProps {
  readonly zoom: number;
  readonly onZoomIn: (options: ViewOptions) => void;
  readonly onZoomOut: (options: ViewOptions) => void;
  readonly onFit: (options: ViewOptions) => void;
}

/** Zoom in, zoom out and fit: `aria-disabled` at a limit keeps focus on the button just used. */
export function ZoomControls({ zoom, onZoomIn, onZoomOut, onFit }: Readonly<ZoomControlsProps>) {
  const { t } = useTranslation();
  const atMin = zoom <= MIN_ZOOM + ZOOM_BOUND_EPSILON;
  const atMax = zoom >= MAX_ZOOM - ZOOM_BOUND_EPSILON;
  return (
    <fieldset className="wb-canvas__controls">
      <legend className="visually-hidden">{t('workflowBuilder.canvas.controls')}</legend>
      <button
        type="button"
        className="wb-canvas__button"
        aria-label={t('workflowBuilder.canvas.zoomOut')}
        title={t('workflowBuilder.canvas.zoomOut')}
        aria-disabled={atMin || undefined}
        onClick={() => {
          if (!atMin) onZoomOut({ duration: viewDuration() });
        }}
      >
        <MagnifyingGlassMinus size={20} aria-hidden="true" />
      </button>
      <span className="wb-canvas__level">
        {t('workflowBuilder.canvas.zoomLevel', { percent: Math.round(zoom * 100) })}
      </span>
      <button
        type="button"
        className="wb-canvas__button"
        aria-label={t('workflowBuilder.canvas.zoomIn')}
        title={t('workflowBuilder.canvas.zoomIn')}
        aria-disabled={atMax || undefined}
        onClick={() => {
          if (!atMax) onZoomIn({ duration: viewDuration() });
        }}
      >
        <MagnifyingGlassPlus size={20} aria-hidden="true" />
      </button>
      <button
        type="button"
        className="wb-canvas__button"
        aria-label={t('workflowBuilder.canvas.fit')}
        title={t('workflowBuilder.canvas.fit')}
        onClick={() => onFit({ duration: viewDuration() })}
      >
        <FrameCorners size={20} aria-hidden="true" />
      </button>
    </fieldset>
  );
}

/** The three line patterns by name, so a kind is never told apart by colour alone. */
export function EdgeLegend() {
  const { t } = useTranslation();
  return (
    <ul className="wb-canvas__legend" aria-label={t('workflowBuilder.canvas.legendLabel')}>
      {EDGE_KINDS.map((kind) => {
        const style = EDGE_STYLES[kind];
        return (
          <li key={kind} className="wb-canvas__legend-item">
            <svg
              className="wb-canvas__swatch"
              data-pattern={style.pattern}
              width="40"
              height="8"
              aria-hidden="true"
            >
              <line x1="2" y1="4" x2="38" y2="4" strokeDasharray={style.dash || undefined} />
            </svg>
            {t(`workflowBuilder.canvas.legend.${kind}`)}
          </li>
        );
      })}
    </ul>
  );
}

interface ProblemSummaryProps {
  readonly summary: Summary;
  /** Moves focus to the first affected node. */
  readonly onGo: (stepId: string) => void;
}

/**
 * "N problems in M steps" with a link to the first affected node; empty when there are none. When
 * the last problem goes, a hidden status says so, because an empty region would announce nothing.
 */
export function ProblemSummary({ summary, onGo }: Readonly<ProblemSummaryProps>) {
  const { t } = useTranslation();
  const [cleared, setCleared] = useState(false);
  const had = useRef(false);

  useEffect(() => {
    if (summary.problems > 0) {
      had.current = true;
      setCleared(false);
    } else if (had.current) {
      had.current = false;
      setCleared(true);
    }
  }, [summary.problems]);

  const text =
    summary.problems > 0
      ? t('workflowBuilder.canvas.summary', {
          problems: t('workflowBuilder.canvas.problemCount', { count: summary.problems }),
          steps: t('workflowBuilder.canvas.stepCount', { count: summary.steps }),
        })
      : '';

  return (
    <>
      <p className="wb-canvas__summary" aria-live="polite">
        {text}
        {summary.firstStepId !== null && summary.firstOrder !== null && (
          <button
            type="button"
            className="wb-canvas__link"
            onClick={() => onGo(summary.firstStepId!)}
          >
            {t('workflowBuilder.canvas.summaryGo', { order: summary.firstOrder })}
          </button>
        )}
      </p>
      <output className="visually-hidden">
        {cleared ? t('workflowBuilder.canvas.noProblems') : ''}
      </output>
    </>
  );
}
