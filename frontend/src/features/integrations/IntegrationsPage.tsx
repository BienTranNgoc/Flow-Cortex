import { authHeaders, googleAuthorize, unwrap } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useLocation, useNavigate } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { problemDetailOf } from '../../lib/problemMessage';
import { LIST_KEY } from './connectorActions';
import { ConnectorLogo } from './ConnectorLogo';
import { DisconnectConfirm } from './DisconnectConfirm';
import { GoogleConnectionDialog } from './GoogleConnectionDialog';
import { HttpConnectionsDialog } from './HttpConnectionsDialog';
import {
  directoryCards,
  filterCards,
  googleLanding,
  type CardFilter,
  type CardState,
  type ConnectorCard,
} from './integrationsView';
import { SlackConnectionDialog } from './SlackConnectionDialog';
import { TelegramConnectionDialog } from './TelegramConnectionDialog';
import { useConnectorDirectory, useConnectorList } from './useConnectorReads';
import { useConnectorUsage } from './useConnectorUsage';
import { UsageSwitch } from './UsageSwitch';
import './IntegrationsPage.css';

const FILTERS: readonly CardFilter[] = ['all', 'connected', 'not_connected'];
const FILTER_KEYS: Readonly<Record<CardFilter, string>> = {
  all: 'integrations.filters.all',
  connected: 'integrations.filters.connected',
  not_connected: 'integrations.filters.notConnected',
};
const STATE_KEYS: Readonly<Record<CardState, string>> = {
  connected: 'integrations.state.connected',
  needs_reconnect: 'integrations.state.needsReconnect',
  not_connected: 'integrations.state.notConnected',
  turned_off: 'integrations.state.turnedOff',
  coming_soon: 'integrations.state.comingSoon',
};

