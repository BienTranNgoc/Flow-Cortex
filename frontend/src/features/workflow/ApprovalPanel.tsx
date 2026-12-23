import { useEffect, useId, useRef, useState } from 'react';
import { ApiError } from '@flow-cortex/api-client';
import type { ReviewTaskResponse, ScriptRevisionResponse } from '@flow-cortex/api-client';
import { AudienceNotes } from '../audience/AudienceNotes';
import { AudiencePanel } from '../audience/AudiencePanel';
import { useAudience } from '../audience/useAudience';
import { WordingCount, WordingLabels } from '../wording/WordingLabels';
import {
  formatClock,
  lineLength,
  lineLimit,
  parseSegmentPayload,
  reviewedPayload,
  segmentRefusal,
  type SegmentPayload,
} from './dubSegments';
import {
  useApproveTaskMutation,
  useRejectTaskMutation,
  useReviewTasksQuery,
  useRevisionsQuery,
} from './useWorkflows';
import { isLostRace } from './lostRace';
import { ScriptEditor } from './ScriptEditor';

interface ReviewFormProps {
  runId: string;
  task: ReviewTaskResponse;
  originalPayload: string | undefined;
}

function ReviewForm({ runId, task, originalPayload }: Readonly<ReviewFormProps>) {
  const original = originalPayload ?? '';
  const scripted = Boolean(task.currentRevisionId);
  const [draft, setDraft] = useState(original);
  const [scriptApprovalBlocked, setScriptApprovalBlocked] = useState(scripted);
  const [blankDraft, setBlankDraft] = useState(false);
  const approve = useApproveTaskMutation(runId, task.id ?? '');
  const reject = useRejectTaskMutation(runId, task.id ?? '');
  const busy = approve.isPending || reject.isPending;
  const approveBlocked = busy || scriptApprovalBlocked;
  const serverFieldError = scripted ? undefined : payloadFieldError(approve.error);
  const contentError = blankDraft ? "Content can't be empty" : serverFieldError;

  // Busy rather than disabled, so focus stays on the button while the decision is sent.
  const onApprove = () => {
    if (approveBlocked) return;
    reject.reset();
    if (!scripted && draft !== original && draft.trim() === '') {
      approve.reset();
      setBlankDraft(true);
      return;
    }
    approve.mutate(
      scripted
        ? { revisionId: task.currentRevisionId, expectedVersion: task.version }
        : { reviewedPayload: draft === original ? undefined : draft },
    );
  };
  const onReject = () => {
    if (busy) return;
    approve.reset();
    reject.mutate();
  };

  return (
    <section className="approval-panel" aria-label="Review before the run continues">
      {scripted ? (
        <ScriptReview
          task={task}
          runId={runId}
          onApprovalBlockedChange={setScriptApprovalBlocked}
        />
      ) : (
        <div className="field">
          <label htmlFor="approval-payload">Content to approve</label>
          <textarea
            id="approval-payload"
            rows={6}
            value={draft}
            onChange={(event) => {
              setDraft(event.target.value);
              setBlankDraft(false);
              if (serverFieldError) approve.reset();
            }}
            aria-invalid={contentError ? true : undefined}
            aria-describedby={contentError ? 'approval-payload-problem' : undefined}
          />
          {contentError && (
            <div id="approval-payload-problem" className="field-error" role="alert">
              <p className="form-error">{contentError}</p>
            </div>
          )}
        </div>
      )}
      <div className="approval-actions">
        <button
          type="button"
          onClick={onApprove}
          aria-disabled={approveBlocked}
          aria-busy={approve.isPending}
        >
          {approve.isPending ? 'Approving…' : 'Approve'}
        </button>
        <button type="button" onClick={onReject} aria-disabled={busy} aria-busy={reject.isPending}>
          {reject.isPending ? 'Rejecting…' : 'Reject'}
        </button>
      </div>
      {approve.isError && !serverFieldError && (
        <p role="alert" className="approval-error">
          {approveError(approve.error, scripted)}
        </p>
      )}
      {reject.isError && (
        <p role="alert" className="approval-error">
          {refusalReason(reject.error) ?? 'Could not reject this step'}
        </p>
      )}
    </section>
  );
}

/**
 * A 409 on a script checkpoint means the revision moved on, so the reviewer is told to reload
 * rather than shown the server's generic conflict sentence.
 */
function approveError(error: unknown, scripted: boolean): string {
  if (scripted && isLostRace(error)) {
    return 'This script moved on in another tab. Reload the page to see the latest revision.';
  }
  return refusalReason(error) ?? 'Could not approve this step';
}

/**
 * A refused decision (403, 409, 422…) carries a sentence written for the member; a 5xx detail
 * does not, so the caller falls back to its own wording.
 */
function refusalReason(error: unknown): string | undefined {
  if (!(error instanceof ApiError) || error.status >= 500) return undefined;
  return error.problem?.detail;
}

function payloadFieldError(error: unknown): string | undefined {
  return error instanceof ApiError ? error.problem?.errors?.reviewedPayload : undefined;
}

/**
 * A script checkpoint loads its revisions once and passes them down: the editor needs the history
 * to show, and the approval needs the task's `currentRevisionId` — the revision the reviewer is
 * looking at, which a 409 then refuses if another tab has since saved past it.
 */
