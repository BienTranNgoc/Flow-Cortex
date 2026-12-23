import { authHeaders, connectSlack, unwrap } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ConnectorDialog } from './ConnectorDialog';
import { refreshConnectors, refusalMessage } from './connectorActions';
import { DisconnectConfirm } from './DisconnectConfirm';
import type { ConnectorCard } from './integrationsView';
import { UsageSwitch } from './UsageSwitch';

interface SlackConnectionDialogProps {
  readonly open: boolean;
  readonly card: ConnectorCard | undefined;
  readonly usagePending: boolean;
  readonly onUsage: (next: boolean) => void;
  readonly onClose: () => void;
}

/** The webhook form while Slack is not connected; the connection's name, switch and disconnect once it is. */
export function SlackConnectionDialog({
  open,
  card,
  usagePending,
  onUsage,
  onClose,
}: Readonly<SlackConnectionDialogProps>) {
  const { t } = useTranslation();
  const connected = card?.state === 'connected';
  const turnedOff = card?.state === 'turned_off';
  const wasConnected = useRef(false);

  // A connection that goes away while the dialog is open closes it, as the Telegram dialog does.
  useEffect(() => {
    if (!open) {
      wasConnected.current = false;
    } else if (connected) {
      wasConnected.current = true;
    } else if (wasConnected.current || turnedOff) {
      onClose();
    }
  }, [open, connected, turnedOff, onClose]);

  return (
    <ConnectorDialog open={open} title={t('integrations.slack.title')} onClose={onClose}>
      {card &&
        (connected ? (
          <>
            <dl className="integrations-facts">
              <dt>{t('integrations.slack.account')}</dt>
              <dd>{card.account}</dd>
            </dl>
            <UsageSwitch
              provider="slack"
              label={card.label}
              checked={card.usageEnabled}
              pending={usagePending}
              onChange={onUsage}
            />
            <p className="integrations-hint">{t('integrations.usage.hint')}</p>
            <p className="integrations-hint">{t('integrations.slack.untested')}</p>
            <p className="integrations-hint">{t('integrations.slack.replaceHint')}</p>
            <DisconnectConfirm
              provider="slack"
              label={card.label}
              account={card.account}
              onDone={onClose}
            />
          </>
        ) : (
          <WebhookForm card={card} onClose={onClose} />
        ))}
    </ConnectorDialog>
  );
}

function WebhookForm({
  card,
  onClose,
}: Readonly<{ card: ConnectorCard; onClose: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const id = useId();
  const [webhookUrl, setWebhookUrl] = useState('');
  const [name, setName] = useState('');
  const [error, setError] = useState<string | null>(null);
  const connect = useMutation({
    mutationFn: (body: { webhookUrl: string; label: string }) =>
      unwrap(connectSlack(body, authHeaders())),
    onSuccess: () => refreshConnectors(queryClient),
    onError: (failure) => setError(refusalMessage(failure, t('integrations.slack.connectFailed'))),
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    const typed = webhookUrl.trim();
    // The address is a secret, held only until the request leaves.
    setWebhookUrl('');
    if (typed === '') return;
    setError(null);
    connect.mutate({ webhookUrl: typed, label: name.trim() });
  }

  return (
    <>
      <form className="integrations-form" onSubmit={submit}>
        <label htmlFor={`${id}-url`}>{t('integrations.slack.webhookLabel')}</label>
        <input
          id={`${id}-url`}
          type="password"
          autoComplete="off"
          value={webhookUrl}
          aria-describedby={`${id}-url-hint`}
          aria-invalid={error ? true : undefined}
          onChange={(event) => setWebhookUrl(event.target.value)}
        />
        <p id={`${id}-url-hint`} className="integrations-hint">
          {t('integrations.slack.webhookHint')}
        </p>
        <label htmlFor={`${id}-name`}>{t('integrations.slack.nameLabel')}</label>
        <input
          id={`${id}-name`}
          maxLength={80}
          autoComplete="off"
          value={name}
          aria-describedby={`${id}-name-hint`}
          onChange={(event) => setName(event.target.value)}
        />
        <p id={`${id}-name-hint`} className="integrations-hint">
          {t('integrations.slack.nameHint')}
        </p>
        {error && <p role="alert">{error}</p>}
        <div className="integrations-actions">
          <button type="submit" className="integrations-primary" disabled={connect.isPending}>
            {connect.isPending ? t('integrations.slack.connecting') : t('integrations.slack.connect')}
          </button>
        </div>
      </form>
      {card.hasConnection && (
        <DisconnectConfirm provider="slack" label={card.label} account={card.account} onDone={onClose} />
      )}
    </>
  );
}
