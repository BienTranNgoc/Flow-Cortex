import { useQueryClient } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import { useId, useRef, useState, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import type { WorkflowReadinessResponse, WorkflowResponse } from '@flow-cortex/api-client';
import { useModalDialog } from '../../lib/useModalDialog';
import { builderUpdateWorkflow } from './builderApi';
import { invalidateWorkflow } from './builderKeys';
import { totalText } from './estimateTotalText';
import { READINESS_ID } from './ReadinessChecklist';
import { useWorkflowEstimate, type EstimateRead } from './useWorkflowEstimate';
import { draftChangeCount, pointerVersion, useDraftDiff } from './useDraftDiff';
import { HalfPublishedError, useSaveAndPublish } from './useSaveAndPublish';
import { UnsavedEditsError, UnsavedEditsList, type UnsavedLine } from './UnsavedEditsList';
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
  /** True while text typed in an open panel, or kept by the page, is not in the saved draft yet. */
  readonly hasPendingEdits: () => boolean;
}

/** The button whose request is out; only it shows a busy label. */
type Action = 'confirm' | 'saveAndPublish' | 'retry';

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

/** The main button: unpublish, a plain publish, or publishing the pointed version as it was saved. */
function confirmText(t: TFunction, published: boolean, differs: boolean, pointed: number | null) {
  if (published) return t('workflowBuilder.publish.unpublishConfirm');
  if (differs) return t('workflowBuilder.publish.asSaved', { n: pointed });
  return t('workflowBuilder.publish.publishConfirm');
}

type FailureStage = 'flush' | 'publish' | 'save' | 'half';

const FAILURE_KEYS: Record<FailureStage, string> = {
  flush: 'workflowBuilder.publish.flushFailed',
  publish: 'workflowBuilder.publish.failed',
  save: 'workflowBuilder.publish.saveFailed',
  half: 'workflowBuilder.publish.halfDone',
};

interface PublishFailureProps {
  readonly stage: FailureStage;
  readonly unsaved: readonly UnsavedLine[];
  /** The number of the version a half-done publish saved. */
  readonly version: number | null;
}

/** The alert after a refused publish; a flush failure also lists each step that holds unsaved text. */
function PublishFailure({ stage, unsaved, version }: Readonly<PublishFailureProps>) {
  const { t } = useTranslation();
  const flushed = stage === 'flush';
  return (
    <div role="alert">
      <p>{t(FAILURE_KEYS[stage], { n: version })}</p>
      {flushed && <UnsavedEditsList lines={unsaved} />}
    </div>
  );
}

/**
 * The one request path of the dialog: a guard against a second press, the failure shown, `onDone`
 * called on success. The guard is a ref because state updates too late for two presses in one tick.
 */
function useRequest(onDone: () => void) {
  const sending = useRef(false);
  const [busy, setBusy] = useState(false);
  const [action, setAction] = useState<Action | null>(null);
  const [failed, setFailed] = useState<FailureStage | null>(null);
  const [savedVersion, setSavedVersion] = useState<number | null>(null);
  const [unsaved, setUnsaved] = useState<readonly UnsavedLine[]>([]);

  const attempt = async (
    which: Action,
    job: () => Promise<void>,
    stageOf: (error: unknown) => FailureStage,
  ) => {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setAction(which);
    setFailed(null);
    setUnsaved([]);
    try {
      await job();
      onDone();
      setSavedVersion(null);
    } catch (error) {
      if (error instanceof UnsavedEditsError) setUnsaved(error.lines);
      if (error instanceof HalfPublishedError) setSavedVersion(error.version);
      setFailed(stageOf(error));
    } finally {
      sending.current = false;
      setBusy(false);
      setAction(null);
    }
  };

  return { attempt, busy, action, failed, setFailed, savedVersion, unsaved };
}

/**
 * What the dialog says a run costs: the builder's own estimate, so both show one number. A complete estimate
 * reads "A run costs about N credits", a partial one as the builder total does (a lower bound). While the read
 * is pending or failed the workflow's own `estimatedCredits` stands in; credits off says nothing.
 */
function costLine(t: TFunction, read: EstimateRead, fallback: number | null | undefined): string | null {
  if (read.kind === 'off') return null;
  if (read.kind === 'ready') {
    return read.estimate.complete
      ? t('workflowBuilder.publish.cost', { count: read.estimate.totalCredits })
      : totalText(t, read.estimate);
  }
  return typeof fallback === 'number' ? t('workflowBuilder.publish.cost', { count: fallback }) : null;
}

interface DialogBodyProps {
  readonly published: boolean;
  readonly differs: boolean;
  readonly pointed: number | null;
  readonly visibility: WorkflowResponse['visibility'];
  /** The line saying which version members will run. */
  readonly runs: string;
  /** The cost line, the same sentence the builder total shows; `null` when there is nothing to say (credits off). */
  readonly cost: string | null;
}

/** What the dialog says before the buttons: the unpublish warning, or the visibility, the version and the cost. */
function DialogBody({
  published,
  differs,
  pointed,
  visibility,
  runs,
  cost,
}: Readonly<DialogBodyProps>) {
  const { t } = useTranslation();
  if (published) {
    return (
      <>
        <p>{t('workflowBuilder.publish.unpublishMessage')}</p>
        {differs && <p>{t('workflowBuilder.publish.publishedDiffers', { n: pointed })}</p>}
      </>
    );
  }
  return (
    <>
      <p>
        {t('workflowBuilder.publish.visibility', {
          visibility: t(`workflowBuilder.visibility.${visibility ?? 'private'}`),
        })}
      </p>
      <p>{runs}</p>
      {cost !== null && <p>{cost}</p>}
    </>
  );
}

