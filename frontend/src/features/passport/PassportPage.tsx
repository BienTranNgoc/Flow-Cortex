import { ApiError } from '@flow-cortex/api-client';
import { NodiMark } from '@flow-cortex/ui-kit';
import { useId, useRef, type RefObject } from 'react';
import { useParams } from 'react-router-dom';
import { useRetry } from '../../lib/useRetry';
import { formatClock } from '../workflow/dubSegments';
import { FileCheck } from './FileCheck';
import './PassportPage.css';
import type { PassportLine, PublicPassport } from './passportApi';
import { comparable, COPY, formatDuration, formatExportedAt, qrLimit } from './passportCopy';
import { PassportIcon } from './PassportIcon';
import { usePublicPassportQuery } from './usePassport';

function Counts({ passport }: Readonly<{ passport: PublicPassport }>) {
  const { total, kept, edited, shortened } = passport;
  const numbers = [
    [total, COPY.total],
    [kept, COPY.kept],
    [edited, COPY.edited],
  ] as const;
  return (
    <section className="passport-section" aria-label={COPY.countsTitle}>
      <ul className="passport-counts">
        {numbers.map(([count, label]) => (
          <li key={label}>
            <strong>{count}</strong> <span>{label}</span>
          </li>
        ))}
      </ul>
      {edited === 0 && (
        <p>{shortened !== null && kept === total ? COPY.allKept(total) : COPY.noneEdited}</p>
      )}
      <p className={shortened === 0 ? 'passport-note passport-muted' : 'passport-note'}>
        <PassportIcon name={shortened === null ? 'info' : 'shortened'} />
        <span>{shortened === null ? COPY.shortenedUnknown : COPY.shortened(shortened)}</span>
      </p>
      {/* With no edited line, the sentence above already says the user approved. */}
      <p className="passport-muted">
        {edited === 0 ? COPY.drafted : `${COPY.drafted} ${COPY.approvedByUser}`}
      </p>
      <dl className="passport-facts">
        <div>
          <dt>{COPY.voice}</dt>
          <dd>{COPY.voices[passport.voice]}</dd>
        </div>
        <div>
          <dt>{COPY.duration}</dt>
          <dd>{formatDuration(passport.durationMs)}</dd>
        </div>
      </dl>
    </section>
  );
}

function LineCard({ line, position }: Readonly<{ line: PassportLine; position: number }>) {
  const headingId = useId();
  return (
    <li className="passport-line" aria-labelledby={headingId}>
      <div className="passport-line-head">
        <h3 id={headingId}>
          {COPY.line(position)}
          <span className="passport-line-time">
            {` ${formatClock(line.startMs)} – ${formatClock(line.endMs)}`}
          </span>
        </h3>
        <span className="passport-class" data-class={line.class}>
          <PassportIcon name={line.class} />
          {COPY.classes[line.class]}
        </span>
      </div>
      <dl>
        <dt>{COPY.zh}</dt>
        <dd lang="zh-Hans">{line.zh}</dd>
        <dt>{COPY.draft}</dt>
        <dd>{line.draft}</dd>
        <dt>{COPY.approved}</dt>
        <dd>{line.approved.trim() || <em>{COPY.empty}</em>}</dd>
        {line.class === 'shortened' && line.voiced && (
          <>
            <dt>{COPY.voiced}</dt>
            <dd>{line.voiced}</dd>
          </>
        )}
      </dl>
    </li>
  );
}

type NumberedLine = PassportLine & { position: number };

function LineList({ lines }: Readonly<{ lines: NumberedLine[] }>) {
  return (
    <ol className="passport-lines">
      {lines.map((line) => (
        <LineCard key={line.position} line={line} position={line.position} />
      ))}
    </ol>
  );
}

/** The lines a person or the AI changed stay open, edited ones first; the kept ones fold away. */
function Lines({ lines }: Readonly<{ lines: PassportLine[] | undefined }>) {
  const titleId = useId();
  const numbered = (lines ?? []).map((line, index) => ({ ...line, position: index + 1 }));
  const changed = [
    ...numbered.filter((line) => line.class === 'edited'),
    ...numbered.filter((line) => line.class === 'shortened'),
  ];
  const kept = numbered.filter((line) => line.class === 'kept');
  return (
    <section className="passport-section" aria-labelledby={titleId}>
      <h2 id={titleId}>{COPY.linesTitle}</h2>
      {!lines && <p>{COPY.linesHidden}</p>}
      {changed.length > 0 && <LineList lines={changed} />}
      {kept.length > 0 && (
        <details className="passport-more">
          <summary>
            {changed.length > 0 ? COPY.showRest(kept.length) : COPY.showAll(kept.length)}
          </summary>
          <LineList lines={kept} />
        </details>
      )}
    </section>
  );
}

interface PassportProps {
  passport: PublicPassport;
  headingRef: RefObject<HTMLHeadingElement>;
}

function Passport({ passport, headingRef }: Readonly<PassportProps>) {
  const lines = passport.linesPublic ? passport.lines : undefined;
  const limitsId = useId();
  return (
    <>
      <h1 ref={headingRef} tabIndex={-1}>
        {COPY.title}
      </h1>
      <p className="passport-exported">{COPY.exported(formatExportedAt(passport.exportedAt))}</p>
      <Counts passport={passport} />
      <Lines lines={lines} />
      <FileCheck
        original={passport.file}
        exportedAt={passport.exportedAt}
        compare={comparable(Boolean(lines)).file}
      />
      <section className="passport-section" aria-labelledby={limitsId}>
        <h2 id={limitsId}>{COPY.limitsTitle}</h2>
        <p>{COPY.limitsScope}</p>
        <p>{qrLimit(Boolean(lines))}</p>
      </section>
    </>
  );
}

interface UnavailableProps {
  error: unknown;
  headingRef: RefObject<HTMLHeadingElement>;
  onRetry: () => void;
}

function Unavailable({ error, headingRef, onRetry }: Readonly<UnavailableProps>) {
  const status = error instanceof ApiError ? error.status : undefined;
  const [headline, next] =
    status === 404
      ? [COPY.notFound, COPY.notFoundNext]
      : status === 410
        ? [COPY.off, COPY.offNext]
        : [COPY.failed, COPY.failedNext];
  return (
    <>
      <h1 ref={headingRef} tabIndex={-1}>
        {headline}
      </h1>
      <p>{next}</p>
      {status !== 404 && status !== 410 && (
        <button type="button" className="cortex-btn cortex-btn--secondary" onClick={onRetry}>
          {COPY.retry}
        </button>
      )}
    </>
  );
}

/** `/p/:code`: what anyone with the link sees, signed in or not. */
export function PassportPage() {
  const { code = '' } = useParams<{ code: string }>();
  const passportQuery = usePublicPassportQuery(code);
  const { data, error, isFetching } = passportQuery;
  const headingRef = useRef<HTMLHeadingElement>(null);
  const onRetry = useRetry(passportQuery, headingRef);

  return (
    <main className="passport" lang="vi">
      <p className="passport-brand">
        <NodiMark size={28} />
        <span>FlowCortex</span>
      </p>
      <article className="passport-sheet">
        {data ? (
          <Passport passport={data} headingRef={headingRef} />
        ) : isFetching ? (
          <output>{COPY.loading}</output>
        ) : (
          <Unavailable error={error} headingRef={headingRef} onRetry={onRetry} />
        )}
      </article>
    </main>
  );
}