function ScriptReview({
  task,
  runId,
  onApprovalBlockedChange,
}: Readonly<{
  task: ReviewTaskResponse;
  runId: string;
  onApprovalBlockedChange: (blocked: boolean) => void;
}>) {
  const revisions = useRevisionsQuery(task.id);
  if (revisions.isLoading) {
    return <output>Loading the script…</output>;
  }
  if (revisions.isError) {
    return <p role="alert">Could not load the script revisions.</p>;
  }
  const list: ScriptRevisionResponse[] = revisions.data ?? [];
  return (
    <ScriptEditor
      runId={runId}
      task={task}
      revisions={list}
      onApprovalBlockedChange={onApprovalBlockedChange}
    />
  );
}

const OVER_LIMIT = 'This line may be read faster or cut to fit its time.';

interface CancelVideoDialogProps {
  open: boolean;
  onKeep: () => void;
  onConfirm: () => void;
}

/**
 * The confirmation before a dub review is rejected, as a native modal dialog: focus starts on
 * Cancel, Escape means Cancel, and focus goes back to whatever opened it.
 */
function CancelVideoDialog({ open, onKeep, onConfirm }: Readonly<CancelVideoDialogProps>) {
  const textId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const keepRef = useRef<HTMLButtonElement>(null);
  const openerRef = useRef<HTMLElement | null>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open) {
      if (!dialog.open) {
        openerRef.current =
          document.activeElement instanceof HTMLElement ? document.activeElement : null;
        dialog.showModal();
        keepRef.current?.focus();
      }
      return;
    }
    if (dialog.open) dialog.close();
    const opener = openerRef.current;
    openerRef.current = null;
    if (opener?.isConnected) opener.focus();
  }, [open]);

  return (
    <dialog
      ref={dialogRef}
      className="stop-run-dialog"
      aria-label="Cancel this video"
      aria-describedby={textId}
      onCancel={(event) => {
        event.preventDefault();
        onKeep();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={() => {
        if (open) onKeep();
      }}
    >
      <p id={textId}>This ends the run. To dub this video again you&apos;ll upload it again.</p>
      <div className="stop-run-actions">
        <button ref={keepRef} type="button" onClick={onKeep}>
          Cancel
        </button>
        <button type="button" className="stop-run-confirm" onClick={onConfirm}>
          Confirm
        </button>
      </div>
    </dialog>
  );
}

interface SegmentReviewProps {
  runId: string;
  task: ReviewTaskResponse;
  payload: SegmentPayload;
}

/**
 * The dub review: one editable Vietnamese line per segment, beside its time and its Chinese line.
 * Segments cannot be added, removed or re-timed, an emptied line stays silent, and a line over
 * its time only warns — the server re-checks every line and names the first one it refuses.
 */
function SegmentReview({ runId, task, payload }: Readonly<SegmentReviewProps>) {
  const baseId = useId();
  const { sales } = payload;
  const [original] = useState(() => payload.segments.map((segment) => segment.vi ?? ''));
  const [lines, setLines] = useState(original);
  const [confirming, setConfirming] = useState(false);
  const approve = useApproveTaskMutation(runId, task.id ?? '');
  const reject = useRejectTaskMutation(runId, task.id ?? '');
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
    <section className="approval-panel" aria-label="Review before the run continues">
      {sales && (
        <p>
          You entered:{' '}
          <span lang="vi">
            {[sales.product, sales.price, sales.offer].filter(Boolean).join(' · ')}
          </span>
        </p>
      )}
      {sales?.priceMissing && (
        <p>
          <strong>
            No line says the price <span lang="vi">{sales.price}</span>. Add it to a line before you
            approve.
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
      <ol className="dub-segments" aria-label="Lines to voice">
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
                Line {position + 1} · {formatClock(segment.startMs)} – {formatClock(segment.endMs)}
              </p>
              <span className="dub-segment-label">Chinese</span>
              <p className="dub-segment-zh" lang="zh-Hans">
                {segment.zh}
              </p>
              <label htmlFor={id} className="dub-segment-label">
                Vietnamese<span className="visually-hidden"> line {position + 1}</span>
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
                    {OVER_LIMIT}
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
          onClick={onApprove}
          aria-disabled={busy}
          aria-busy={approve.isPending}
        >
          {approve.isPending ? 'Approving…' : 'Approve'}
        </button>
        <button
          type="button"
          aria-haspopup="dialog"
          onClick={() => {
            if (!busy) setConfirming(true);
          }}
          aria-disabled={busy}
          aria-busy={reject.isPending}
        >
          {reject.isPending ? 'Cancelling…' : 'Cancel this video'}
        </button>
      </div>
      {approve.isError && !refusal && (
        <p role="alert" className="approval-error">
          {approveError(approve.error, false)}
        </p>
      )}
      {reject.isError && (
        <p role="alert" className="approval-error">
          {refusalReason(reject.error) ?? "Couldn't cancel this video. Try again."}
        </p>
      )}
      <CancelVideoDialog
        open={confirming}
        onKeep={() => setConfirming(false)}
        onConfirm={onConfirmCancel}
      />
    </section>
  );
}

/** The pending review of a paused run: the content can be edited before it is approved. */
export function ApprovalPanel({ runId }: Readonly<{ runId: string }>) {
  const tasksQuery = useReviewTasksQuery(runId);

  if (tasksQuery.isLoading) {
    return <output>Loading the step to review…</output>;
  }
  if (tasksQuery.isError) {
    return <p role="alert">Could not load the step to review.</p>;
  }
  const task = tasksQuery.data?.find((candidate) => candidate.status === 'pending');
  if (!task?.id) {
    return null;
  }
  const segments = task.currentRevisionId ? null : parseSegmentPayload(task.originalPayload);
  if (segments) {
    return <SegmentReview key={task.id} runId={runId} task={task} payload={segments} />;
  }
  return (
    <ReviewForm key={task.id} runId={runId} task={task} originalPayload={task.originalPayload} />
  );
}