/** The confirm button's text: its busy label while its own request is out, else the plain one. */
function confirmLabel(
  t: TFunction,
  action: Action | null,
  published: boolean,
  differs: boolean,
  pointed: number | null,
) {
  if (action !== 'confirm') return confirmText(t, published, differs, pointed);
  return t(
    published ? 'workflowBuilder.publish.unpublishing' : 'workflowBuilder.publish.publishing',
  );
}

interface DialogActionsProps {
  readonly published: boolean;
  readonly differs: boolean;
  readonly pointed: number | null;
  readonly busy: boolean;
  /** The button whose request is out; only it shows a busy label. */
  readonly action: Action | null;
  /** The save is done and a later call failed: Retry replaces the two options. */
  readonly retrying: boolean;
  readonly confirmRef: RefObject<HTMLButtonElement>;
  readonly onCancel: () => void;
  readonly onConfirm: () => void;
  readonly onSaveAndPublish: () => void;
  readonly onRetry: () => void;
}

/** Cancel plus either Retry, or the confirm button and, when the draft differs, "Save current draft and publish it". */
function DialogActions({
  published,
  differs,
  pointed,
  busy,
  action,
  retrying,
  confirmRef,
  onCancel,
  onConfirm,
  onSaveAndPublish,
  onRetry,
}: Readonly<DialogActionsProps>) {
  const { t } = useTranslation();
  const disabled = busy || undefined;
  const saveLabel =
    action === 'saveAndPublish'
      ? 'workflowBuilder.publish.publishing'
      : 'workflowBuilder.publish.saveAndPublish';
  return (
    <div className="wb-dialog__actions">
      <button type="button" disabled={busy} onClick={onCancel}>
        {t('workflowBuilder.publish.cancel')}
      </button>
      {retrying ? (
        <button ref={confirmRef} type="button" aria-disabled={disabled} onClick={onRetry}>
          {t('workflowBuilder.publish.retry')}
        </button>
      ) : (
        <>
          <button ref={confirmRef} type="button" aria-disabled={disabled} onClick={onConfirm}>
            {confirmLabel(t, action, published, differs, pointed)}
          </button>
          {differs && (
            <button type="button" aria-disabled={disabled} onClick={onSaveAndPublish}>
              {t(saveLabel)}
            </button>
          )}
        </>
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
  hasPendingEdits,
}: Readonly<PublishControlProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const { attempt, busy, action, failed, setFailed, savedVersion, unsaved } = useRequest(() =>
    setOpen(false),
  );
  // Read when the dialog opens: text not saved yet makes the draft differ even before the diff shows it.
  const [pending, setPending] = useState(false);
  const confirmRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, confirmRef);
  const titleId = useId();
  const reasonId = useId();

  const published = workflow.status === 'published';
  // The owner's `servedVersion` is always null, so the version the pointer names comes from the diff, as in the status line.
  const hasPointer = Boolean(workflow.publishedVersionId);
  const diff = useDraftDiff(workflow.id ?? '', hasPointer && open);
  const pointed = pointerVersion(diff.data);
  const faults = readiness.data?.faults.length ?? 0;
  const known = readiness.data !== undefined;
  const blocked = !published && !(known && readiness.data?.ready);
  const reason = published ? null : blockReason(t, readiness.isError || !known, faults);
  const cost = costLine(t, useWorkflowEstimate(workflow.id ?? ''), workflow.estimatedCredits);
  // A pointer and a draft that moved past it: the owner chooses between the saved version and a new one.
  const differs =
    pointed !== null && diff.data != null && (draftChangeCount(diff.data) > 0 || pending);
  const savedAndPublish = useSaveAndPublish(workflow.id ?? '', flush, enqueue);

  const close = () => {
    if (!busy) setOpen(false);
  };

  const confirm = () => {
    let stage: FailureStage = 'flush';
    return attempt(
      'confirm',
      async () => {
        // Publishing must not outrun, or ignore a failure of, the text still waiting in a panel.
        if (!published) await flush();
        stage = 'publish';
        const id = workflow.id ?? '';
        await enqueue(() =>
          builderUpdateWorkflow(id, { status: published ? 'draft' : 'published' }),
        );
        await invalidateWorkflow(queryClient, id);
      },
      () => stage,
    );
  };

  const saveAndPublish = () =>
    // A published workflow keeps its status: only the pointer moves, so members switch when the move succeeds.
    attempt(
      'saveAndPublish',
      () => savedAndPublish.run(!published),
      (error) => {
        if (error instanceof HalfPublishedError) return 'half';
        return error instanceof UnsavedEditsError ? 'flush' : 'save';
      },
    );

  const retryHalf = () => attempt('retry', savedAndPublish.retry, () => 'half');

  return (
    <div className="wb-publish">
      <button
        type="button"
        aria-disabled={blocked || undefined}
        aria-describedby={blocked && reason ? reasonId : undefined}
        onClick={() => {
          if (blocked) return;
          setFailed(null);
          setPending(hasPendingEdits());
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
        <DialogBody
          published={published}
          differs={differs}
          pointed={pointed}
          visibility={workflow.visibility}
          runs={runsText(t, hasPointer, pointed, diff.isPending)}
          cost={cost}
        />
        {failed && <PublishFailure stage={failed} unsaved={unsaved} version={savedVersion} />}
        <DialogActions
          published={published}
          differs={differs}
          pointed={pointed}
          busy={busy}
          action={action}
          retrying={failed === 'half'}
          confirmRef={confirmRef}
          onCancel={close}
          onConfirm={() => void confirm()}
          onSaveAndPublish={() => void saveAndPublish()}
          onRetry={() => void retryHalf()}
        />
      </dialog>
    </div>
  );
}
