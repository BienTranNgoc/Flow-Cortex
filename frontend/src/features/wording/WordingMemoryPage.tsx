import type { DubRuleResponse } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { ConfirmDialog } from '../passport/ConfirmDialog';
import { useRetry } from '../passport/usePassport';
import { PairText } from './PairText';
import { LENGTH_PROBLEM, saveProblem } from './saveProblem';
import { useDeleteRuleMutation, useDubRulesQuery, useRememberMutation } from './useWording';
import './WordingCard.css';
import './WordingMemoryPage.css';

const savedFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' });

const deleteButtonId = (ruleId: string) => `delete-wording-${ruleId}`;

interface AddWordingProps {
  onSaved: (message: string) => void;
  onCancel: () => void;
}

function AddWording({ onSaved, onCancel }: Readonly<AddWordingProps>) {
  const baseId = useId();
  const zhRef = useRef<HTMLInputElement>(null);
  const viRef = useRef<HTMLInputElement>(null);
  const [zh, setZh] = useState('');
  const [vi, setVi] = useState('');
  const [blank, setBlank] = useState(false);
  const save = useRememberMutation();
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);

  useEffect(() => {
    zhRef.current?.focus();
  }, []);

  const refused = save.isError ? saveProblem(save.error) : undefined;
  const problem = blank ? LENGTH_PROBLEM : refused;
  const conflict = problem?.kind === 'conflict';
  const zhInvalid = problem?.kind === 'length';
  const viInvalid = zhInvalid || problem?.kind === 'not-allowed';
  const problemId = `${baseId}-problem`;
  const hintId = `${baseId}-hint`;

  const onEdit = (set: (value: string) => void, value: string) => {
    set(value);
    setBlank(false);
    if (save.isError) save.reset();
  };

  const onSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (sending.current) return;
    const typed = { zh: zh.trim(), vi: vi.trim() };
    if (!typed.zh || !typed.vi) {
      setBlank(true);
      (typed.zh ? viRef : zhRef).current?.focus();
      return;
    }
    sending.current = true;
    try {
      await save.mutateAsync(conflict ? { ...typed, replace: true } : typed);
      onSaved(`${conflict ? 'Replaced' : 'Remembered'}. Used in videos you start from now on.`);
    } catch (error) {
      const { kind } = saveProblem(error);
      if (kind === 'length') zhRef.current?.focus();
      if (kind === 'not-allowed') viRef.current?.focus();
    } finally {
      sending.current = false;
    }
  };

  let saveLabel = 'Save';
  if (save.isPending) saveLabel = 'Saving…';
  else if (conflict) saveLabel = 'Replace';
  else if (problem?.kind === 'failed') saveLabel = 'Try again';

  return (
    <form
      className="wording-form"
      aria-label="Add wording"
      noValidate
      onSubmit={(event) => void onSubmit(event)}
    >
      <div className="field">
        <label htmlFor={`${baseId}-zh`}>Chinese phrase</label>
        <input
          id={`${baseId}-zh`}
          ref={zhRef}
          type="text"
          lang="zh-Hans"
          autoComplete="off"
          value={zh}
          readOnly={save.isPending}
          onChange={(event) => onEdit(setZh, event.target.value)}
          aria-invalid={zhInvalid ? true : undefined}
          aria-describedby={zhInvalid ? problemId : undefined}
        />
      </div>
      <div className="field">
        <label htmlFor={`${baseId}-vi`}>Your wording</label>
        <input
          id={`${baseId}-vi`}
          ref={viRef}
          type="text"
          lang="vi"
          autoComplete="off"
          value={vi}
          readOnly={save.isPending}
          onChange={(event) => onEdit(setVi, event.target.value)}
          aria-invalid={viInvalid ? true : undefined}
          aria-describedby={viInvalid ? `${hintId} ${problemId}` : hintId}
        />
        <p id={hintId} className="wording-hint">
          Don&apos;t save prices, product names or offers.
        </p>
      </div>
      {problem && (
        <p id={problemId} role="alert">
          {problem.message}
        </p>
      )}
      <div className="wording-actions">
        <button type="submit" aria-disabled={save.isPending} aria-busy={save.isPending}>
          {saveLabel}
        </button>
        <button
          type="button"
          aria-disabled={save.isPending}
          onClick={() => {
            if (!sending.current) onCancel();
          }}
        >
          Cancel
        </button>
      </div>
    </form>
  );
}

interface RuleListProps {
  label: string;
  rules: DubRuleResponse[];
  onDelete: (rule: DubRuleResponse) => void;
}

