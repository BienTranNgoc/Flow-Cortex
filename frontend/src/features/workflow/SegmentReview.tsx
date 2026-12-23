import { ApiError, type ReviewTaskResponse } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { ConfirmDialog } from '../../app/ConfirmDialog';
import { AudienceNotes } from '../audience/AudienceNotes';
import { AudiencePanel } from '../audience/AudiencePanel';
import { useAudience } from '../audience/useAudience';
import { WordingCount, WordingLabels } from '../wording/WordingLabels';
import {
  formatClock,
  lineLength,
  lineLimit,
  reviewedPayload,
  segmentRefusal,
  type SegmentPayload,
} from './dubSegments';
import { decisionRefusal } from './reviewRefusal';
import './SegmentReview.css';
import { useApproveTaskMutation, useDecisionKey, useRejectTaskMutation } from './useWorkflows';

const SEPARATOR = ' · ';

interface SegmentReviewProps {
  runId: string;
  task: ReviewTaskResponse;
  payload: SegmentPayload;
}

/**
 * The dub review: one editable Vietnamese line per segment, beside its time and its Chinese line.
 * Segments cannot be added, removed or re-timed, an emptied line stays silent, and a line over
 * its time only warns: the server re-checks every line and names the first one it refuses.
 */
export function SegmentReview({ runId, task, payload }: Readonly<SegmentReviewProps>) {
  const { t } = useTranslation();
  const baseId = useId();
  const { sales } = payload;
  const [original] = useState(() => payload.segments.map((segment) => segment.vi ?? ''));
  const [lines, setLines] = useState(original);
  const [confirming, setConfirming] = useState(false);
  const key = useDecisionKey();
  const approve = useApproveTaskMutation(runId, task.id ?? '', key);
  const reject = useRejectTaskMutation(runId, task.id ?? '', key);
  const busy = approve.isPending || reject.isPending;
  const inputs = useRef<(HTMLTextAreaElement | null)[]>([]);
  const audience = useAudience({
    runId,
    taskId: task.id ?? '',
    segments: payload.segments,
    lines,
  });

  const refusal =
    approve.error instanceof ApiError && approve.error.status < 500
      ? segmentRefusal(approve.error.problem?.errors, lines.length)
      : null;
  const firstRefused = refusal && refusal.lines.size > 0 ? Math.min(...refusal.lines.keys()) : null;

  useEffect(() => {
    if (firstRefused !== null) inputs.current[firstRefused]?.focus();
  }, [approve.error, firstRefused]);

  const onEdit = (position: number, line: string) => {
    setLines((current) => current.map((value, at) => (at === position ? line : value)));
    if (approve.isError) approve.reset();
  };

  // Busy rather than disabled, so focus stays on the button while the decision is sent.
  const onApprove = () => {
    if (busy) return;
    audience.drop();
    reject.reset();
    const changed = lines.some((line, position) => line !== original[position]);
    approve.mutate({ reviewedPayload: changed ? reviewedPayload(payload, lines) : undefined });
  };
  const onConfirmCancel = () => {
    setConfirming(false);
    if (busy) return;
    audience.drop();
    approve.reset();
    reject.mutate();
  };
  const goToLine = (position: number) => {
    const box = inputs.current[position];
    if (!box) return;
    box.focus();
    box.setSelectionRange(box.value.length, box.value.length);
  };

  return (
    <section className="approval-panel" aria-label={t('workflow.approval.region')}>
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
      <ol className="dub-segments" aria-label={t('dub.review.lines')}>
        {payload.segments.map((segment, position) => {
          const line = lines[position] ?? '';
          const id = `${baseId}-${position}`;
          const overLimit = lineLength(line) > lineLimit(segment);
          const refused = refusal?.lines.get(position);
          const rules = segment.rules ?? [];
          const leaving = audience.verdicts.filter((verdict) => verdict.position === position);
          const described = [
            `${id}-time`,
            rules.length > 0 ? `${id}-wording` : null,
            leaving.length > 0 ? `${id}-viewers` : null,
            overLimit ? `${id}-limit` : null,
            refused ? `${id}-error` : null,
          ]
            .filter(Boolean)
            .join(' ');
          return (
            <li key={segment.index} className="dub-segment">
              <p id={`${id}-time`} className="dub-segment-time">
                {t('dub.review.lineTime', {
                  number: position + 1,
                  start: formatClock(segment.startMs),
                  end: formatClock(segment.endMs),
                })}
              </p>
              <span className="dub-segment-label">{t('dub.review.chinese')}</span>
              <p className="dub-segment-zh" lang="zh-Hans">
                {segment.zh}
              </p>
              <label htmlFor={id} className="dub-segment-label">
                {t('dub.review.vietnamese')}
                <span className="visually-hidden">
                  {` ${t('dub.review.lineNumber', { number: position + 1 })}`}
                </span>
              </label>
              <textarea
                id={id}
                ref={(element) => {
                  inputs.current[position] = element;
                }}
                lang="vi"
                rows={2}
                value={line}
                onChange={(event) => onEdit(position, event.target.value)}
                aria-invalid={refused ? true : undefined}
                aria-describedby={described}
              />
              {rules.length > 0 && (
                <div id={`${id}-wording`} aria-live="polite">
                  <WordingLabels rules={rules} line={line} />
                </div>
              )}
              <AudienceNotes
                id={`${id}-viewers`}
                leaving={leaving}
                outdated={audience.outdated}
                onBack={() => audience.backToViewers(position)}
              />
              <div aria-live="polite">
                {overLimit && (
                  <p id={`${id}-limit`} className="field-hint">
                    {t('dub.review.overLimit')}
                  </p>
                )}
              </div>
              {refused && (
                <div id={`${id}-error`} className="field-error" role="alert">
                  <p className="form-error">{refused}</p>
                </div>
              )}
            </li>
          );
        })}
      </ol>
      {refusal?.whole && firstRefused === null && (
        <p role="alert" className="approval-error">
          {refusal.whole}
        </p>
      )}
      <div className="approval-actions">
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
