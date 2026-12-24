import { ApiError, type ReviewTaskResponse } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { flushSync } from 'react-dom';
import { Trans, useTranslation } from 'react-i18next';
import { ConfirmDialog } from '../../app/ConfirmDialog';
import { AudiencePanel } from '../audience/AudiencePanel';
import { useAudience } from '../audience/useAudience';
import { newUuidV4 } from '../support/uuid';
import { WordingCount } from '../wording/WordingLabels';
import { keepDubDraft, readDubDraft } from './dubDraft';
import {
  lineLength,
  lineLimit,
  reviewedPayload,
  segmentRefusal,
  type SegmentPayload,
} from './dubSegments';
import { DubSourceVideo } from './DubSourceVideo';
import { decisionRefusal } from './reviewRefusal';
import './SegmentReview.css';
import { SegmentRow } from './SegmentRow';
import { useSourceVideo } from './useSourceVideo';
import { useApproveTaskMutation, useRejectTaskMutation } from './useWorkflows';

const SEPARATOR = ' · ';
/** A seek may land a few milliseconds before the time asked for. */
const SEEK_SLACK_MS = 50;

type Filter = 'all' | 'long' | 'edited';
const FILTERS: readonly { filter: Filter; labelKey: string }[] = [
  { filter: 'all', labelKey: 'dub.review.filterAll' },
  { filter: 'long', labelKey: 'dub.review.filterLong' },
  { filter: 'edited', labelKey: 'dub.review.filterEdited' },
];

interface SegmentReviewProps {
  runId: string;
  task: ReviewTaskResponse;
  payload: SegmentPayload;
}

/**
 * The dub review: the uploaded video, and one editable Vietnamese line per segment beside its time
 * and its Chinese line. Unsent edits survive a reload of the tab. Segments cannot be added, removed
 * or re-timed, an emptied line stays silent, and a line over its time only warns: the server
 * re-checks every line and names the first one it refuses.
 */
