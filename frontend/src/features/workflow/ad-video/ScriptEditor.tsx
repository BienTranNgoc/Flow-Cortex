import { useCallback, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { ReviewTaskResponse, ScriptRevisionResponse } from '@flow-cortex/api-client';
import { useModalDialog } from '../../../lib/useModalDialog';
import { isLostRace } from '../lostRace';
import { useSaveRevisionMutation } from '../useWorkflows';

/**
 * The script generator aims for 22–30 whitespace-separated words to fill about 10 seconds of
 * speech, and the video is 10 seconds long; past this many words the voice-over likely overruns.
 */
const MAX_SCRIPT_WORDS = 30;
const MAX_MC_SEGMENT_WORDS = 15;

function wordCount(text: string): number {
  return text.split(/\s+/).filter(Boolean).length;
}

function sanitizeMcSegment(text: string): string {
  return text.replaceAll('\r\n', '\n').replace(/\n{2,}/g, '\n').trim();
}

const SENTENCE_END_RE = /[.!?…]/;
const LINE_BREAK_RE = /[\r\n\u2028\u2029]/;

function findSentenceBoundary(text: string): number {
  const firstBr = text.search(LINE_BREAK_RE);
  if (firstBr === -1) {
    const relIdx = text.slice(1).search(/[.!?…]\s/);
    return relIdx === -1 ? -1 : relIdx + 1;
  }
  let lastBr = text.length - 1;
  while (lastBr > firstBr && !LINE_BREAK_RE.test(text[lastBr] ?? '')) {
    lastBr -= 1;
  }
  let idx = firstBr - 1;
  while (idx >= 0 && /\s/.test(text[idx] ?? '')) {
    idx -= 1;
  }
  if (idx < 1 || !SENTENCE_END_RE.test(text[idx] ?? '')) return -1;
  if (/\S/.test(text.slice(idx + 1, lastBr + 1))) return -1;
  return idx;
}

export function splitMcScript(text: string): [string, string] {
  const normalized = text.replaceAll('\r\n', '\n');
  if (!normalized.trim()) return ['', ''];
  const sep = normalized.indexOf('\n\n');
  if (sep !== -1) {
    return [
      sanitizeMcSegment(normalized.slice(0, sep)),
      sanitizeMcSegment(normalized.slice(sep + 2)),
    ];
  }
  const trimmed = normalized.trim();
  const lines = trimmed.split('\n').map((l) => l.trim()).filter(Boolean);
  if (lines.length >= 2) {
    return [lines[0] ?? '', lines.slice(1).join(' ')];
  }
  const boundaryIdx = findSentenceBoundary(trimmed);
  if (boundaryIdx !== -1) {
    const first = trimmed.slice(0, boundaryIdx + 1).trim();
    const rest = trimmed.slice(boundaryIdx + 1).trim();
    if (first && rest) return [first, rest];
  }
  return [trimmed, ''];
}

export function joinMcScript(mcHook: string, productClose: string): string {
  const first = sanitizeMcSegment(mcHook);
  const second = sanitizeMcSegment(productClose);
  if (!first && !second) return '';
  return `${first}\n\n${second}`;
}

function McSegmentField({
  id,
  label,
  value,
  showUnsaved = false,
  readOnly,
  onChange,
}: Readonly<{
  id: string;
  label: string;
  value: string;
  showUnsaved?: boolean;
  readOnly: boolean;
  onChange: (next: string) => void;
}>) {
  const { t } = useTranslation();
  const words = wordCount(value);
  const over = words > MAX_MC_SEGMENT_WORDS;
  const seconds = Math.max(0, Math.round(words / 3));
  return (
    <div className="field pv-scene-card">
      <div className="pv-field-header">
        <label htmlFor={id}>{label}</label>
        <div className="pv-scene-metrics">
          {showUnsaved && (
            <span className="pv-unsaved-badge">{t('workflow.script.unsavedBadge')}</span>
          )}
          <span className={over ? 'pv-metric-pill pv-metric-pill--over' : 'pv-metric-pill'}>
            {`${words}/${MAX_MC_SEGMENT_WORDS}`}
          </span>
          <span className="pv-metric-pill">{`~${seconds}s`}</span>
        </div>
      </div>
      <textarea
        id={id}
        rows={3}
        value={value}
        readOnly={readOnly}
        onChange={(event) => onChange(event.target.value)}
        aria-describedby={over ? 'script-length-warning' : undefined}
        aria-label={label}
      />
    </div>
  );
}

export type SaveBeforeApproveFn = () => Promise<{
  revisionId: string;
  expectedVersion: number;
}>;

interface ScriptEditorProps {
  runId: string;
  task: ReviewTaskResponse;
  revisions: ScriptRevisionResponse[];
  onApprovalBlockedChange: (blocked: boolean) => void;
  onSaveBeforeApproveChange?: (saveFn: SaveBeforeApproveFn | null) => void;
  isMcTemplate?: boolean | undefined;
  decisionPending?: boolean;
  approvalActions?: ReactNode;
}

type ScriptFields = [string, string];

interface WorkingCopy {
  revision: ScriptRevisionResponse | undefined;
  fields: ScriptFields;
  pinned: boolean;
}

function scriptFields(
  revision: ScriptRevisionResponse | undefined,
  isMcTemplate: boolean,
): ScriptFields {
  const content = revision?.content ?? '';
  return isMcTemplate ? splitMcScript(content) : [content, ''];
}

function scriptContent(fields: ScriptFields, isMcTemplate: boolean): string {
  return isMcTemplate ? joinMcScript(...fields) : fields[0];
}

export function ScriptEditor({
  runId,
  task,
  revisions,
  onApprovalBlockedChange,
  onSaveBeforeApproveChange,
  isMcTemplate = false,
  decisionPending = false,
  approvalActions,
}: Readonly<ScriptEditorProps>) {
  const { t } = useTranslation();
  const latest = revisions.at(-1);
  const [workingCopy, setWorkingCopy] = useState<WorkingCopy | null>(null);
  const [pendingRevision, setPendingRevision] = useState<{
    revision: ScriptRevisionResponse;
    fromRestore: boolean;
  } | null>(null);
  const editorRef = useRef<HTMLDivElement>(null);
  const focusAfterRestore = useRef(false);
  const {
    mutateAsync,
    isPending: savePending,
    isError: saveFailed,
    error: saveError,
  } = useSaveRevisionMutation(runId, task.id ?? '');

  const hasUnsavedEdits =
    workingCopy !== null &&
    scriptContent(workingCopy.fields, isMcTemplate).trim() !==
      scriptContent(scriptFields(workingCopy.revision, isMcTemplate), isMcTemplate).trim();
  const latestNumber = latest?.revisionNumber ?? 0;
  const copyNumber = workingCopy?.revision?.revisionNumber ?? 0;
  const followLatest = !workingCopy?.pinned && !hasUnsavedEdits && copyNumber < latestNumber;
  const activeCopy = followLatest ? null : workingCopy;
  const selectedRevision = activeCopy?.revision ?? latest;
  const fields = activeCopy?.fields ?? scriptFields(selectedRevision, isMcTemplate);
  const effectiveDraft = scriptContent(fields, isMcTemplate);
  const viewingOlder = Boolean(activeCopy?.pinned && selectedRevision?.id !== latest?.id);
  const draftOutdated = hasUnsavedEdits && !viewingOlder && copyNumber < latestNumber;
  const needsSaveBeforeApprove = hasUnsavedEdits || viewingOlder;
  const revisionsReady =
    latest?.id === task.currentRevisionId &&
    copyNumber <= latestNumber &&
    task.version !== undefined;
  const historyLocked = savePending || decisionPending || !revisionsReady;
  const words = wordCount(effectiveDraft);
  const tooLong = words > MAX_SCRIPT_WORDS;
  const estimatedSeconds = Math.max(0, Math.round(words / 3));

  const mcHookWords = wordCount(fields[0]);
  const mcCloseWords = wordCount(fields[1]);
  const mcHookOver = mcHookWords > MAX_MC_SEGMENT_WORDS;
  const mcCloseOver = mcCloseWords > MAX_MC_SEGMENT_WORDS;
  const mcMissingSegment =
    isMcTemplate && (!sanitizeMcSegment(fields[0]) || !sanitizeMcSegment(fields[1]));
  const blocked = savePending || !revisionsReady || mcMissingSegment || draftOutdated;

  useEffect(() => {
    onApprovalBlockedChange(blocked);
  }, [blocked, onApprovalBlockedChange]);

  const saveRevision = useCallback(
    async (submitted: ScriptFields) => {
      if (task.version === undefined) {
        throw new Error('Missing task version');
      }
      const content = scriptContent(submitted, isMcTemplate);
      const created = await mutateAsync({
        content,
        expectedVersion: task.version,
      });
      if (!created.id) {
        throw new Error('Missing revision id');
      }
      const revision = { ...created, content: created.content ?? content };
      setWorkingCopy((previous) => ({
        revision,
        fields:
          previous && previous.fields !== submitted
            ? previous.fields
            : scriptFields(revision, isMcTemplate),
        pinned: false,
      }));
      return {
        revisionId: created.id,
        expectedVersion: created.reviewTaskVersion ?? task.version + 1,
      };
    },
    [isMcTemplate, mutateAsync, task.version],
  );

  useEffect(() => {
    onSaveBeforeApproveChange?.(needsSaveBeforeApprove ? () => saveRevision(fields) : null);
  }, [fields, needsSaveBeforeApprove, onSaveBeforeApproveChange, saveRevision]);

  useWarnOnUnsavedChanges(hasUnsavedEdits);

  useEffect(() => {
    if (!pendingRevision && focusAfterRestore.current) {
      focusAfterRestore.current = false;
      editorRef.current?.querySelector('textarea')?.focus();
    }
  }, [pendingRevision]);

  const loadRevision = (revision: ScriptRevisionResponse) => {
    setWorkingCopy(
      revision.id === latest?.id
        ? null
        : { revision, fields: scriptFields(revision, isMcTemplate), pinned: true },
    );
  };
  const selectRevision = (revision: ScriptRevisionResponse) => {
    if (hasUnsavedEdits) {
      setPendingRevision({ revision, fromRestore: false });
    } else {
      loadRevision(revision);
    }
  };
  const editFields = (next: ScriptFields) => {
    setWorkingCopy({ revision: selectedRevision, fields: next, pinned: viewingOlder });
  };
  const restoreRevision = draftOutdated ? latest : selectedRevision;

  return (
    <div ref={editorRef} className="script-editor">
      <RevisionHistory
        revisions={revisions}
        selectedRevisionId={selectedRevision?.id}
        latestRevisionId={latest?.id}
        approvedRevisionId={task.approvedRevisionId}
        disabled={historyLocked}
        onSelectRevision={selectRevision}
      />
      {isMcTemplate ? (
        <div className="pv-mc-script-grid">
          <McSegmentField
            id="script-mc-hook"
            label={t('workflow.script.mcHookLabel')}
            value={fields[0]}
            readOnly={decisionPending}
            showUnsaved={hasUnsavedEdits}
            onChange={(val) => editFields([val, fields[1]])}
          />
          <McSegmentField
            id="script-mc-close"
            label={t('workflow.script.productCloseLabel')}
            value={fields[1]}
            readOnly={decisionPending}
            onChange={(val) => editFields([fields[0], val])}
          />
          <div aria-live="polite">
            {(tooLong || mcHookOver || mcCloseOver) && (
              <p id="script-length-warning" className="field-hint">
                {t('workflow.script.tooLong', { max: MAX_SCRIPT_WORDS })}
              </p>
            )}
          </div>
        </div>
      ) : (
        <div className="field pv-scene-card">
          <div className="pv-field-header">
            <label htmlFor="script-draft">{t('workflow.script.label')}</label>
            <div className="pv-scene-metrics">
              {hasUnsavedEdits && (
                <span className="pv-unsaved-badge">{t('workflow.script.unsavedBadge')}</span>
              )}
              <span className={tooLong ? 'pv-metric-pill pv-metric-pill--over' : 'pv-metric-pill'}>
                {`${words}/${MAX_SCRIPT_WORDS}`}
              </span>
              <span className="pv-metric-pill">{`~${estimatedSeconds}s`}</span>
            </div>
          </div>
          <textarea
            id="script-draft"
            rows={5}
            value={fields[0]}
            readOnly={decisionPending}
            onChange={(event) => editFields([event.target.value, ''])}
            aria-describedby={tooLong ? 'script-length-warning' : undefined}
          />
          <div aria-live="polite">
            {tooLong && (
              <p id="script-length-warning" className="field-hint">
                {t('workflow.script.tooLong', { max: MAX_SCRIPT_WORDS })}
              </p>
            )}
          </div>
        </div>
      )}
      <div className="pv-review-footer">
        <div className="pv-review-footer-left">
          <button
            type="button"
            className={
              hasUnsavedEdits && !blocked && !decisionPending
                ? 'pv-script-save-btn pv-script-save-btn--dirty'
                : 'pv-script-save-btn'
            }
            onClick={() => {
              void saveRevision(fields).catch(() => {});
            }}
            disabled={!hasUnsavedEdits || blocked || decisionPending}
            aria-busy={savePending}
          >
            {savePending ? t('workflow.script.saving') : t('workflow.script.save')}
          </button>
          {hasUnsavedEdits && restoreRevision && (
            <button
              type="button"
              className="pv-secondary-btn"
              disabled={historyLocked}
              onClick={() => setPendingRevision({ revision: restoreRevision, fromRestore: true })}
            >
              {t(draftOutdated ? 'workflow.script.restoreLatest' : 'workflow.script.restoreSaved')}
            </button>
          )}
        </div>
        {approvalActions && <div className="pv-review-footer-right">{approvalActions}</div>}
      </div>
      {mcMissingSegment && (
        <p role="alert" className="field-hint">
          {t('workflow.script.bothSegmentsRequired')}
        </p>
      )}
      {draftOutdated && (
        <p role="alert" className="field-hint">
          {t('workflow.script.draftOutdated')}
        </p>
      )}
      {saveFailed && (
        <p role="alert" className="approval-error">
          {isLostRace(saveError)
            ? t('workflow.approval.scriptMovedOn')
            : t('workflow.script.saveFailed')}
        </p>
      )}
      <ReplaceRevisionDialog
        open={pendingRevision !== null}
        onCancel={() => setPendingRevision(null)}
        onConfirm={() => {
          if (pendingRevision) {
            focusAfterRestore.current = pendingRevision.fromRestore;
            loadRevision(pendingRevision.revision);
          }
          setPendingRevision(null);
        }}
      />
    </div>
  );
}

function ReplaceRevisionDialog({
  open,
  onCancel,
  onConfirm,
}: Readonly<{
  open: boolean;
  onCancel: () => void;
  onConfirm: () => void;
}>) {
  const { t } = useTranslation();
  const titleId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, cancelRef);

  return (
    <dialog
      ref={dialogRef}
      className="pv-confirm-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onCancel();
      }}
    >
      <div className="pv-confirm-body">
        <h3 id={titleId} className="pv-confirm-title">
          {t('workflow.script.replaceTitle')}
        </h3>
        <p className="pv-confirm-text">{t('workflow.script.replaceConfirm')}</p>
        <div className="pv-confirm-actions">
          <button ref={cancelRef} type="button" onClick={onCancel}>
            {t('workflow.script.replaceCancel')}
          </button>
          <button type="button" className="primary-button" onClick={onConfirm}>
            {t('workflow.script.replaceConfirmAction')}
          </button>
        </div>
      </div>
    </dialog>
  );
}

