import {
  BookOpen,
  ChatsCircle,
  Compass,
  FlowArrow,
  HardDrives,
  House,
  IdentificationCard,
  Images,
  PlugsConnected,
  Play,
  type Icon,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import i18n from '../lib/i18n';

/** Primary navigation items rendered in the member app sidebar. */
export interface PrimaryNavItem {
  readonly to: string;
  readonly label: string;
  readonly icon: Icon;
  readonly end?: boolean;
}

interface NavEntry {
  readonly to: string;
  readonly labelKey: string;
  readonly icon: Icon;
  readonly end?: boolean;
}

/** Icon of the Docs group, which is not a primary entry. */
export const DOCS_ICON: Icon = BookOpen;

const CORE_NAV_ITEMS: readonly NavEntry[] = [
  { to: '/', labelKey: 'common.nav.home', icon: House, end: true },
  { to: '/explore', labelKey: 'common.nav.explore', icon: Compass },
  { to: '/workflows', labelKey: 'common.nav.workflows', icon: FlowArrow },
  { to: '/runs', labelKey: 'common.nav.runs', icon: Play },
  { to: '/assets', labelKey: 'common.nav.assets', icon: Images },
  { to: '/entities', labelKey: 'common.nav.entities', icon: IdentificationCard },
];

const CHAT_NAV_ITEMS: readonly NavEntry[] = [
  { to: '/chat', labelKey: 'common.nav.chat', icon: ChatsCircle },
];

const DRIVE_NAV_ITEMS: readonly NavEntry[] = [
  { to: '/drive', labelKey: 'common.nav.drive', icon: HardDrives },
];

const INTEGRATIONS_NAV_ITEMS: readonly NavEntry[] = [
  { to: '/integrations', labelKey: 'common.nav.integrations', icon: PlugsConnected },
];

/**
 * Sidebar items: Chat and Drive join while their switches are on, Integrations closes the list.
 * Components pass their own `t` so labels follow a language switch.
 */
export function primaryNavItems(
  t: TFunction = i18n.t,
  options: { chat?: boolean; drive?: boolean } = {},
): readonly PrimaryNavItem[] {
  const entries = [
    ...CORE_NAV_ITEMS,
    ...(options.chat ? CHAT_NAV_ITEMS : []),
    ...(options.drive ? DRIVE_NAV_ITEMS : []),
    ...INTEGRATIONS_NAV_ITEMS,
  ];
  return entries.map(({ labelKey, ...rest }) => ({ ...rest, label: t(labelKey) }));
}

export interface SubNavItem {
  readonly to: string;
  readonly labelKey: string;
}

/** Items in the Docs group; `labelKey` is translated where it renders. */
export const DOCS_SUB_ITEMS: readonly SubNavItem[] = [
  { to: '/docs', labelKey: 'common.docs.tabs.overview' },
  { to: '/docs/api', labelKey: 'common.docs.tabs.api' },
  { to: '/docs/guides', labelKey: 'common.docs.tabs.guides' },
] as const;
