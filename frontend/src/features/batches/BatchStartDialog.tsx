import type { WorkflowInputField } from '@flow-cortex/api-client';
import { useId, useRef, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router-dom';
import { useModalDialog } from '../../lib/useModalDialog';
import { CreditsRefusal } from '../credits/CreditsRefusal';
import {
  MAX_CONCURRENCY,
  MAX_CONTENT_CHARS,
  MIN_CONCURRENCY,
  buildBatchBody,
  parsePastedRows,
  type BatchInput,
  type InputProblem,
} from './batchInputRules';
import { batchProblem, type BatchField, type BatchProblem } from './errorMap';
import { useCreateBatch } from './useBatches';
import './batches.css';

type Source = 'paste' | 'upload';
const SOURCES: readonly Source[] = ['paste', 'upload'];
const CONCURRENCIES = Array.from({ length: MAX_CONCURRENCY - MIN_CONCURRENCY + 1 }, (_, i) => i + MIN_CONCURRENCY);

interface BatchStartDialogProps {
  readonly open: boolean;
  readonly workflowId: string;
  /** The workflow's input form: the first line then names the columns. Empty for a workflow that takes one text. */
  readonly fields?: readonly WorkflowInputField[];
  readonly onClose: () => void;
  /** The server said this workflow cannot run as a batch: the entry is removed once the dialog closes. */
  readonly onUnavailable: () => void;
}

/** Reads a file as text; `File.text()` is left out so the dialog also works where it is missing. */
function readText(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(typeof reader.result === 'string' ? reader.result : '');
    reader.onerror = () => reject(reader.error ?? new Error('read failed'));
    reader.readAsText(file);
  });
}

function ruleText(problem: InputProblem, t: ReturnType<typeof useTranslation>['t']): string {
  return problem.kind === 'rowTooLong'
    ? t('batches.rules.rowTooLong', { row: problem.row })
    : t(`batches.rules.${problem.kind}`);
}

/** The field a rule names, so its text sits under that input. */
function ruleField(problem: InputProblem): BatchField | 'file' {
  switch (problem.kind) {
    case 'noRows':
    case 'tooManyRows':
    case 'rowTooLong':
      return 'rows';
    case 'nameTooLong':
      return 'name';
    case 'concurrency':
      return 'concurrency';
    default:
      return 'content';
  }
}

/**
 * The start dialog of a batch, a native modal `<dialog>`: rows pasted one per line, or a csv, json
 * or jsonl file read as text. Every limit is checked before sending (`batchInputRules`); a refusal
 * is read by `batchProblem` (design D-6, S4-1 to S4-9). 201 opens the new batch.
 */