/** Connectors the member can connect and manage: Google, Telegram, Slack and Custom API, with the rest as coming soon. */
export function IntegrationsPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const location = useLocation();
  const queryClient = useQueryClient();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const directory = useConnectorDirectory();
  const connections = useConnectorList();
  const usage = useConnectorUsage();
  const [landing] = useState(() => googleLanding(location.search));
  const [filter, setFilter] = useState<CardFilter>('all');
  const [query, setQuery] = useState('');
  const [openKey, setOpenKey] = useState<string | null>(null);
  const [connectingKey, setConnectingKey] = useState<string | null>(null);
  const [connectError, setConnectError] = useState<string | null>(null);

  useEffect(() => {
    if (!landing) return;
    // The result is read once; clearing the address keeps a reload from showing it again.
    navigate('/integrations', { replace: true });
    void queryClient.invalidateQueries({ queryKey: LIST_KEY });
  }, [landing, navigate, queryClient]);

  const authorize = useMutation({
    mutationFn: () => unwrap(googleAuthorize(authHeaders())),
    onSuccess: (response) => {
      if (response.authorizationUrl) {
        window.location.assign(response.authorizationUrl);
        return;
      }
      setConnectingKey(null);
      setConnectError(t('integrations.connectFailed'));
    },
    onError: (error) => {
      setConnectingKey(null);
      setConnectError(problemDetailOf(error) ?? t('integrations.connectFailed'));
    },
  });

  const cards = useMemo(
    () => directoryCards(directory.data ?? [], connections.data ?? []),
    [directory.data, connections.data],
  );
  const visible = useMemo(() => filterCards(cards, filter, query), [cards, filter, query]);

  const closeDialog = useCallback(() => setOpenKey(null), []);
  const dialogWasOpen = useRef(false);
  useEffect(() => {
    if (openKey !== null) {
      dialogWasOpen.current = true;
      return;
    }
    if (!dialogWasOpen.current) return;
    dialogWasOpen.current = false;
    // The dialog hands focus back to its button; when that button is gone, the heading takes it.
    if (document.activeElement === null || document.activeElement === document.body) {
      headingRef.current?.focus();
    }
  }, [openKey]);

  function connect(card: ConnectorCard) {
    setConnectError(null);
    if (card.key === 'google') {
      setConnectingKey('google');
      authorize.mutate();
      return;
    }
    setOpenKey(card.key);
  }

  const cardOf = (key: string) => cards.find((card) => card.key === key);
  const loading = directory.isPending || connections.isPending;
  const outcome = landing ? t(landing.messageKey) : null;
  const searchTerm = query.trim();
  const emptyResults = searchTerm
    ? {
        message: t('integrations.noMatch.message', { query: searchTerm }),
        action: { label: t('integrations.noMatch.clear'), onClick: () => setQuery('') },
      }
    : {
        message: t('integrations.filterEmpty.message'),
        action: { label: t('integrations.filterEmpty.seeAll'), onClick: () => setFilter('all') },
      };

  return (
    <div className="integrations">
      <PageHeading ref={headingRef} title={t('integrations.title')} lede={t('integrations.subtitle')} />
      {outcome && (
        <output
          className={`integrations-outcome integrations-outcome--${landing?.kind ?? 'neutral'}`}
        >
          {outcome}
        </output>
      )}
      {connectError && <p role="alert">{connectError}</p>}
      {usage.failure && <p role="alert">{usage.failure}</p>}

      {directory.isError && (
        <StatusBlock
          kind="error"
          message={t('integrations.load.directoryError')}
          action={{ label: t('integrations.load.retry'), onClick: () => void directory.refetch() }}
        />
      )}
      {!directory.isError && connections.isError && (
        <StatusBlock
          kind="error"
          message={t('integrations.load.connectionsError')}
          action={{ label: t('integrations.load.retry'), onClick: () => void connections.refetch() }}
        />
      )}

      {loading && !directory.isError && !connections.isError && (
        <BusyRegion label={t('integrations.title')} className="integrations-grid">
          <Skeleton shape="card" count={3} />
        </BusyRegion>
      )}

      {directory.data && connections.data && cards.length === 0 && (
        <StatusBlock kind="empty" message={t('integrations.empty.catalogue')} />
      )}

      {directory.data && connections.data && cards.length > 0 && (
        <>
          <div className="integrations-toolbar">
            <label className="integrations-search">
              <MagnifyingGlass size={18} aria-hidden="true" />
              <input
                type="search"
                value={query}
                placeholder={t('integrations.search.placeholder')}
                aria-label={t('integrations.search.label')}
                onChange={(event) => setQuery(event.target.value)}
              />
            </label>
            <fieldset className="integrations-chips">
              <legend className="visually-hidden">{t('integrations.filters.label')}</legend>
              {FILTERS.map((value) => (
                <button
                  key={value}
                  type="button"
                  aria-pressed={filter === value}
                  className={`integrations-chip${filter === value ? ' is-pressed' : ''}`}
                  onClick={() => setFilter(value)}
                >
                  {t(FILTER_KEYS[value])}
                  <span className="integrations-chip__count">
                    ({filterCards(cards, value, query).length})
                  </span>
                </button>
              ))}
            </fieldset>
          </div>

          {visible.length === 0 ? (
            <StatusBlock kind="empty" {...emptyResults} />
          ) : (
            <ul className="integrations-grid">
              {visible.map((card) => (
                <li key={card.key} data-card={card.key}>
                  <IntegrationCard
                    card={card}
                    connecting={connectingKey === card.key}
                    anyConnecting={connectingKey !== null}
                    usagePending={usage.isPending(card.key)}
                    onUsage={(next) => usage.setUsage(card.key, next)}
                    onConnect={() => connect(card)}
                    onManage={() => setOpenKey(card.key)}
                  />
                </li>
              ))}
            </ul>
          )}
        </>
      )}

      <GoogleConnectionDialog
        open={openKey === 'google'}
        card={cardOf('google')}
        usagePending={usage.isPending('google')}
        onUsage={(next) => usage.setUsage('google', next)}
        onClose={closeDialog}
      />
      <TelegramConnectionDialog
        open={openKey === 'telegram'}
        card={cardOf('telegram')}
        usagePending={usage.isPending('telegram')}
        onUsage={(next) => usage.setUsage('telegram', next)}
        onClose={closeDialog}
      />
      <SlackConnectionDialog
        open={openKey === 'slack'}
        card={cardOf('slack')}
        usagePending={usage.isPending('slack')}
        onUsage={(next) => usage.setUsage('slack', next)}
        onClose={closeDialog}
      />
      <HttpConnectionsDialog open={openKey === 'http'} onClose={closeDialog} />
    </div>
  );
}

