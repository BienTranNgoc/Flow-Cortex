import type { ConnectorDirectoryEntry, ConnectorListItem } from '@flow-cortex/api-client';
import {
  directoryCards,
  filterCards,
  googleLanding,
  httpSaveBody,
  needsReplaceConfirm,
  parseChatId,
  type ConnectorCard,
  type HttpForm,
} from './integrationsView';

const directory = (
  state: { google?: string; telegram?: string; http?: string } = {},
): ConnectorDirectoryEntry[] => [
  { key: 'google', label: 'Google', auth: 'oauth2', state: state.google ?? 'available' },
  { key: 'telegram', label: 'Telegram', auth: 'bot_token', state: state.telegram ?? 'available' },
  { key: 'http', label: 'Custom API', auth: 'api_key', state: state.http ?? 'available' },
  { key: 'gmail', label: 'Gmail', state: 'coming_soon' },
  { key: 'zalo', label: 'Zalo', state: 'coming_soon' },
];

const item = (over: Partial<ConnectorListItem>): ConnectorListItem => ({
  provider: 'google',
  kind: 'google',
  state: 'connected',
  account: null as unknown as string,
  usageEnabled: true,
  ...over,
});

const byKey = (cards: readonly ConnectorCard[], key: string) =>
  cards.find((card) => card.key === key);

describe('directoryCards', () => {
  it('shows mixed states: connected Google, unconnected Telegram, two Custom API connections, coming soon', () => {
    const cards = directoryCards(directory(), [
      item({ account: 'ana@example.com' }),
      item({ provider: 'notion-main', kind: 'http', account: 'Notion' }),
      item({ provider: 'crm', kind: 'http', account: 'CRM' }),
    ]);

    expect(cards.map((card) => card.key)).toEqual(['google', 'telegram', 'http', 'gmail', 'zalo']);
    expect(byKey(cards, 'google')).toMatchObject({
      state: 'connected',
      account: 'ana@example.com',
      hasConnection: true,
    });
    expect(byKey(cards, 'telegram')).toMatchObject({
      state: 'not_connected',
      account: null,
      hasConnection: false,
    });
    expect(byKey(cards, 'http')).toMatchObject({ state: 'connected', count: 2 });
    expect(byKey(cards, 'gmail')).toMatchObject({ state: 'coming_soon', interactive: false });
    expect(byKey(cards, 'zalo')).toMatchObject({ state: 'coming_soon', interactive: false });
  });

  it('reads an inactive Google row as needs reconnect and keeps its account', () => {
    const cards = directoryCards(directory(), [
      item({ state: 'needs_reconnect', account: 'ana@example.com' }),
    ]);

    expect(byKey(cards, 'google')).toMatchObject({
      state: 'needs_reconnect',
      account: 'ana@example.com',
      hasConnection: true,
    });
  });

  it('keeps a turned-off provider with its connection, and without one has none', () => {
    const withRow = directoryCards(directory({ telegram: 'turned_off', google: 'turned_off' }), [
      item({ provider: 'telegram', kind: 'telegram', account: 'nodi_bot' }),
    ]);
    expect(byKey(withRow, 'telegram')).toMatchObject({
      state: 'turned_off',
      hasConnection: true,
      account: 'nodi_bot',
    });
    expect(byKey(withRow, 'google')).toMatchObject({ state: 'turned_off', hasConnection: false });
  });

  it('leaves a coming-soon entry non-interactive even with a same-key connection', () => {
    const cards = directoryCards(directory(), [
      item({ provider: 'gmail', kind: 'google', account: 'x@example.com' }),
      item({ provider: 'gmail', kind: 'http', account: 'Gmail' }),
    ]);

    expect(byKey(cards, 'gmail')).toMatchObject({ state: 'coming_soon', interactive: false });
  });

  it('reads Custom API as not connected with no items', () => {
    const cards = directoryCards(directory(), []);

    expect(byKey(cards, 'http')).toMatchObject({ state: 'not_connected', count: 0 });
  });

  it('carries the usage switch of the provider connection, on by default', () => {
    const paused = directoryCards(directory(), [
      item({ provider: 'telegram', kind: 'telegram', usageEnabled: false }),
    ]);
    expect(byKey(paused, 'telegram')?.usageEnabled).toBe(false);
    expect(byKey(directoryCards(directory(), []), 'telegram')?.usageEnabled).toBe(true);
  });

  it('skips an entry without a key and falls back to the key for a missing label', () => {
    const cards = directoryCards([{ label: 'No key' }, { key: 'http', state: 'available' }], []);

    expect(cards.map((card) => [card.key, card.label])).toEqual([['http', 'http']]);
  });
});

