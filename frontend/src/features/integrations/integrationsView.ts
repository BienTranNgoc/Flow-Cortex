import type {
  ConnectorDirectoryEntry,
  ConnectorListItem,
  SaveRequest,
} from '@flow-cortex/api-client';

export type CardState =
  | 'connected'
  | 'needs_reconnect'
  | 'not_connected'
  | 'turned_off'
  | 'coming_soon';

export type CardFilter = 'all' | 'connected' | 'not_connected';

export interface ConnectorCard {
  readonly key: string;
  readonly label: string;
  readonly state: CardState;
  /** Google email, Telegram bot username, the member's name for a Slack webhook; null for Custom API, coming soon and an unconnected card. */
  readonly account: string | null;
  /** How many of the member's connections belong to this card. */
  readonly count: number;
  readonly hasConnection: boolean;
  /** False only for a coming-soon card, which offers no action. */
  readonly interactive: boolean;
  /** The provider connection's usage switch; on while there is none. */
  readonly usageEnabled: boolean;
}

const HTTP_KEY = 'http';

function connectionsOf(
  key: string,
  connections: readonly ConnectorListItem[],
): readonly ConnectorListItem[] {
  return key === HTTP_KEY
    ? connections.filter((connection) => connection.kind === HTTP_KEY)
    : connections.filter((connection) => connection.kind === key && connection.provider === key);
}

function stateOf(
  entryState: string | undefined,
  own: readonly ConnectorListItem[],
): CardState {
  if (entryState === 'coming_soon') return 'coming_soon';
  if (entryState === 'turned_off') return 'turned_off';
  if (own.length === 0) return 'not_connected';
  return own.some((connection) => connection.state === 'connected') ? 'connected' : 'needs_reconnect';
}

/**
 * One card per catalogue entry, in catalogue order. Precedence: coming soon, turned off, then the
 * member's own connections (Custom API reads connected when it has at least one).
 */
export function directoryCards(
  directory: readonly ConnectorDirectoryEntry[],
  connections: readonly ConnectorListItem[],
): ConnectorCard[] {
  return directory.flatMap((entry): ConnectorCard[] => {
    if (!entry.key) return [];
    const comingSoon = entry.state === 'coming_soon';
    const own = comingSoon ? [] : connectionsOf(entry.key, connections);
    const first = own[0];
    return [
      {
        key: entry.key,
        label: entry.label ?? entry.key,
        state: stateOf(entry.state, own),
        account: entry.key === HTTP_KEY ? null : (first?.account ?? null),
        count: own.length,
        hasConnection: own.length > 0,
        interactive: !comingSoon,
        usageEnabled: first?.usageEnabled ?? true,
      },
    ];
  });
}

/** Lower case, without diacritics, with `đ` read as `d`. */
export function normalizeForSearch(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replaceAll('đ', 'd')
    .trim();
}

function matchesFilter(card: ConnectorCard, filter: CardFilter): boolean {
  switch (filter) {
    case 'connected':
      return (
        card.state === 'connected' ||
        card.state === 'needs_reconnect' ||
        (card.state === 'turned_off' && card.hasConnection)
      );
    case 'not_connected':
      return card.state === 'not_connected';
    default:
      return true;
  }
}

/** The cards that pass the filter and whose name or key contains the search text. */
export function filterCards(
  cards: readonly ConnectorCard[],
  filter: CardFilter,
  query: string,
): ConnectorCard[] {
  const needle = normalizeForSearch(query);
  return cards.filter(
    (card) =>
      matchesFilter(card, filter) &&
      (needle === '' ||
        normalizeForSearch(card.label).includes(needle) ||
        normalizeForSearch(card.key).includes(needle)),
  );
}

export interface GoogleLanding {
  readonly kind: 'success' | 'neutral' | 'error';
  readonly messageKey: string;
}

const LANDINGS: Readonly<Record<string, GoogleLanding>> = {
  connected: { kind: 'success', messageKey: 'integrations.landing.connected' },
  cancelled: { kind: 'neutral', messageKey: 'integrations.landing.cancelled' },
  scope_missing: { kind: 'error', messageKey: 'integrations.landing.scopeMissing' },
  turned_off: { kind: 'error', messageKey: 'integrations.landing.turnedOff' },
};

const LANDING_FAILED: GoogleLanding = { kind: 'error', messageKey: 'integrations.landing.failed' };

/** The outcome Google's callback left in the address, or null when the address carries none. */
export function googleLanding(search: string): GoogleLanding | null {
  const params = new URLSearchParams(search);
  if (params.get('connector') !== 'google') return null;
  const result = params.get('result') ?? '';
  return (Object.hasOwn(LANDINGS, result) ? LANDINGS[result] : undefined) ?? LANDING_FAILED;
}

export type HttpAuthType = 'bearer' | 'header' | 'query';

export interface HttpForm {
  readonly key: string;
  readonly label: string;
  readonly baseUrl: string;
  readonly authType: HttpAuthType;
  readonly headerName: string;
  readonly paramName: string;
  readonly token: string;
}

/** The save body: text fields trimmed, only the name the auth type uses, the token as typed. */
export function httpSaveBody(form: HttpForm): SaveRequest {
  return {
    key: form.key.trim(),
    label: form.label.trim(),
    baseUrl: form.baseUrl.trim(),
    authType: form.authType,
    token: form.token,
    ...(form.authType === 'header' ? { headerName: form.headerName.trim() } : {}),
    ...(form.authType === 'query' ? { paramName: form.paramName.trim() } : {}),
  };
}

/** The Telegram chat id typed as a whole number (groups are negative), or null when it is not one. */
export function parseChatId(text: string): number | null {
  const trimmed = text.trim();
  if (!/^-?\d+$/.test(trimmed)) return null;
  const value = Number(trimmed);
  return Number.isSafeInteger(value) ? value : null;
}

/** True when the typed key, normalised like the server does, is one the member already saved. */
export function needsReplaceConfirm(typedKey: string, existingKeys: readonly string[]): boolean {
  const key = typedKey.trim().toLowerCase();
  return key !== '' && existingKeys.some((existing) => existing.trim().toLowerCase() === key);
}
