import type { DubRuleResponse } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { ConfirmDialog } from '../../app/ConfirmDialog';
import { PageContainer } from '../../app/layout/PageContainer';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { formatDateTime } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { useRetry } from '../../lib/useRetry';
import { PairText } from './PairText';
import { LENGTH_PROBLEM, saveProblem, saveProblemText } from './saveProblem';
import { useDeleteRuleMutation, useDubRulesQuery, useRememberMutation } from './useWording';
import './WordingCard.css';
import './WordingMemoryPage.css';

const SAVED_FORMAT: Intl.DateTimeFormatOptions = { dateStyle: 'medium' };
const deleteButtonId = (ruleId: string) => `delete-wording-${ruleId}`;

interface AddWordingProps {
  onSaved: (messageKey: string) => void;
  onCancel: () => void;
}

function AddWording({ onSaved, onCancel }: Readonly<AddWordingProps>) {
  const { t } = useTranslation();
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
  const viInvalid = zhInvalid || problem?.kind === 'notAllowed';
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
      onSaved(conflict ? 'wording.said.replaced' : 'wording.said.remembered');
    } catch (error) {
      const { kind } = saveProblem(error);
      if (kind === 'length') zhRef.current?.focus();
      if (kind === 'notAllowed') viRef.current?.focus();
    } finally {
      sending.current = false;
    }
  };

  let saveLabel = t('wording.page.save');
  if (save.isPending) saveLabel = t('wording.action.saving');
  else if (conflict) saveLabel = t('wording.action.replace');
  else if (problem?.kind === 'failed') saveLabel = t('wording.action.tryAgain');

  return (
    <form
      className="wording-form"
      aria-label={t('wording.page.add')}
      noValidate
      onSubmit={(event) => void onSubmit(event)}
    >
      <div className="field">
        <label htmlFor={`${baseId}-zh`}>{t('wording.page.zh')}</label>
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
        <label htmlFor={`${baseId}-vi`}>{t('wording.page.vi')}</label>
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
        <p id={hintId} className="field-hint">
          {t('wording.page.hint')}
        </p>
      </div>
      {problem && (
        <p id={problemId} role="alert">
          {saveProblemText(problem, t)}
        </p>
      )}
      <div className="wording-actions">
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary"
          aria-disabled={save.isPending}
          aria-busy={save.isPending}
        >
          {saveLabel}
        </button>
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          aria-disabled={save.isPending}
          onClick={() => {
            if (!sending.current) onCancel();
          }}
        >
          {t('wording.page.cancel')}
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
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    <ul className="wording-rules" aria-label={label}>
      {rules.map((rule) => (
        <li key={rule.id} className="wording-rule">
          <dl>
            <div>
              <dt>{t('wording.page.zh')}</dt>
              <dd lang="zh-Hans">{rule.zh}</dd>
            </div>
            <div>
              <dt>{t('wording.page.vi')}</dt>
              <dd lang="vi">{rule.vi}</dd>
            </div>
            <div>
              <dt>{t('wording.page.saved')}</dt>
              <dd>
                <time dateTime={rule.createdAt}>
                  {formatDateTime(rule.createdAt, locale, SAVED_FORMAT)}
                </time>
              </dd>
            </div>
          </dl>
          <button
            id={deleteButtonId(rule.id)}
            type="button"
            className="cortex-btn cortex-btn--secondary"
            aria-haspopup="dialog"
            onClick={() => onDelete(rule)}
          >
            {t('wording.page.delete')}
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
  const { t } = useTranslation();
  const declinedId = useId();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const addRef = useRef<HTMLButtonElement>(null);
  const rulesQuery = useDubRulesQuery();
  const onRetry = useRetry(rulesQuery, headingRef);
  const remove = useDeleteRuleMutation();
  const [adding, setAdding] = useState(false);
  const [asking, setAsking] = useState<DubRuleResponse>();
  /** The i18n key of what the last action did. */
  const [said, setSaid] = useState('');
  const sending = useRef(false);

  // The form leaves with its buttons, so focus goes back to the one that opened it.
  const formClosed = useRef(false);
  useEffect(() => {
    if (adding || !formClosed.current) return;
    formClosed.current = false;
    addRef.current?.focus();
  }, [adding]);
  const closeForm = (messageKey: string) => {
    formClosed.current = true;
    setAdding(false);
    setSaid(messageKey);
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
      setSaid('wording.said.deleted');
      setDeleted({ nextId: (shown[at + 1] ?? shown[at - 1])?.id });
    } catch {
      // The mutation holds the error, which the alert below reads.
    } finally {
      sending.current = false;
      setAsking(undefined);
    }
  };

  return (
    <PageContainer variant="settings" className="wording-page">
      <PageHeading ref={headingRef} title={t('wording.page.title')} lede={t('wording.page.lede')} />
      <p role="status">{said && t(said)}</p>
      {rulesQuery.isPending && (
        <BusyRegion label={t('wording.page.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      )}
      {!rules && rulesQuery.isError && (
        <StatusBlock
          kind="error"
          message={t('wording.page.loadFailed')}
          action={{ label: t('wording.action.tryAgain'), onClick: onRetry }}
        />
      )}
      {rules && (
        <>
          {adding ? (
            <AddWording onSaved={closeForm} onCancel={() => closeForm('')} />
          ) : (
            <button
              ref={addRef}
              type="button"
              className="cortex-btn cortex-btn--primary"
              onClick={() => {
                setSaid('');
                setAdding(true);
              }}
            >
              {t('wording.page.add')}
            </button>
          )}
          {remove.isError && <p role="alert">{t('wording.page.deleteFailed')}</p>}
          {remembered.length > 0 ? (
            <RuleList
              label={t('wording.page.remembered')}
              rules={remembered}
              onDelete={onAskDelete}
            />
          ) : (
            <p>{t('wording.page.empty')}</p>
          )}
          {declined.length > 0 && (
            <section aria-labelledby={declinedId}>
              <h2 id={declinedId}>{t('wording.page.declined')}</h2>
              <RuleList
                label={t('wording.page.declined')}
                rules={declined}
                onDelete={onAskDelete}
              />
            </section>
          )}
        </>
      )}
      <ConfirmDialog
        open={asking !== undefined}
        title={t('wording.deleteDialog.title')}
        cancelLabel={t('wording.page.cancel')}
        confirmLabel={t('wording.page.delete')}
        busyLabel={t('wording.deleteDialog.busy')}
        busy={remove.isPending}
        danger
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
        <p>{t('wording.deleteDialog.text')}</p>
      </ConfirmDialog>
    </PageContainer>
  );
}
