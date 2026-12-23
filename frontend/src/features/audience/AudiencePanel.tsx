import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { formatClock } from '../workflow/dubSegments';
import {
  allStay,
  headcountLabel,
  headcounts,
  scriptLimit,
  summary,
  viewerName,
  type Verdict,
} from './audience';
import { EMPTY_SCRIPT, LONG_SCRIPT } from './audienceProblem';
import { Reason } from './Reason';
import type { Audience } from './useAudience';
import './AudiencePanel.css';

const FIGURES = [0, 1, 2, 3, 4];

function Figures({ count }: Readonly<{ count: number }>) {
  return (
    <span className="audience-figures" aria-hidden="true">
      {FIGURES.map((figure) => (
        <svg
          key={figure}
          viewBox="0 0 12 16"
          className={figure < count ? 'audience-figure' : 'audience-figure audience-figure-gone'}
        >
          <circle cx="6" cy="4" r="3" />
          <path d="M1 15a5 5.5 0 0 1 10 0z" />
        </svg>
      ))}
    </span>
  );
}

interface ViewerRowProps {
  verdict: Verdict;
  buttonId: string;
  segments: readonly { startMs: number }[];
  onGoTo: (position: number) => void;
}

function ViewerRow({ verdict, buttonId, segments, onGoTo }: Readonly<ViewerRowProps>) {
  const { t } = useTranslation();
  const { key, position, reason } = verdict;
  const name = viewerName(key, t);
  const time = position === null ? '' : formatClock(segments[position]?.startMs ?? 0);
  return (
    <li className="audience-viewer">
      <p>
        <strong>{name}</strong>{' '}
        <span className="audience-note">{t(`audience.viewer.${key}.habit`)}</span>
      </p>
      {position === null ? (
        <p>{t('audience.watchesToEnd')}</p>
      ) : (
        <p>
          {t('audience.leavesAt')}{' '}
          <button
            id={buttonId}
            type="button"
            className="cortex-btn cortex-btn--secondary"
            aria-label={t('audience.goToLine', { number: position + 1, time, name })}
            onClick={() => onGoTo(position)}
          >
            {t('audience.lineAt', { number: position + 1, time })}
          </button>
        </p>
      )}
      <p>
        <Reason reason={reason} />
      </p>
    </li>
  );
}

interface AudiencePanelProps {
  audience: Audience;
  segments: readonly { startMs: number }[];
  lines: readonly string[];
  /** A sales video, whose price and offer a reviewer could be tempted to change. */
  sales: boolean;
  /** A decision on the review is being sent. */
  busy: boolean;
  onGoToLine: (position: number) => void;
}

/** Five simulated viewers over the lines in the boxes. It never changes a line or the review. */
export function AudiencePanel({
  audience,
  segments,
  lines,
  sales,
  busy,
  onGoToLine,
}: Readonly<AudiencePanelProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const { verdicts, problem, running, outdated, answered } = audience;
  const hasResult = verdicts.length > 0;
  const limit = scriptLimit(lines);
  const reload = !running && problem?.next === 'reload';
  const locked = running || busy || (!reload && (limit !== null || !audience.canAsk));

  let message = problem ? t(problem.messageKey) : undefined;
  if (running) {
    message = hasResult ? t('audience.readingAgain') : t('audience.reading');
  }

  let label = hasResult ? t('audience.askAgain') : t('audience.ask');
  if (reload) label = t('audience.reload');
  else if (!running && problem?.next === 'retry') label = t('audience.tryAgain');

  return (
    <section className="audience-panel" aria-labelledby={titleId}>
      <h2 id={titleId}>{t('audience.title')}</h2>
      <p className="audience-note">{t('audience.disclaimer')}</p>
      {!hasResult && <p>{t('audience.intro')}</p>}
      {limit !== 'too-long' && <p className="audience-note">{t('audience.basis')}</p>}
      {/* One element through every state, so a screen reader hears the result arrive. */}
      <p role="status" className={message ? undefined : 'visually-hidden'}>
        {message ??
          (hasResult && answered ? t('audience.ready', { summary: summary(verdicts, t) }) : '')}
      </p>
      <div aria-live="polite">{outdated && !running && <p>{t('audience.outdated')}</p>}</div>
      {limit && <p>{t(limit === 'empty' ? EMPTY_SCRIPT : LONG_SCRIPT)}</p>}
      {(limit !== 'too-long' || reload) && (
        // Locked rather than disabled or gone, so focus stays on the button.
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          aria-disabled={locked}
          aria-busy={running}
          onClick={() => {
            if (locked) return;
            if (reload) void audience.reload();
            else audience.ask();
          }}
        >
          {label}
        </button>
      )}
      {hasResult && (
        <>
          <p className="audience-summary">{summary(verdicts, t)}</p>
          {allStay(verdicts) && <p>{t('audience.mayLeave')}</p>}
          <ul className="audience-counts" aria-label={t('audience.counts')}>
            {headcounts(verdicts).map((point) => (
              <li key={point.at}>
                {headcountLabel(point, t)} <Figures count={point.count} />{' '}
                <strong>{point.count}</strong>
                <span className="visually-hidden">{` ${t('audience.ofFive')}`}</span>
              </li>
            ))}
          </ul>
          <ul className="audience-viewers" aria-label={t('audience.each')}>
            {verdicts.map((verdict) => (
              <ViewerRow
                key={verdict.key}
                verdict={verdict}
                buttonId={audience.buttonId(verdict.key)}
                segments={segments}
                onGoTo={(position) => {
                  audience.leaveViewer(verdict.key);
                  onGoToLine(position);
                }}
              />
            ))}
          </ul>
          {sales && <p>{t('audience.keepTrue')}</p>}
        </>
      )}
    </section>
  );
}