export function SegmentReview({ runId, task, payload }: Readonly<SegmentReviewProps>) {
  const { t } = useTranslation();
  const baseId = useId();
  const { sales } = payload;
  const [original] = useState(() => payload.segments.map((segment) => segment.vi));
  const taskId = task.id ?? '';
  const [lines, setLines] = useState(() => readDubDraft(taskId, original.length) ?? original);
  const [filter, setFilter] = useState<Filter>('all');
  /** The row being worked on stays listed when an edit takes it out of the filter. */
  const [openRow, setOpenRow] = useState<number | null>(null);
  const wantedRow = useRef<number | null>(null);
  const pressing = useRef(false);
  const [current, setCurrent] = useState<number | null>(null);
  const video = useSourceVideo(runId);
  const [confirming, setConfirming] = useState(false);
  const [key, setKey] = useState(newUuidV4);
  const approve = useApproveTaskMutation(runId, taskId, key);
  const reject = useRejectTaskMutation(runId, taskId, key);
  const busy = approve.isPending || reject.isPending;
  const inputs = useRef<(HTMLTextAreaElement | null)[]>([]);
  const audience = useAudience({
    runId,
    taskId,
    segments: payload.segments,
    lines,
  });

  const refusal =
    approve.error instanceof ApiError && approve.error.status < 500
      ? segmentRefusal(approve.error.problem?.errors, lines.length)
      : null;
  const firstRefused = refusal && refusal.lines.size > 0 ? Math.min(...refusal.lines.keys()) : null;

  const isEdited = (position: number) => lines[position] !== original[position];
  const matches: Record<Filter, (position: number) => boolean> = {
    all: () => true,
    long: (position) => {
      const segment = payload.segments[position];
      return segment !== undefined && lineLength(lines[position] ?? '') > lineLimit(segment);
    },
    edited: isEdited,
  };
  const positions = payload.segments.map((_, position) => position);
  const shown = positions.filter(
    (position) => position === openRow || matches[filter](position),
  );
  const editedCount = positions.filter(isEdited).length;

  // Once per answer: a refused line the filter hides is listed first, then takes the focus.
  const handledError = useRef<unknown>(null);
  useEffect(() => {
    if (firstRefused === null || handledError.current === approve.error) return;
    const box = inputs.current[firstRefused];
    if (!box) {
      setFilter('all');
      return;
    }
    handledError.current = approve.error;
    box.focus();
  }, [approve.error, firstRefused, filter]);

  const onEdit = (position: number, line: string) => {
    const next = lines.map((value, at) => (at === position ? line : value));
    setLines(next);
    keepDubDraft(taskId, next.some((value, at) => value !== original[at]) ? next : null);
    if (approve.isError) {
      approve.reset();
      // The lost answer may have been a yes: other lines under the same key would pass as sent.
      setKey(newUuidV4());
    }
  };

  // A mouse press moves the focus before its click: a row that left the list in between would move
  // the pressed button away, so the list changes only once the click has landed.
  const openTheRow = (position: number | null) => {
    wantedRow.current = position;
    if (!pressing.current) setOpenRow(position);
  };
  const enterRow = (position: number) => {
    openTheRow(position);
    // The browser leaves a row where it is when only the sticky video covers it. A pressed row is
    // in sight already, and moving it under the mouse would select text.
    if (!pressing.current) inputs.current[position]?.scrollIntoView?.({ block: 'nearest' });
  };
  const onMouseDown = () => {
    pressing.current = true;
    const release = () =>
      setTimeout(() => {
        pressing.current = false;
        setOpenRow(wantedRow.current);
      });
    window.addEventListener('mouseup', release, { once: true });
  };

  const onTime = (ms: number) => {
    const at = ms + SEEK_SLACK_MS;
    const position = payload.segments.findIndex(
      (segment) => segment.startMs <= at && at < segment.endMs,
    );
    setCurrent(position === -1 ? null : position);
  };
  const jumpTo = (position: number) => {
    const segment = payload.segments[position];
    if (!segment || !video.videoRef.current) return;
    video.videoRef.current.currentTime = segment.startMs / 1000;
    setCurrent(position);
  };

  // On the promise: the page may leave this review before a callback of `mutate` would run.
  const forgetDraft = () => keepDubDraft(taskId, null);

  // Busy rather than disabled, so focus stays on the button while the decision is sent.
  const onApprove = () => {
    if (busy) return;
    audience.drop();
    reject.reset();
    const changed = lines.some((line, position) => line !== original[position]);
    approve
      .mutateAsync({ reviewedPayload: changed ? reviewedPayload(payload, lines) : undefined })
      .then(forgetDraft, () => {});
  };
  const onConfirmCancel = () => {
    setConfirming(false);
    if (busy) return;
    audience.drop();
    approve.reset();
    reject.mutateAsync().then(forgetDraft, () => {});
  };
  const goToLine = (position: number) => {
    if (!inputs.current[position]) flushSync(() => setFilter('all'));
    const box = inputs.current[position];
    if (!box) return;
    box.focus();
    box.setSelectionRange(box.value.length, box.value.length);
  };

  return (
    <section
      className="approval-panel"
      aria-label={t('workflow.approval.region')}
      onMouseDownCapture={onMouseDown}
    >
      {sales && (
        <p>
          {t('dub.review.entered')}{' '}
          <span lang="vi">
            {[sales.product, sales.price, sales.offer].filter(Boolean).join(SEPARATOR)}
          </span>
        </p>
      )}
      {sales?.priceMissing && (
        <p>
          <strong>
            <Trans
              i18nKey="dub.review.priceMissing"
              values={{ price: sales.price ?? '' }}
              components={{ price: <span lang="vi" /> }}
            />
          </strong>
        </p>
      )}
      <WordingCount segments={payload.segments} lines={lines} />
      <AudiencePanel
        audience={audience}
        segments={payload.segments}
        lines={lines}
        sales={sales !== undefined}
        busy={busy}
        onGoToLine={goToLine}
      />
      <div className="dub-review">
        <div className="dub-review-body">
          <div className="dub-review-video">
            <DubSourceVideo
              video={video}
              caption={current === null ? undefined : lines[current]}
              onTime={onTime}
            />
          </div>
          <div className="dub-review-lines">
            <div className="dub-filters" role="group" aria-label={t('dub.review.filter')}>
              {FILTERS.map(({ filter: value, labelKey }) => (
                <button
                  key={value}
                  type="button"
                  className="dub-filter"
                  aria-pressed={filter === value}
                  onClick={() => {
                    openTheRow(null);
                    setFilter(value);
                  }}
                >
                  {`${t(labelKey)} ${positions.filter(matches[value]).length}`}
                </button>
              ))}
            </div>
            {shown.length === 0 && <p>{t('dub.review.filterEmpty')}</p>}
            <ol className="dub-segments" aria-label={t('dub.review.lines')}>
              {shown.map((position, at) => {
                const segment = payload.segments[position];
                if (!segment) return null;
                return (
                  <SegmentRow
                    key={segment.index}
                    id={`${baseId}-${position}`}
                    segment={segment}
                    position={position}
                    line={lines[position] ?? ''}
                    edited={isEdited(position)}
                    current={current === position}
                    refused={refusal?.lines.get(position)}
                    readOnly={busy}
                    audience={audience}
                    boxRef={(element) => {
                      inputs.current[position] = element;
                    }}
                    onEdit={(line) => onEdit(position, line)}
                    onUndo={() => {
                      onEdit(position, original[position] ?? '');
                      inputs.current[position]?.focus();
                    }}
                    onJump={video.url ? () => jumpTo(position) : undefined}
                    onEnter={() => enterRow(position)}
                    onLeave={() => openTheRow(null)}
                    onNext={() => {
                      const next = shown[at + 1];
                      if (next !== undefined) inputs.current[next]?.focus();
                    }}
                  />
                );
              })}
            </ol>
          </div>
        </div>
      </div>
      {refusal?.whole && firstRefused === null && (
        <p role="alert" className="approval-error">
          {refusal.whole}
        </p>
      )}
      <div className="approval-actions">
        <p className="dub-review-status">
          {editedCount === 0
            ? t('dub.review.noEdits')
            : t('dub.review.unsent', { number: editedCount })}
        </p>
        <button
          type="button"
          className="approval-reject-btn"
          aria-haspopup="dialog"
          onClick={() => {
            if (!busy) setConfirming(true);
          }}
          aria-disabled={busy}
          aria-busy={reject.isPending}
        >
          {reject.isPending ? t('dub.review.cancelling') : t('dub.review.cancel')}
        </button>
        <button
          type="button"
          className="primary-button"
          onClick={onApprove}
          aria-disabled={busy}
          aria-busy={approve.isPending}
        >
          {approve.isPending ? t('workflow.approval.approving') : t('workflow.approval.approve')}
        </button>
      </div>
      {approve.isError && !refusal && (
        <p role="alert" className="approval-error">
          {decisionRefusal(approve.error, t) ?? t('workflow.approval.approveFailed')}
        </p>
      )}
      {reject.isError && (
        <p role="alert" className="approval-error">
          {decisionRefusal(reject.error, t) ?? t('dub.review.cancelFailed')}
        </p>
      )}
      <ConfirmDialog
        open={confirming}
        title={t('dub.review.cancel')}
        cancelLabel={t('dub.review.cancelKeep')}
        confirmLabel={t('dub.review.cancelConfirm')}
        busyLabel={t('dub.review.cancelling')}
        busy={false}
        danger
        onCancel={() => setConfirming(false)}
        onConfirm={onConfirmCancel}
      >
        <p>{t('dub.review.cancelText')}</p>
      </ConfirmDialog>
    </section>
  );
}