function RuleList({ label, rules, onDelete }: Readonly<RuleListProps>) {
  return (
    <ul className="wording-rules" aria-label={label}>
      {rules.map((rule) => (
        <li key={rule.id} className="wording-rule">
          <dl>
            <div>
              <dt>Chinese phrase</dt>
              <dd lang="zh-Hans">{rule.zh}</dd>
            </div>
            <div>
              <dt>Your wording</dt>
              <dd lang="vi">{rule.vi}</dd>
            </div>
            <div>
              <dt>Saved</dt>
              <dd>
                <time dateTime={rule.createdAt}>
                  {savedFormat.format(new Date(rule.createdAt))}
                </time>
              </dd>
            </div>
          </dl>
          <button
            id={deleteButtonId(rule.id)}
            type="button"
            aria-haspopup="dialog"
            onClick={() => onDelete(rule)}
          >
            Delete
            <span className="visually-hidden">
              {' '}
              <PairText zh={rule.zh} vi={rule.vi} />
            </span>
          </button>
        </li>
      ))}
    </ul>
  );
}

/** `/wording-memory`: every wording stored for the signed-in member, remembered or declined. */
export function WordingMemoryPage() {
  const declinedId = useId();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const addRef = useRef<HTMLButtonElement>(null);
  const rulesQuery = useDubRulesQuery();
  const onRetry = useRetry(rulesQuery, headingRef);
  const remove = useDeleteRuleMutation();
  const [adding, setAdding] = useState(false);
  const [asking, setAsking] = useState<DubRuleResponse>();
  const [said, setSaid] = useState('');
  const sending = useRef(false);

  // The form leaves with its buttons, so focus goes back to the one that opened it.
  const formClosed = useRef(false);
  useEffect(() => {
    if (adding || !formClosed.current) return;
    formClosed.current = false;
    addRef.current?.focus();
  }, [adding]);
  const closeForm = (message: string) => {
    formClosed.current = true;
    setAdding(false);
    setSaid(message);
  };

  // Runs after the dialog has given focus back to the button of the deleted entry.
  const [deleted, setDeleted] = useState<{ nextId: string | undefined }>();
  useEffect(() => {
    if (!deleted) return;
    const next = deleted.nextId && document.getElementById(deleteButtonId(deleted.nextId));
    (next || headingRef.current)?.focus();
  }, [deleted]);

  const rules = rulesQuery.data;
  const remembered = rules?.filter((rule) => !rule.declined) ?? [];
  const declined = rules?.filter((rule) => rule.declined) ?? [];

  const onAskDelete = (rule: DubRuleResponse) => {
    remove.reset();
    setSaid('');
    setAsking(rule);
  };
  const onDelete = async (rule: DubRuleResponse) => {
    if (sending.current) return;
    sending.current = true;
    const shown = [...remembered, ...declined];
    const at = shown.findIndex(({ id }) => id === rule.id);
    try {
      await remove.mutateAsync(rule.id);
      setSaid('Deleted.');
      setDeleted({ nextId: (shown[at + 1] ?? shown[at - 1])?.id });
    } catch {
      // The mutation holds the error, which the alert below reads.
    } finally {
      sending.current = false;
      setAsking(undefined);
    }
  };

  return (
    <main className="wording-page">
      <h1 ref={headingRef} tabIndex={-1}>
        Wording memory
      </h1>
      <p>
        Used when the same Chinese phrase appears in your next videos. Only you can see this list.
      </p>
      <p role="status">{said}</p>
      {rulesQuery.isPending && <output>Loading your wording…</output>}
      {!rules && rulesQuery.isError && (
        <>
          <p role="alert">Couldn&apos;t load your wording.</p>
          <button type="button" onClick={onRetry}>
            Try again
          </button>
        </>
      )}
      {rules && (
        <>
          {adding ? (
            <AddWording onSaved={closeForm} onCancel={() => closeForm('')} />
          ) : (
            <button
              ref={addRef}
              type="button"
              onClick={() => {
                setSaid('');
                setAdding(true);
              }}
            >
              Add wording
            </button>
          )}
          {remove.isError && <p role="alert">Couldn&apos;t delete this wording. Try again.</p>}
          {remembered.length > 0 ? (
            <RuleList label="Remembered wording" rules={remembered} onDelete={onAskDelete} />
          ) : (
            <p>Nothing remembered yet. Edit a line, approve the video, and choose Remember.</p>
          )}
          {declined.length > 0 && (
            <section aria-labelledby={declinedId}>
              <h2 id={declinedId}>Not suggested again</h2>
              <RuleList label="Not suggested again" rules={declined} onDelete={onAskDelete} />
            </section>
          )}
        </>
      )}
      <ConfirmDialog
        open={asking !== undefined}
        title="Delete this wording?"
        cancelLabel="Cancel"
        confirmLabel="Delete"
        busyLabel="Deleting…"
        busy={remove.isPending}
        onCancel={() => setAsking(undefined)}
        onConfirm={() => {
          if (asking) void onDelete(asking);
        }}
      >
        {asking && (
          <p>
            <PairText zh={asking.zh} vi={asking.vi} />
          </p>
        )}
        <p>Videos you already made won&apos;t change.</p>
      </ConfirmDialog>
    </main>
  );
}