/**
 * A revision is only durable once saved, so an unsaved edit has to survive a reload — a tab
 * closed by accident would otherwise lose the text with no trace and no way to recover it.
 */
function useWarnOnUnsavedChanges(dirty: boolean) {
  const { t } = useTranslation();
  useEffect(() => {
    if (!dirty) {
      return;
    }
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    const warnForInternalLink = (event: MouseEvent) => {
      if (
        event.defaultPrevented ||
        event.button !== 0 ||
        event.metaKey ||
        event.ctrlKey ||
        event.shiftKey ||
        event.altKey ||
        !(event.target instanceof Element)
      ) {
        return;
      }
      const anchor = event.target.closest<HTMLAnchorElement>('a[href]');
      if (!anchor || anchor.target === '_blank' || anchor.hasAttribute('download')) {
        return;
      }
      const destination = new URL(anchor.href, window.location.href);
      if (destination.origin !== window.location.origin) {
        return;
      }
      if (!window.confirm(t('workflow.script.leaveConfirm'))) {
        event.preventDefault();
        event.stopPropagation();
      }
    };
    window.addEventListener('beforeunload', warn);
    document.addEventListener('click', warnForInternalLink, true);
    return () => {
      window.removeEventListener('beforeunload', warn);
      document.removeEventListener('click', warnForInternalLink, true);
    };
  }, [dirty, t]);
}

