import { useId } from 'react';
import { formatClock } from '../workflow/dubSegments';
import { allStay, headcounts, scriptLimit, summary, type Verdict } from './audience';
import { EMPTY_SCRIPT, LONG_SCRIPT } from './audienceProblem';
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

export function Reason({ reason }: Readonly<{ reason: string | null }>) {
  return reason === null ? (
    <>Reason hidden: it didn&apos;t pass our check.</>
  ) : (
    <span lang="vi">{reason}</span>
  );
}

interface ViewerRowProps {
  verdict: Verdict;
  buttonId: string;
  segments: readonly { startMs: number }[];
  onGoTo: (position: number) => void;
}

function ViewerRow({ verdict, buttonId, segments, onGoTo }: Readonly<ViewerRowProps>) {
  const { name, habit, position, reason } = verdict;
  const time = position === null ? '' : formatClock(segments[position]?.startMs ?? 0);
  return (
    <li className="audience-viewer">
      <p>
        <strong>{name}</strong> <span className="audience-note">{habit}</span>
      </p>
      {position === null ? (
        <p>Watches to the end</p>
      ) : (
        <p>
          Leaves at{' '}
          <button
            id={buttonId}
            type="button"
            aria-label={`Go to line ${position + 1}, ${time}. ${name} leaves here.`}
            onClick={() => onGoTo(position)}
          >
            Line {position + 1} · {time}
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
  const titleId = useId();
  const { verdicts, problem, running, outdated, answered } = audience;
  const hasResult = verdicts.length > 0;
  const limit = scriptLimit(lines);
  const reload = !running && problem?.next === 'reload';
  const locked = running || busy || (!reload && (limit !== null || !audience.canAsk));

  let message = problem?.message;
  if (running) {
    message = hasResult
      ? 'Running again… Showing the previous result.'
      : 'Five virtual viewers are reading your lines… You can keep editing or approve.';
  }

  let label = hasResult ? 'Run again' : 'Ask 5 virtual viewers';
  if (reload) label = 'Reload';
  else if (!running && problem?.next === 'retry') label = 'Try again';

  return (
    <section className="audience-panel" aria-labelledby={titleId}>
      <h2 id={titleId}>Virtual viewers</h2>
      <p className="audience-note">AI simulation, not a forecast of views.</p>
      {!hasResult && <p>See where five kinds of viewers might stop watching, and why.</p>}
      {limit !== 'too-long' && (
        <p className="audience-note">
          Based on the words and timing only. Sends your current lines to Gemini.
        </p>
      )}
      {/* One element through every state, so a screen reader hears the result arrive. */}
      <p role="status" className={message ? undefined : 'visually-hidden'}>
        {message ?? (hasResult && answered ? `Simulation ready. ${summary(verdicts)}` : '')}
      </p>
      <div aria-live="polite">
        {outdated && !running && (
          <p>You edited lines after this simulation, so it may no longer fit.</p>
        )}
      </div>
      {limit && <p>{limit === 'empty' ? EMPTY_SCRIPT : LONG_SCRIPT}</p>}
      {(limit !== 'too-long' || reload) && (
        // Locked rather than disabled or gone, so focus stays on the button.
        <button
          type="button"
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
          <p className="audience-summary">{summary(verdicts)}</p>
          {allStay(verdicts) && <p>Real viewers may still leave.</p>}
          <ul className="audience-counts" aria-label="Viewers still watching">
            {headcounts(verdicts).map(({ label: point, count }) => (
              <li key={point}>
                {point} <Figures count={count} /> <strong>{count}</strong>
                <span className="visually-hidden"> of 5</span>
              </li>
            ))}
          </ul>
          <ul className="audience-viewers" aria-label="What each viewer does">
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
          {sales && <p>Keep your price, offer and claims true.</p>}
        </>
      )}
    </section>
  );
}
