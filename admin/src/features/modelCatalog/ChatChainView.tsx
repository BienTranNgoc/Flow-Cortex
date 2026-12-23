import { ApiError, type ChatChain, type ChatChainCandidate } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { can } from '../../app/permissions';
import { StatusPill } from '../../app/StatusPill';
import { useMeQuery } from '../auth/useAuth';
import { AdapterPill } from './CatalogPills';
import { useChatChain, useReplaceChatChainMutation } from './useModelCatalog';

/** The server refuses a longer chain. */
const MAX_MODELS = 5;

/** What an admin must know before trusting this model to answer; nothing when it can serve. */
function CandidatePills({ candidate }: Readonly<{ candidate: ChatChainCandidate | undefined }>) {
  const { t } = useTranslation();
  if (!candidate) {
    return <StatusPill tone="warning" label={t('modelCatalog.chatChain.notEligible')} />;
  }
  return (
    <>
      <AdapterPill status={candidate.adapterStatus} />
      {!candidate.active && (
        <StatusPill tone="warning" label={t('modelCatalog.chatChain.inactive')} />
      )}
    </>
  );
}

function ChainEditor({ chain, canUpdate }: Readonly<{ chain: ChatChain; canUpdate: boolean }>) {
  const { t } = useTranslation();
  const baseId = useId();
  const addRef = useRef<HTMLSelectElement>(null);
  const save = useReplaceChatChainMutation();
  const [draft, setDraft] = useState<readonly string[] | null>(null);
  const [picked, setPicked] = useState('');
  const [notice, setNotice] = useState('');
  const models = draft ?? chain.models;
  const dirty = draft !== null && draft.join('\n') !== chain.models.join('\n');
  const full = models.length >= MAX_MODELS;
  const addable = chain.candidates.filter((candidate) => !models.includes(candidate.modelKey));
  const problem = save.error instanceof ApiError ? save.error.problem : undefined;

  const change = (next: readonly string[], message: string) => {
    save.reset();
    setDraft(next);
    setNotice(message);
  };

  const move = (index: number, step: -1 | 1) => {
    const target = index + step;
    if (save.isPending || target < 0 || target >= models.length) return;
    const next = [...models];
    const [model] = next.splice(index, 1);
    next.splice(target, 0, model!);
    change(next, t('modelCatalog.chatChain.moved', { model, position: target + 1 }));
  };

  const remove = (model: string) => {
    if (save.isPending) return;
    change(
      models.filter((other) => other !== model),
      t('modelCatalog.chatChain.removed', { model }),
    );
    addRef.current?.focus();
  };

  const add = () => {
    if (picked === '' || full || save.isPending) return;
    change([...models, picked], t('modelCatalog.chatChain.added', { model: picked }));
    setPicked('');
    addRef.current?.focus();
  };

  const submit = () => {
    if (!dirty || save.isPending) return;
    save.mutate([...models], {
      onSuccess: () => {
        setDraft(null);
        setNotice(t('modelCatalog.chatChain.saved'));
      },
    });
  };

  return (
    <>
      {models.length === 0 ? (
        <p className="model-catalog-note">
          {t('modelCatalog.chatChain.usesDefault')} <code>{chain.defaultModel}</code>
        </p>
      ) : (
        <ol className="model-catalog-chain" aria-label={t('modelCatalog.chatChain.listLabel')}>
          {models.map((model, index) => (
            <li key={model}>
              <span className="model-catalog-descriptor">
                <code className="cortex-admin-table-job-id">{model}</code>
                <CandidatePills
                  candidate={chain.candidates.find((candidate) => candidate.modelKey === model)}
                />
              </span>
              {canUpdate && (
                <span className="cortex-admin-row-actions">
                  <button
                    type="button"
                    className="cortex-admin-btn"
                    aria-disabled={index === 0 || save.isPending}
                    aria-label={t('modelCatalog.chatChain.moveUpLabel', { model })}
                    onClick={() => move(index, -1)}
                  >
                    {t('modelCatalog.chatChain.moveUp')}
                  </button>
                  <button
                    type="button"
                    className="cortex-admin-btn"
                    aria-disabled={index === models.length - 1 || save.isPending}
                    aria-label={t('modelCatalog.chatChain.moveDownLabel', { model })}
                    onClick={() => move(index, 1)}
                  >
                    {t('modelCatalog.chatChain.moveDown')}
                  </button>
                  <button
                    type="button"
                    className="cortex-admin-btn"
                    aria-disabled={save.isPending}
                    aria-label={t('modelCatalog.chatChain.removeLabel', { model })}
                    onClick={() => remove(model)}
                  >
                    {t('modelCatalog.chatChain.remove')}
                  </button>
                </span>
              )}
            </li>
          ))}
        </ol>
      )}
      {!canUpdate && <p className="model-catalog-note">{t('modelCatalog.chatChain.readOnly')}</p>}
      {canUpdate && (
        <>
          <div className="model-catalog-chain-add">
            <div className="cortex-admin-field">
              <label htmlFor={`${baseId}-add`}>{t('modelCatalog.chatChain.addLabel')}</label>
              <select
                id={`${baseId}-add`}
                ref={addRef}
                value={picked}
                aria-describedby={`${baseId}-add-hint`}
                onChange={(event) => setPicked(event.target.value)}
              >
                <option value="">{t('modelCatalog.chatChain.addPlaceholder')}</option>
                {addable.map((candidate) => (
                  <option key={candidate.modelKey} value={candidate.modelKey}>
                    {candidate.modelKey}
                  </option>
                ))}
              </select>
              <small id={`${baseId}-add-hint`} className="model-catalog-hint">
                {t('modelCatalog.chatChain.addHint', { max: MAX_MODELS })}
              </small>
            </div>
            <button
              type="button"
              className="cortex-admin-btn"
              aria-disabled={picked === '' || full || save.isPending}
              onClick={add}
            >
              {t('modelCatalog.chatChain.add')}
            </button>
          </div>
          {save.isError && (
            <p className="cortex-admin-form-error" role="alert">
              {problem?.errors?.models ?? problem?.detail ?? t('modelCatalog.chatChain.saveError')}
            </p>
          )}
          <div className="model-catalog-display-form__actions">
            <button
              type="button"
              className="cortex-admin-btn cortex-admin-btn--primary"
              aria-disabled={!dirty || save.isPending}
              onClick={submit}
            >
              {save.isPending
                ? t('modelCatalog.chatChain.saving')
                : t('modelCatalog.chatChain.save')}
            </button>
            {dirty && !save.isPending && (
              <button
                type="button"
                className="cortex-admin-btn"
                onClick={() => {
                  save.reset();
                  setDraft(null);
                  setNotice(t('modelCatalog.chatChain.discarded'));
                }}
              >
                {t('modelCatalog.chatChain.discard')}
              </button>
            )}
            <output className="model-catalog-note">{notice}</output>
          </div>
        </>
      )}
    </>
  );
}

/** The models the member chat asks, in order, with the choice of which and in what order. */
export function ChatChainView() {
  const { t } = useTranslation();
  const canUpdate = can(useMeQuery().data, 'ai.model.update');
  const query = useChatChain();

  return (
    <section className="model-catalog-tab" aria-label={t('modelCatalog.tabs.chatChain')}>
      <p className="model-catalog-note">{t('modelCatalog.chatChain.intro')}</p>
      {query.isError && !query.data && (
        <div className="cortex-admin-error">
          <p role="alert">{t('modelCatalog.loadError')}</p>
          <button type="button" className="cortex-admin-btn" onClick={() => query.refetch()}>
            {t('modelCatalog.retry')}
          </button>
        </div>
      )}
      {query.isPending && (
        <output className="cortex-admin-loading">{t('modelCatalog.loading')}</output>
      )}
      {query.data && <ChainEditor chain={query.data} canUpdate={canUpdate} />}
    </section>
  );
}