interface IntegrationCardProps {
  readonly card: ConnectorCard;
  readonly connecting: boolean;
  /** True while any Connect is starting, so a second one cannot begin. */
  readonly anyConnecting: boolean;
  readonly usagePending: boolean;
  readonly onUsage: (next: boolean) => void;
  readonly onConnect: () => void;
  readonly onManage: () => void;
}

function IntegrationCard({
  card,
  connecting,
  anyConnecting,
  usagePending,
  onUsage,
  onConnect,
  onManage,
}: Readonly<IntegrationCardProps>) {
  const { t } = useTranslation();
  const descriptionId = `integrations-${card.key}-description`;
  const stateId = `integrations-${card.key}-state`;

  return (
    <article
      className={`integrations-card integrations-card--${card.state}`}
      aria-labelledby={`integrations-${card.key}-name`}
      aria-describedby={card.interactive ? undefined : stateId}
    >
      <div className="integrations-card__head">
        <ConnectorLogo connector={card.key} label={card.label} />
        <div className="integrations-card__title">
          <h2 id={`integrations-${card.key}-name`}>{card.label}</h2>
          <span id={stateId} className={`integrations-badge integrations-badge--${card.state}`}>
            {t(STATE_KEYS[card.state])}
          </span>
        </div>
      </div>
      <p id={descriptionId} className="integrations-card__text">
        {t(`integrations.cards.${card.key}.description`, { defaultValue: '' })}
      </p>
      {card.account && <p className="integrations-card__account">{card.account}</p>}
      {card.key === 'http' && card.count > 0 && (
        <p className="integrations-card__account">{t('integrations.count', { count: card.count })}</p>
      )}

      {card.state === 'turned_off' && !card.hasConnection && (
        <p className="integrations-card__note">
          {t('integrations.turnedOffHint', 'Liên hệ quản trị viên để kích hoạt kết nối này.')}
        </p>
      )}

      {card.state === 'turned_off' && card.hasConnection && (
        <div className="integrations-actions">
          <DisconnectConfirm
            provider={card.key}
            label={card.label}
            account={card.account}
            onDone={() => undefined}
          />
        </div>
      )}

      {card.state === 'connected' && card.key !== 'http' && (
        <UsageSwitch
          provider={card.key}
          label={card.label}
          checked={card.usageEnabled}
          pending={usagePending}
          onChange={onUsage}
        />
      )}

      {card.interactive && card.state !== 'turned_off' && (
        <div className="integrations-actions">
          {card.state === 'needs_reconnect' && (
            <button
              type="button"
              className="integrations-primary"
              disabled={anyConnecting}
              aria-describedby={descriptionId}
              onClick={onConnect}
            >
              {connecting ? t('integrations.actions.connecting') : t('integrations.actions.reconnect')}
            </button>
          )}
          {card.state === 'not_connected' && (
            <button
              type="button"
              className="integrations-primary"
              disabled={anyConnecting}
              aria-describedby={descriptionId}
              onClick={onConnect}
            >
              {connecting ? t('integrations.actions.connecting') : t('integrations.actions.connect')}
            </button>
          )}
          {(card.state === 'connected' || card.state === 'needs_reconnect') && (
            <button type="button" aria-describedby={descriptionId} onClick={onManage}>
              {card.state === 'connected'
                ? t('integrations.actions.manage')
                : t('integrations.actions.details')}
            </button>
          )}
        </div>
      )}
    </article>
  );
}
