import {
  authHeaders,
  connectTelegram,
  refreshTelegramChats,
  setTelegramDefaultChat,
  unwrap,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ConnectorDialog } from './ConnectorDialog';
import { refreshConnectors, refusalMessage, TELEGRAM_KEY } from './connectorActions';
import { DisconnectConfirm } from './DisconnectConfirm';
import type { ConnectorCard } from './integrationsView';
import { parseChatId } from './integrationsView';
import { useTelegramConnection } from './useConnectorReads';
import { UsageSwitch } from './UsageSwitch';

interface TelegramConnectionDialogProps {
  readonly open: boolean;
  readonly card: ConnectorCard | undefined;
  readonly usagePending: boolean;
  readonly onUsage: (next: boolean) => void;
  readonly onClose: () => void;
}

/** The token form while no live bot is connected; the bot, its chats and the usage switch once it is. */
export function TelegramConnectionDialog({
  open,
  card,
  usagePending,
  onUsage,
  onClose,
}: Readonly<TelegramConnectionDialogProps>) {
  const { t } = useTranslation();
  const connected = card?.state === 'connected';
  const turnedOff = card?.state === 'turned_off';
  const wasConnected = useRef(false);

  // A bot that was connected while the dialog was open and is gone now, or a provider turned off, closes the
  // dialog instead of dropping the member into the token form.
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
    <ConnectorDialog open={open} title={t('integrations.telegram.title')} onClose={onClose}>
      {card &&
        (connected ? (
          <ConnectedBot card={card} usagePending={usagePending} onUsage={onUsage} onClose={onClose} />
        ) : (
          <TokenForm card={card} onClose={onClose} />
        ))}
    </ConnectorDialog>
  );
}

