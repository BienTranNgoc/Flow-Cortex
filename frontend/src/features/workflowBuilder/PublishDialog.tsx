import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowReadinessResponse, WorkflowResponse } from '@flow-cortex/api-client';
import { useModalDialog } from '../../lib/useModalDialog';
import { builderUpdateWorkflow } from './builderApi';
import { invalidateWorkflow } from './builderKeys';
import { READINESS_ID } from './ReadinessChecklist';
import { pointerVersion, useDraftDiff } from './useDraftDiff';
import './WorkflowBuilderPage.css';

interface PublishControlProps {
  readonly workflow: Pick<
    WorkflowResponse,
    'id' | 'status' | 'visibility' | 'estimatedCredits' | 'publishedVersionId'
  >;
  readonly readiness: {
    readonly data?: WorkflowReadinessResponse | undefined;
    readonly isError: boolean;
  };
  /**
   * Sends any text typed in a step panel and resolves when it has been answered; rejects when it
   * was refused or failed (WB-611), including a write a closed panel queued.
   */
  readonly flush: () => Promise<void>;
  /** The page's serial write queue, so publish goes out after every write already waiting. */
  readonly enqueue: <T>(job: () => Promise<T>) => Promise<T>;
}

/** One step that holds text no write has carried, with why; `id` is the step's first id. */
export interface UnsavedLine {
  readonly id: string;
  readonly text: string;
}

/** Step text the server did not take; each line names the step and the reason. */
export class UnsavedEditsError extends Error {
  readonly lines: readonly UnsavedLine[];

  constructor(lines: readonly UnsavedLine[]) {
    super('A step edit was not saved');
    this.lines = lines;
  }
}

/** Why publishing is not offered yet, or null when nothing in the readiness read stands in the way. */
function blockReason(t: TFunction, unknown: boolean, faults: number): string | null {
  if (unknown) return t('workflowBuilder.publish.unknown');
  if (faults > 0) return t('workflowBuilder.publish.faults', { count: faults });
  return null;
}

/** Which version members will run: the draft, the pointed version's number, or what is known of it. */
function runsText(t: TFunction, hasPointer: boolean, pointed: number | null, loading: boolean) {
  if (!hasPointer) return t('workflowBuilder.publish.runsDraft');
  if (pointed !== null) return t('workflowBuilder.publish.runsVersion', { n: pointed });
  return t(loading ? 'workflowBuilder.publish.runsLoading' : 'workflowBuilder.publish.runsSaved');
}

interface PublishFailureProps {
  readonly stage: 'flush' | 'publish';
  readonly unsaved: readonly UnsavedLine[];
}

/** The alert after a refused publish; a flush failure also lists each step that holds unsaved text. */
function PublishFailure({ stage, unsaved }: Readonly<PublishFailureProps>) {
  const { t } = useTranslation();
  const flushed = stage === 'flush';
  return (
    <div role="alert">
      <p>{t(flushed ? 'workflowBuilder.publish.flushFailed' : 'workflowBuilder.publish.failed')}</p>
      {flushed && unsaved.length > 0 && (
        <ul aria-label={t('workflowBuilder.publish.unsavedList')}>
          {unsaved.map((line) => (
            <li key={line.id}>{line.text}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

/**
 * Publish a ready draft, or take a published workflow back to draft. Publishing is enabled only
 * when the readiness read says ready; an unknown readiness blocks it with the reason.
 */
export function PublishControl({
  workflow,
  readiness,
  flush,
  enqueue,
}: Readonly<PublishControlProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [failed, setFailed] = useState<'flush' | 'publish' | null>(null);
  const [unsaved, setUnsaved] = useState<readonly UnsavedLine[]>([]);
  // A second press while the request is out is dropped; state alone updates too late for two presses in one tick.
  const sending = useRef(false);
  const [busy, setBusy] = useState(false);
  const confirmRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, confirmRef);
  const titleId = useId();
  const reasonId = useId();

  const published = workflow.status === 'published';
  // The owner's `servedVersion` is always null, so the version the pointer names comes from the diff, as in the status line.
  const hasPointer = Boolean(workflow.publishedVersionId);
  const diff = useDraftDiff(workflow.id ?? '', hasPointer && open && !published);
  const pointed = pointerVersion(diff.data);
  const faults = readiness.data?.faults.length ?? 0;
  const known = readiness.data !== undefined;
  const blocked = !published && !(known && readiness.data?.ready);
  const reason = published ? null : blockReason(t, readiness.isError || !known, faults);
  const credits = workflow.estimatedCredits;

  const close = () => {
    if (!busy) setOpen(false);
  };

  const confirm = async () => {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setFailed(null);
    setUnsaved([]);
    let stage: 'flush' | 'publish' = 'flush';
    try {
      // Publishing must not outrun, or ignore a failure of, the text still waiting in a panel.
      if (!published) await flush();
      stage = 'publish';
      const id = workflow.id ?? '';
      await enqueue(() => builderUpdateWorkflow(id, { status: published ? 'draft' : 'published' }));
      await invalidateWorkflow(queryClient, id);
      setOpen(false);
    } catch (error) {
      if (error instanceof UnsavedEditsError) setUnsaved(error.lines);
      setFailed(stage);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  return (
    <div className="wb-publish">
      <button
        type="button"
        aria-disabled={blocked || undefined}
        aria-describedby={blocked && reason ? reasonId : undefined}
        onClick={() => {
          if (blocked) return;
          setFailed(null);
          setOpen(true);
        }}
      >
        {published ? t('workflowBuilder.publish.unpublish') : t('workflowBuilder.publish.publish')}
      </button>
      {blocked && reason && (
        <span className="wb-publish__reason">
          <span id={reasonId}>{reason}</span>
          {faults > 0 && (
            <button type="button" onClick={() => document.getElementById(READINESS_ID)?.focus()}>
              {t('workflowBuilder.publish.showFaults')}
            </button>
          )}
        </span>
      )}
      <dialog
        ref={dialogRef}
        className="wb-dialog"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          close();
        }}
        onClose={() => {
          if (open) close();
        }}
      >
        <h2 id={titleId} className="wb-dialog__title">
          {published
            ? t('workflowBuilder.publish.unpublishTitle')
            : t('workflowBuilder.publish.publishTitle')}
        </h2>
        {published ? (
          <p>{t('workflowBuilder.publish.unpublishMessage')}</p>
        ) : (
          <>
            <p>
              {t('workflowBuilder.publish.visibility', {
                visibility: t(`workflowBuilder.visibility.${workflow.visibility ?? 'private'}`),
              })}
            </p>
            <p>{runsText(t, hasPointer, pointed, diff.isPending)}</p>
            {typeof credits === 'number' && (
              <p>{t('workflowBuilder.publish.cost', { count: credits })}</p>
            )}
          </>
        )}
        {failed && <PublishFailure stage={failed} unsaved={unsaved} />}
        <div className="wb-dialog__actions">
          <button type="button" disabled={busy} onClick={close}>
            {t('workflowBuilder.publish.cancel')}
          </button>
          <button
            ref={confirmRef}
            type="button"
            aria-disabled={busy || undefined}
            onClick={() => void confirm()}
          >
            {published
              ? t('workflowBuilder.publish.unpublishConfirm')
              : t('workflowBuilder.publish.publishConfirm')}
          </button>
        </div>
      </dialog>
    </div>
  );
}
