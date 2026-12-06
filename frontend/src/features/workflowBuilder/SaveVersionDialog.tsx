import { useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import { useSaveVersion } from '../workflow/useVersions';
import { UnsavedEditsError, UnsavedEditsList, type UnsavedLine } from './UnsavedEditsList';
import './WorkflowBuilderPage.css';

/** The longest changelog the server takes. */
export const CHANGELOG_MAX = 200;

interface SaveVersionDialogProps {
  readonly workflowId: string;
  /** Sends the text still waiting in a step panel; rejects when it was not saved (WB-611). */
  readonly flush: () => Promise<void>;
  /** The page's serial write queue. */
  readonly enqueue: <T>(job: () => Promise<T>) => Promise<T>;
}

type Outcome =
  | { readonly kind: 'saved'; readonly version: number }
  | { readonly kind: 'unchanged'; readonly version: number }
  | { readonly kind: 'flush'; readonly lines: readonly UnsavedLine[] }
  | { readonly kind: 'failed' };

/** "Save version": an optional changelog, then one save through the shared version mutation. Saving does not publish. */
export function SaveVersionDialog({
  workflowId,
  flush,
  enqueue,
}: Readonly<SaveVersionDialogProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [changelog, setChangelog] = useState('');
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const fieldRef = useRef<HTMLTextAreaElement>(null);
  const dialogRef = useModalDialog(open, fieldRef);
  const titleId = useId();
  const fieldId = useId();
  const countId = useId();
  const save = useSaveVersion(workflowId);

  const close = () => {
    if (!busy) setOpen(false);
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setOutcome(null);
    try {
      // A version must hold the text still waiting in a panel.
      await flush();
      const saved = await enqueue(() => save.mutateAsync(changelog.trim()));
      setOutcome({
        kind: saved.deduplicated ? 'unchanged' : 'saved',
        version: saved.version.version,
      });
      if (!saved.deduplicated) setChangelog('');
    } catch (error) {
      setOutcome(
        error instanceof UnsavedEditsError
          ? { kind: 'flush', lines: error.lines }
          : { kind: 'failed' },
      );
    } finally {
      sending.current = false;
      setBusy(false);
    }
  };

  return (
    <div className="wb-publish">
      <button
        type="button"
        onClick={() => {
          setOutcome(null);
          setOpen(true);
        }}
      >
        {t('workflowBuilder.saveVersion.open')}
      </button>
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
          {t('workflowBuilder.saveVersion.title')}
        </h2>
        <form onSubmit={(event) => void submit(event)}>
          <label htmlFor={fieldId}>{t('workflowBuilder.saveVersion.changelog')}</label>
          <textarea
            id={fieldId}
            ref={fieldRef}
            value={changelog}
            maxLength={CHANGELOG_MAX}
            rows={3}
            aria-describedby={countId}
            onChange={(event) => setChangelog(event.target.value)}
          />
          <p id={countId}>
            {t('workflowBuilder.saveVersion.count', {
              count: changelog.length,
              max: CHANGELOG_MAX,
            })}
          </p>
          <SaveOutcome outcome={outcome} />
          <div className="wb-dialog__actions">
            <button type="button" disabled={busy} onClick={close}>
              {t('workflowBuilder.saveVersion.close')}
            </button>
            <button type="submit" aria-disabled={busy || undefined}>
              {t(busy ? 'workflowBuilder.saveVersion.saving' : 'workflowBuilder.saveVersion.save')}
            </button>
          </div>
        </form>
      </dialog>
    </div>
  );
}

function SaveOutcome({ outcome }: Readonly<{ outcome: Outcome | null }>) {
  const { t } = useTranslation();
  if (!outcome) return null;
  if (outcome.kind === 'saved' || outcome.kind === 'unchanged') {
    const key = outcome.kind === 'saved' ? 'saved' : 'unchanged';
    return <output>{t(`workflowBuilder.saveVersion.${key}`, { n: outcome.version })}</output>;
  }
  if (outcome.kind === 'flush') {
    return (
      <div role="alert">
        <p>{t('workflowBuilder.saveVersion.flushFailed')}</p>
        <UnsavedEditsList lines={outcome.lines} />
      </div>
    );
  }
  return <p role="alert">{t('workflowBuilder.saveVersion.failed')}</p>;
}