function previewSnippet(content: string | undefined): string {
  const clean = (content ?? '').replace(/\s+/g, ' ').trim();
  if (!clean) return '';
  return clean.length > 34 ? `${clean.slice(0, 34)}…` : clean;
}

function RevisionHistory({
  revisions,
  selectedRevisionId,
  latestRevisionId,
  approvedRevisionId,
  disabled,
  onSelectRevision,
}: Readonly<{
  revisions: ScriptRevisionResponse[];
  selectedRevisionId: string | undefined;
  latestRevisionId: string | undefined;
  approvedRevisionId: string | undefined;
  disabled: boolean;
  onSelectRevision: (revision: ScriptRevisionResponse) => void;
}>) {
  const { t } = useTranslation();
  if (revisions.length === 0) {
    return null;
  }
  const newestFirst = [...revisions].reverse();
  return (
    <div className="pv-revision-bar">
      <select
        className="pv-revision-select"
        aria-label={t('workflow.script.history')}
        disabled={disabled}
        value={selectedRevisionId ?? latestRevisionId ?? ''}
        onChange={(event) => {
          const picked = revisions.find((r) => r.id === event.target.value);
          if (picked) {
            onSelectRevision(picked);
          }
        }}
      >
        {newestFirst.map((revision) => {
          const base = t('workflow.script.revision', { number: revision.revisionNumber });
          const tags: string[] = [];
          if (revision.id === latestRevisionId) tags.push(t('workflow.script.latest'));
          if (revision.id === approvedRevisionId) tags.push(t('workflow.script.approved'));
          const tagText = tags.length > 0 ? ` (${tags.join(', ')})` : '';
          const snippet = previewSnippet(revision.content);
          return (
            <option key={revision.id} value={revision.id ?? ''}>
              {snippet ? `${base}${tagText} — ${snippet}` : `${base}${tagText}`}
            </option>
          );
        })}
      </select>
    </div>
  );
}
