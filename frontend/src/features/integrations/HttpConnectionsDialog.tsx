import { authHeaders, saveHttpConnector, unwrap } from '@flow-cortex/api-client';
import type { Summary } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ConnectorDialog } from './ConnectorDialog';
import { disconnectProvider, refreshConnectors, refusalMessage } from './connectorActions';
import {
  httpSaveBody,
  needsReplaceConfirm,
  type HttpAuthType,
  type HttpForm,
} from './integrationsView';
import { useHttpConnections } from './useConnectorReads';

interface HttpConnectionsDialogProps {
  readonly open: boolean;
  readonly onClose: () => void;
}

const EMPTY_FORM: HttpForm = {
  key: '',
  label: '',
  baseUrl: '',
  authType: 'bearer',
  headerName: '',
  paramName: '',
  token: '',
};

const AUTH_TYPES: readonly HttpAuthType[] = ['bearer', 'header', 'query'];

/** The member's Custom API connections: the saved list with delete, and a form to add or replace one. */
export function HttpConnectionsDialog({ open, onClose }: Readonly<HttpConnectionsDialogProps>) {
  const { t } = useTranslation();
  return (
    <ConnectorDialog open={open} title={t('integrations.http.title')} onClose={onClose}>
      <HttpBody />
    </ConnectorDialog>
  );
}

function HttpBody() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const ids = useId();
  const list = useHttpConnections(true);
  const [form, setForm] = useState<HttpForm>(EMPTY_FORM);
  const [confirmingReplace, setConfirmingReplace] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [savedKey, setSavedKey] = useState<string | null>(null);
  const connections = list.data ?? [];
  const existing = connections.find(
    (connection) => connection.key?.trim().toLowerCase() === form.key.trim().toLowerCase(),
  );

  const save = useMutation({
    mutationFn: (body: HttpForm) => unwrap(saveHttpConnector(httpSaveBody(body), authHeaders())),
    onSuccess: async (saved) => {
      setSavedKey(saved.key ?? form.key.trim());
      setForm(EMPTY_FORM);
      setConfirmingReplace(false);
      await refreshConnectors(queryClient);
    },
    onError: (failure) => {
      // Every field stays for another try except the token, which is never kept after a send.
      setForm((current) => ({ ...current, token: '' }));
      setConfirmingReplace(false);
      setError(refusalMessage(failure, t('integrations.http.saveFailed')));
    },
  });

  const patch = (change: Partial<HttpForm>) => {
    setSavedKey(null);
    setForm((current) => ({ ...current, ...change }));
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (
      !confirmingReplace &&
      needsReplaceConfirm(
        form.key,
        connections.flatMap((connection) => (connection.key ? [connection.key] : [])),
      )
    ) {
      setConfirmingReplace(true);
      return;
    }
    save.mutate(form);
  }

  return (
    <>
      <h3>{t('integrations.http.listLabel')}</h3>
      {list.isPending && <p role="status">{t('integrations.http.listLoading')}</p>}
      {list.isError && <p role="alert">{t('integrations.http.listFailed')}</p>}
      {list.data && connections.length === 0 && (
        <p className="integrations-hint">{t('integrations.http.empty')}</p>
      )}
      {connections.length > 0 && (
        <ul className="integrations-list" aria-label={t('integrations.http.listLabel')}>
          {connections.map((connection) => (
            <HttpRow key={connection.key} connection={connection} />
          ))}
        </ul>
      )}
      {savedKey && <p role="status">{t('integrations.http.saved', { key: savedKey })}</p>}

      <h3>{t('integrations.http.formTitle')}</h3>
      <form className="integrations-form" onSubmit={submit}>
        <label htmlFor={`${ids}-key`}>{t('integrations.http.key')}</label>
        <input
          id={`${ids}-key`}
          required
          maxLength={100}
          autoComplete="off"
          value={form.key}
          aria-describedby={`${ids}-key-hint`}
          onChange={(event) => patch({ key: event.target.value })}
        />
        <p id={`${ids}-key-hint`} className="integrations-hint">
          {t('integrations.http.keyHint')}
        </p>
        <label htmlFor={`${ids}-label`}>{t('integrations.http.label')}</label>
        <input
          id={`${ids}-label`}
          maxLength={100}
          autoComplete="off"
          value={form.label}
          onChange={(event) => patch({ label: event.target.value })}
        />
        <label htmlFor={`${ids}-url`}>{t('integrations.http.baseUrl')}</label>
        <input
          id={`${ids}-url`}
          type="url"
          required
          maxLength={2048}
          autoComplete="off"
          value={form.baseUrl}
          aria-describedby={`${ids}-url-hint`}
          onChange={(event) => patch({ baseUrl: event.target.value })}
        />
        <p id={`${ids}-url-hint`} className="integrations-hint">
          {t('integrations.http.baseUrlHint')}
        </p>
        <label htmlFor={`${ids}-auth`}>{t('integrations.http.auth')}</label>
        <select
          id={`${ids}-auth`}
          value={form.authType}
          onChange={(event) => patch({ authType: event.target.value as HttpAuthType })}
        >
          {AUTH_TYPES.map((type) => (
            <option key={type} value={type}>
              {t(`integrations.http.authType.${type}`)}
            </option>
          ))}
        </select>
        {form.authType === 'header' && (
          <>
            <label htmlFor={`${ids}-header`}>{t('integrations.http.headerName')}</label>
            <input
              id={`${ids}-header`}
              required
              maxLength={100}
              autoComplete="off"
              value={form.headerName}
              onChange={(event) => patch({ headerName: event.target.value })}
            />
          </>
        )}
        {form.authType === 'query' && (
          <>
            <label htmlFor={`${ids}-param`}>{t('integrations.http.paramName')}</label>
            <input
              id={`${ids}-param`}
              required
              maxLength={100}
              autoComplete="off"
              value={form.paramName}
              onChange={(event) => patch({ paramName: event.target.value })}
            />
          </>
        )}
        <label htmlFor={`${ids}-token`}>{t('integrations.http.token')}</label>
        <input
          id={`${ids}-token`}
          type="password"
          required
          maxLength={4096}
          autoComplete="off"
          value={form.token}
          onChange={(event) => patch({ token: event.target.value })}
        />

        {confirmingReplace && (
          <div className="integrations-confirm" role="group" aria-label={t('integrations.http.replaceTitle', { key: form.key.trim() })}>
            <p>{t('integrations.http.replace', { key: form.key.trim() })}</p>
            {existing?.extraHeaderNames && existing.extraHeaderNames.length > 0 && (
              <p>
                {t('integrations.http.replaceHeaders', {
                  key: form.key.trim(),
                  headers: existing.extraHeaderNames.join(', '),
                })}
              </p>
            )}
            <div className="integrations-actions">
              <button type="button" onClick={() => setConfirmingReplace(false)}>
                {t('integrations.http.replaceKeep')}
              </button>
              <button type="submit" className="integrations-danger" disabled={save.isPending}>
                {t('integrations.http.replaceYes')}
              </button>
            </div>
          </div>
        )}
        {error && <p role="alert">{error}</p>}
        {!confirmingReplace && (
          <div className="integrations-actions">
            <button type="submit" className="integrations-primary" disabled={save.isPending}>
              {save.isPending ? t('integrations.http.saving') : t('integrations.http.save')}
            </button>
          </div>
        )}
      </form>
    </>
  );
}