describe('filterCards', () => {
  const cards = directoryCards(directory({ telegram: 'turned_off' }), [
    item({ state: 'needs_reconnect', account: 'ana@example.com' }),
    item({ provider: 'telegram', kind: 'telegram', account: 'nodi_bot' }),
  ]);
  const keys = (list: readonly ConnectorCard[]) => list.map((card) => card.key);

  it('keeps connected, needs reconnect and turned-off-with-connection under Connected', () => {
    expect(keys(filterCards(cards, 'connected', ''))).toEqual(['google', 'telegram']);
  });

  it('drops a turned-off card without a connection from Connected', () => {
    const none = directoryCards(directory({ telegram: 'turned_off' }), []);

    expect(keys(filterCards(none, 'connected', ''))).toEqual([]);
  });

  it('keeps only cards that can be connected and have none under Not connected', () => {
    expect(keys(filterCards(cards, 'not_connected', ''))).toEqual(['http']);
  });

  it('keeps coming soon only under All', () => {
    expect(keys(filterCards(cards, 'all', ''))).toEqual([
      'google',
      'telegram',
      'http',
      'gmail',
      'zalo',
    ]);
  });

  it('matches a name or key without case or diacritics', () => {
    expect(keys(filterCards(cards, 'all', 'TÉLÉGRAM'))).toEqual(['telegram']);
    expect(keys(filterCards(cards, 'all', '  custom '))).toEqual(['http']);
    expect(keys(filterCards(cards, 'all', 'GMAIL'))).toEqual(['gmail']);
  });

  it('matches d against đ in a label', () => {
    const vi = directoryCards([{ key: 'dien', label: 'Điện', state: 'available' }], []);

    expect(keys(filterCards(vi, 'all', 'dien'))).toEqual(['dien']);
    expect(keys(filterCards(vi, 'all', 'ĐIỆN'))).toEqual(['dien']);
  });

  it('matches nothing for text no card holds', () => {
    expect(filterCards(cards, 'all', 'zzz')).toEqual([]);
  });
});

describe('googleLanding', () => {
  it('is null unless the connector is google', () => {
    expect(googleLanding('')).toBeNull();
    expect(googleLanding('?result=connected')).toBeNull();
    expect(googleLanding('?connector=telegram&result=connected')).toBeNull();
  });

  it('maps each known result to its outcome', () => {
    expect(googleLanding('?connector=google&result=connected')).toEqual({
      kind: 'success',
      messageKey: 'integrations.landing.connected',
    });
    expect(googleLanding('?connector=google&result=cancelled')).toEqual({
      kind: 'neutral',
      messageKey: 'integrations.landing.cancelled',
    });
    expect(googleLanding('?connector=google&result=scope_missing')).toEqual({
      kind: 'error',
      messageKey: 'integrations.landing.scopeMissing',
    });
    expect(googleLanding('?connector=google&result=turned_off')).toEqual({
      kind: 'error',
      messageKey: 'integrations.landing.turnedOff',
    });
  });

  it.each(['invalid_state', 'failed', 'whatever', ''])(
    'reads result "%s" as the generic failure',
    (result) => {
      expect(googleLanding(`?connector=google&result=${result}`)).toEqual({
        kind: 'error',
        messageKey: 'integrations.landing.failed',
      });
    },
  );

  it('reads a missing result as the generic failure', () => {
    expect(googleLanding('?connector=google')).toEqual({
      kind: 'error',
      messageKey: 'integrations.landing.failed',
    });
  });
});

describe('httpSaveBody', () => {
  const form = (over: Partial<HttpForm>): HttpForm => ({
    key: '  notion-main ',
    label: ' Notion ',
    baseUrl: ' https://api.notion.com/v1 ',
    authType: 'bearer',
    headerName: ' X-Api-Key ',
    paramName: ' api_key ',
    token: 'secret-token',
    ...over,
  });

  it('trims key, label and base URL and drops both names for bearer', () => {
    expect(httpSaveBody(form({}))).toEqual({
      key: 'notion-main',
      label: 'Notion',
      baseUrl: 'https://api.notion.com/v1',
      authType: 'bearer',
      token: 'secret-token',
    });
  });

  it('keeps only the header name for header', () => {
    const body = httpSaveBody(form({ authType: 'header' }));

    expect(body.headerName).toBe('X-Api-Key');
    expect(body).not.toHaveProperty('paramName');
  });

  it('keeps only the parameter name for query', () => {
    const body = httpSaveBody(form({ authType: 'query' }));

    expect(body.paramName).toBe('api_key');
    expect(body).not.toHaveProperty('headerName');
  });

  it('sends the token exactly as typed', () => {
    expect(httpSaveBody(form({ token: ' keep spaces ' })).token).toBe(' keep spaces ');
  });
});

describe('needsReplaceConfirm', () => {
  it('is true when the typed key, trimmed and lower-cased, is already listed', () => {
    expect(needsReplaceConfirm(' Notion-Main ', ['notion-main'])).toBe(true);
  });

  it('is false for another key', () => {
    expect(needsReplaceConfirm('other', ['notion-main'])).toBe(false);
  });

  it('is false for an empty key', () => {
    expect(needsReplaceConfirm('   ', ['notion-main'])).toBe(false);
  });
});

describe('parseChatId', () => {
  it('reads a whole number, negative group ids included', () => {
    expect(parseChatId(' -100123 ')).toBe(-100123);
    expect(parseChatId('42')).toBe(42);
  });

  it('refuses text, decimals, empty input and numbers too large to hold exactly', () => {
    expect(parseChatId('abc')).toBeNull();
    expect(parseChatId('1.5')).toBeNull();
    expect(parseChatId('')).toBeNull();
    expect(parseChatId('99999999999999999999')).toBeNull();
  });
});