export function BatchStartDialog({
  open,
  workflowId,
  fields = [],
  onClose,
  onUnavailable,
}: Readonly<BatchStartDialogProps>) {
  const hasForm = fields.length > 0;
  const columns = fields.map((field) => field.key).join(',');
  const { t } = useTranslation();
  const navigate = useNavigate();
  const create = useCreateBatch(workflowId);
  const ids = useId();
  const titleId = `${ids}-title`;
  const fileId = `${ids}-file`;
  const firstFocus = useRef<HTMLButtonElement | null>(null);
  const dialogRef = useModalDialog(open, firstFocus);
  const tabRefs = useRef<Record<Source, HTMLButtonElement | null>>({ paste: null, upload: null });

  const [source, setSource] = useState<Source>('paste');
  const [text, setText] = useState(hasForm ? `${columns}\n` : '');
  const [file, setFile] = useState<{ name: string; content: string } | null>(null);
  const [skipFirstLine, setSkipFirstLine] = useState(false);
  const [name, setName] = useState('');
  const [concurrency, setConcurrency] = useState(MIN_CONCURRENCY);
  const [acknowledgeCost, setAcknowledgeCost] = useState(false);
  const [local, setLocal] = useState<InputProblem | null>(null);
  const [fileProblem, setFileProblem] = useState<string | null>(null);
  const [shown, setShown] = useState<BatchProblem | null>(null);

  const pending = create.isPending;
  const pastedLines = parsePastedRows(text);
  const hasColumnLine = hasForm && pastedLines.length > 0 && !pastedLines[0]?.trimStart().startsWith('{');
  const rowCount = pastedLines.length - (hasColumnLine ? 1 : 0);
  const labelOf = (key: string) => fields.find((field) => field.key === key)?.label ?? key;

  function chooseSource(next: Source) {
    setSource(next);
    setLocal(null);
    setShown(null);
  }

  function onTabKey(event: KeyboardEvent<HTMLButtonElement>) {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return;
    event.preventDefault();
    const next = source === 'paste' ? 'upload' : 'paste';
    chooseSource(next);
    tabRefs.current[next]?.focus();
  }

  async function onFile(chosen: File | undefined) {
    setLocal(null);
    setFileProblem(null);
    setShown(null);
    if (!chosen) {
      setFile(null);
      return;
    }
    // A UTF-16 unit takes at most 2 bytes of UTF-8 on average, so more than twice the limit in bytes
    // always holds too many characters: refuse without reading a file that large into memory.
    if (chosen.size > MAX_CONTENT_CHARS * 2) {
      setFile({ name: chosen.name, content: '' });
      setLocal({ kind: 'contentTooLong' });
      return;
    }
    try {
      const content = await readText(chosen);
      setFile({ name: chosen.name, content });
      if (content.length > MAX_CONTENT_CHARS) setLocal({ kind: 'contentTooLong' });
    } catch {
      setFile(null);
      setFileProblem(t('batches.rules.fileRead'));
    }
  }

  function send(withAcknowledgement: boolean) {
    const input: BatchInput =
      source === 'paste'
        ? { mode: 'paste', text }
        : {
            mode: 'file',
            content: file?.content ?? '',
            fileName: file?.name ?? '',
            skipFirstLine: skipFirstLine && !hasForm,
          };
    const built = buildBatchBody(input, {
      name,
      concurrency,
      acknowledgeCost: acknowledgeCost || withAcknowledgement,
    });
    setShown(null);
    if (!built.ok) {
      setLocal(source === 'upload' && file === null ? { kind: 'noContent' } : built.problem);
      return;
    }
    if (source === 'paste' && rowCount === 0) {
      setLocal({ kind: 'noRows' });
      return;
    }
    setLocal(null);
    create.mutate(built.body, {
      onSuccess: (batch) => {
        onClose();
        navigate(`/runs/batches/${batch.id}`);
      },
      onError: (error) => {
        const problem = batchProblem(error, 'create', t);
        if (problem.effect === 'hideEntry' || problem.effect === 'gone') onUnavailable();
        setShown(problem);
      },
    });
  }

  const fieldText = (field: BatchField | 'file'): string | undefined => {
    if (local && ruleField(local) === field) return ruleText(local, t);
    if (field === 'file') return fileProblem ?? undefined;
    return shown?.fields[field];
  };
  const rowsText = fieldText('rows');
  const contentText = fieldText('content') ?? fieldText('file');
  const nameText = fieldText('name');
  const concurrencyText = fieldText('concurrency');
  const alertProblem = shown && Object.keys(shown.fields).length === 0 ? shown : null;

  return (
    <dialog
      ref={dialogRef}
      className="batch-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        if (!pending) onClose();
      }}
      onClose={() => {
        if (open && !pending) onClose();
      }}
    >
      <h2 id={titleId}>{t('batches.dialog.title')}</h2>
      <p className="batch-dialog__lede">{t('batches.dialog.lede')}</p>
      <form
        className="batch-dialog__body"
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          if (!pending) send(false);
        }}
      >
        <div role="tablist" aria-label={t('batches.dialog.tabs')} className="batch-tabs">
          {SOURCES.map((value) => (
            <button
              key={value}
              ref={(node) => {
                tabRefs.current[value] = node;
                if (value === 'paste') firstFocus.current = node;
              }}
              type="button"
              role="tab"
              id={`${ids}-tab-${value}`}
              aria-selected={source === value}
              aria-controls={`${ids}-panel-${value}`}
              tabIndex={source === value ? 0 : -1}
              className="batch-tab"
              onClick={() => chooseSource(value)}
              onKeyDown={onTabKey}
            >
              {t(value === 'paste' ? 'batches.dialog.tabPaste' : 'batches.dialog.tabUpload')}
            </button>
          ))}
        </div>

        {source === 'paste' ? (
          <div
            role="tabpanel"
            id={`${ids}-panel-paste`}
            aria-labelledby={`${ids}-tab-paste`}
            className="batch-field"
          >
            <label htmlFor={`${ids}-rows`}>{t('batches.dialog.rows')}</label>
            <textarea
              id={`${ids}-rows`}
              className="batch-textarea"
              value={text}
              aria-invalid={rowsText ? true : undefined}
              aria-describedby={`${ids}-rows-help`}
              onChange={(event) => {
                setText(event.target.value);
                setLocal(null);
              }}
            />
            <p id={`${ids}-rows-help`} className="batch-help">
              {hasForm
                ? t('batches.dialog.formRowsHelp', { columns })
                : t('batches.dialog.rowsHelp')}
            </p>
            <p className="batch-counter">{t('batches.dialog.rowCount', { count: rowCount })}</p>
            {rowsText && (
              <p className="batch-error" role="alert">
                {rowsText}
              </p>
            )}
          </div>
        ) : (
          <div
            role="tabpanel"
            id={`${ids}-panel-upload`}
            aria-labelledby={`${ids}-tab-upload`}
            className="batch-field"
          >
            <label htmlFor={fileId}>{t('batches.dialog.file')}</label>
            <input
              id={fileId}
              type="file"
              className="batch-file"
              accept=".csv,.json,.jsonl"
              aria-describedby={`${ids}-file-help`}
              aria-invalid={contentText ? true : undefined}
              onChange={(event) => void onFile(event.target.files?.[0])}
            />
            <p id={`${ids}-file-help`} className="batch-help">
              {hasForm
                ? t('batches.dialog.formFileHelp', { columns })
                : t('batches.dialog.fileHelp')}
            </p>
            <p aria-live="polite" className="batch-counter">
              {file
                ? t('batches.dialog.fileChosen', { name: file.name })
                : t('batches.dialog.fileNone')}
            </p>
            {!hasForm && (
              <label className="batch-check">
                <input
                  type="checkbox"
                  checked={skipFirstLine}
                  onChange={(event) => setSkipFirstLine(event.target.checked)}
                />
                {t('batches.dialog.skipFirstLine')}
              </label>
            )}
            {contentText && (
              <p className="batch-error" role="alert">
                {contentText}
              </p>
            )}
          </div>
        )}

        <div className="batch-field">
          <label htmlFor={`${ids}-name`}>{t('batches.dialog.name')}</label>
          <input
            id={`${ids}-name`}
            type="text"
            className="batch-input"
            value={name}
            aria-invalid={nameText ? true : undefined}
            onChange={(event) => setName(event.target.value)}
          />
          {nameText && (
            <p className="batch-error" role="alert">
              {nameText}
            </p>
          )}
        </div>

        <div className="batch-field">
          <label htmlFor={`${ids}-concurrency`}>{t('batches.dialog.concurrency')}</label>
          <select
            id={`${ids}-concurrency`}
            className="batch-select"
            value={concurrency}
            aria-invalid={concurrencyText ? true : undefined}
            onChange={(event) => setConcurrency(Number(event.target.value))}
          >
            {CONCURRENCIES.map((value) => (
              <option key={value} value={value}>
                {value}
              </option>
            ))}
          </select>
          {concurrencyText && (
            <p className="batch-error" role="alert">
              {concurrencyText}
            </p>
          )}
        </div>

        <label className="batch-check">
          <input
            type="checkbox"
            checked={acknowledgeCost}
            onChange={(event) => setAcknowledgeCost(event.target.checked)}
          />
          {t('batches.dialog.cost')}
        </label>

        {alertProblem && (
          <>
            {alertProblem.credits ? (
              <>
                <CreditsRefusal
                  message={alertProblem.message}
                  busy={pending}
                  onRunAnyway={alertProblem.credits.canAcknowledge ? () => send(true) : undefined}
                />
                {!alertProblem.credits.canAcknowledge && (
                  <Link className="batch-link" to="/profile">
                    {t('batches.errors.topUp')}
                  </Link>
                )}
              </>
            ) : (
              <div role="alert" className="batch-alert">
                <p>{alertProblem.message}</p>
                {alertProblem.detail && <p>{alertProblem.detail}</p>}
                {alertProblem.rows && (
                  <ul>
                    {alertProblem.rows.map(({ row, field, reason }) => (
                      <li key={`${row}-${field ?? ''}`}>
                        {field
                          ? t('batches.errors.formAnswer', { row, field: labelOf(field), reason })
                          : reason}
                      </li>
                    ))}
                  </ul>
                )}
                {alertProblem.linkToList && (
                  <Link className="batch-link" to="/runs/batches">
                    {t('batches.errors.unfinishedLink')}
                  </Link>
                )}
                {alertProblem.effect === 'retry' && (
                  <button type="button" className="batch-btn" onClick={() => send(false)}>
                    {t('batches.errors.retry')}
                  </button>
                )}
              </div>
            )}
          </>
        )}

        <div className="batch-actions">
          <button
            type="submit"
            className="batch-btn batch-btn--primary"
            aria-busy={pending}
            aria-disabled={pending}
          >
            {pending ? t('batches.dialog.starting') : t('batches.dialog.start')}
          </button>
          <button
            type="button"
            className="batch-btn batch-btn--quiet"
            onClick={() => {
              if (!pending) onClose();
            }}
          >
            {t('batches.dialog.close')}
          </button>
        </div>
      </form>
    </dialog>
  );
}