function TokenForm({
  card,
  onClose,
}: Readonly<{ card: ConnectorCard; onClose: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const tokenId = useId();
  const hintId = useId();
  const [token, setToken] = useState('');
  const [error, setError] = useState<string | null>(null);
  const connect = useMutation({
    mutationFn: (botToken: string) => unwrap(connectTelegram({ botToken }, authHeaders())),
    onSuccess: () => refreshConnectors(queryClient),
    onError: (failure) => setError(refusalMessage(failure, t('integrations.telegram.connectFailed'))),
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    const typed = token.trim();
    // The token is held only until the request leaves; the field is empty whatever the answer.
    setToken('');
    if (typed === '') return;
    setError(null);
    connect.mutate(typed);
  }

  return (
    <>
      <form className="integrations-form" onSubmit={submit}>
        <label htmlFor={tokenId}>{t('integrations.telegram.tokenLabel')}</label>
        <input
          id={tokenId}
          type="password"
          autoComplete="off"
          value={token}
          aria-describedby={hintId}
          aria-invalid={error ? true : undefined}
          onChange={(event) => setToken(event.target.value)}
        />
        <p id={hintId} className="integrations-hint">
          {t('integrations.telegram.tokenHint')}
        </p>
        {error && <p role="alert">{error}</p>}
        <div className="integrations-actions">
          <button type="submit" className="integrations-primary" disabled={connect.isPending}>
            {connect.isPending
              ? t('integrations.telegram.connecting')
              : t('integrations.telegram.connect')}
          </button>
        </div>
      </form>
      {card.hasConnection && (
        <DisconnectConfirm provider="telegram" label={card.label} account={card.account} onDone={onClose} />
      )}
    </>
  );
}

function ConnectedBot({
  card,
  usagePending,
  onUsage,
  onClose,
}: Readonly<{
  card: ConnectorCard;
  usagePending: boolean;
  onUsage: (next: boolean) => void;
  onClose: () => void;
}>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const defaultId = useId();
  const chatIdId = useId();
  const chatTitleId = useId();
  const read = useTelegramConnection(true);
  const [chatId, setChatId] = useState('');
  const [chatTitle, setChatTitle] = useState('');
  const [failure, setFailure] = useState<string | null>(null);
  const reload = () => queryClient.invalidateQueries({ queryKey: TELEGRAM_KEY });

  const refresh = useMutation({
    mutationFn: () => unwrap(refreshTelegramChats(undefined, authHeaders())),
    onSuccess: reload,
    onError: (error) => setFailure(refusalMessage(error, t('integrations.telegram.refreshFailed'))),
  });
  const addChat = useMutation({
    mutationFn: (body: { chatId: number; title: string }) =>
      unwrap(refreshTelegramChats(body, authHeaders())),
    onSuccess: async () => {
      setChatId('');
      setChatTitle('');
      await reload();
    },
    onError: (error) => setFailure(refusalMessage(error, t('integrations.telegram.addFailed'))),
  });
  const setDefault = useMutation({
    mutationFn: (id: number) => unwrap(setTelegramDefaultChat({ chatId: id }, authHeaders())),
    onSuccess: reload,
    onError: (error) => setFailure(refusalMessage(error, t('integrations.telegram.defaultFailed'))),
  });

  const usageOff = !card.usageEnabled;
  const parsedId = parseChatId(chatId);
  const busy = refresh.isPending || addChat.isPending;
  const chats = read.data?.chats ?? [];

  function submitChat(event: FormEvent) {
    event.preventDefault();
    if (parsedId === null) {
      setFailure(t('integrations.telegram.chatIdInvalid'));
      return;
    }
    setFailure(null);
    addChat.mutate({ chatId: parsedId, title: chatTitle.trim() });
  }

  return (
    <>
      <dl className="integrations-facts">
        <dt>{t('integrations.telegram.account')}</dt>
        <dd>{read.data?.botUsername ?? card.account}</dd>
      </dl>
      <UsageSwitch
        provider="telegram"
        label={card.label}
        checked={card.usageEnabled}
        pending={usagePending}
        onChange={onUsage}
      />
      <p className="integrations-hint">{t('integrations.usage.hint')}</p>

      <h3>{t('integrations.telegram.chats')}</h3>
      {read.isPending && <p role="status">{t('integrations.telegram.loading')}</p>}
      {read.isError && (
        <p role="alert">{refusalMessage(read.error, t('integrations.telegram.readFailed'))}</p>
      )}
      {read.data && (
        <>
          {chats.length === 0 ? (
            <p className="integrations-hint">{t('integrations.telegram.noChats')}</p>
          ) : (
            <div className="integrations-form">
              <label htmlFor={defaultId}>{t('integrations.telegram.defaultChat')}</label>
              <select
                id={defaultId}
                value={read.data.defaultChatId ?? ''}
                disabled={setDefault.isPending}
                onChange={(event) => {
                  setFailure(null);
                  setDefault.mutate(Number(event.target.value));
                }}
              >
                {read.data.defaultChatId == null && (
                  <option value="" disabled>
                    {t('integrations.telegram.defaultChatNone')}
                  </option>
                )}
                {chats.map((chat) => (
                  <option key={chat.id} value={chat.id}>
                    {chat.title ?? chat.id}
                  </option>
                ))}
              </select>
            </div>
          )}
          {read.data.state === 'awaiting_chat' && (
            <p className="integrations-hint">{t('integrations.telegram.defaultChatHint')}</p>
          )}
        </>
      )}

      <div className="integrations-actions">
        <button type="button" disabled={usageOff || busy} onClick={() => {
          setFailure(null);
          refresh.mutate();
        }}>
          {refresh.isPending
            ? t('integrations.telegram.refreshing')
            : t('integrations.telegram.refresh')}
        </button>
      </div>

      <form className="integrations-form" onSubmit={submitChat}>
        <label htmlFor={chatIdId}>{t('integrations.telegram.chatId')}</label>
        <input
          id={chatIdId}
          inputMode="numeric"
          autoComplete="off"
          value={chatId}
          disabled={usageOff}
          onChange={(event) => setChatId(event.target.value)}
        />
        <label htmlFor={chatTitleId}>{t('integrations.telegram.chatTitle')}</label>
        <input
          id={chatTitleId}
          maxLength={255}
          autoComplete="off"
          value={chatTitle}
          disabled={usageOff}
          onChange={(event) => setChatTitle(event.target.value)}
        />
        {usageOff && <p className="integrations-hint">{t('integrations.telegram.needsUsage')}</p>}
        <div className="integrations-actions">
          <button type="submit" disabled={usageOff || busy || chatId.trim() === ''}>
            {addChat.isPending ? t('integrations.telegram.adding') : t('integrations.telegram.addChat')}
          </button>
        </div>
      </form>

      {failure && <p role="alert">{failure}</p>}
      <DisconnectConfirm provider="telegram" label={card.label} account={card.account} onDone={onClose} />
    </>
  );
}