function HttpRow({ connection }: Readonly<{ connection: Summary }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = connection.key ?? '';

  async function remove() {
    setBusy(true);
    setError(null);
    try {
      await disconnectProvider(queryClient, key);
    } catch (failure) {
      setError(refusalMessage(failure, t('integrations.http.deleteFailed')));
      setBusy(false);
    }
  }

  return (
    <li className="integrations-list__row">
      <div className="integrations-list__main">
        <strong>{connection.label || key}</strong>
        <span className="integrations-hint">
          {key} · {t(`integrations.http.authType.${connection.authType ?? 'bearer'}`)} ·{' '}
          {connection.baseUrl}
        </span>
      </div>
      {asking ? (
        <div className="integrations-confirm" role="group" aria-label={key}>
          <p>{t('integrations.http.deleteConfirm', { key })}</p>
          {error && <p role="alert">{error}</p>}
          <div className="integrations-actions">
            <button type="button" disabled={busy} onClick={() => setAsking(false)}>
              {t('integrations.http.deleteKeep')}
            </button>
            <button
              type="button"
              className="integrations-danger"
              disabled={busy}
              aria-busy={busy}
              onClick={() => void remove()}
            >
              {busy ? t('integrations.http.deleting') : t('integrations.http.deleteYes')}
            </button>
          </div>
        </div>
      ) : (
        <button type="button" className="integrations-danger" onClick={() => setAsking(true)}>
          {t('integrations.http.delete')}
        </button>
      )}
    </li>
  );
}
