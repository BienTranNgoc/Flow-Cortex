import {
  BookOpen,
  ChatsCircle,
  Compass,
  FlowArrow,
  HardDrives,
  House,
  IdentificationCard,
  Images,
  PlayCircle,
  PlugsConnected,
  Trash,
  UsersThree,
  type Icon,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';

/** Primary navigation items rendered in the member app sidebar. */
export interface PrimaryNavItem {
  readonly to: string;
  readonly label: string;
  readonly icon: Icon;
  readonly end?: boolean;
}

export type NavGroupId = 'workspace' | 'build' | 'data' | 'system';

export interface PrimaryNavGroup {
  readonly id: NavGroupId;
  readonly label: string;
  readonly items: readonly PrimaryNavItem[];
}

interface NavEntry {
  readonly to: string;
  readonly labelKey: string;
  readonly icon: Icon;
  readonly end?: boolean;
}

/** Icon of the Docs group, which is not a primary entry. */
export const DOCS_ICON: Icon = BookOpen;

const HOME_ENTRY: NavEntry = { to: '/', labelKey: 'common.nav.home', icon: House, end: true };

const EXPLORE_ENTRY: NavEntry = { to: '/explore', labelKey: 'common.nav.explore', icon: Compass };

const CHAT_ENTRY: NavEntry = { to: '/chat', labelKey: 'common.nav.chat', icon: ChatsCircle };

const COMMUNITY_ENTRY: NavEntry = {
  to: '/community',
  labelKey: 'common.nav.community',
  icon: UsersThree,
};

const BUILD_ITEMS: readonly NavEntry[] = [
  { to: '/workflows', labelKey: 'common.nav.workflows', icon: FlowArrow },
  { to: '/runs', labelKey: 'common.nav.runs', icon: PlayCircle },
];

const DATA_ITEMS: readonly NavEntry[] = [
  { to: '/assets', labelKey: 'common.nav.assets', icon: Images },
  { to: '/entities', labelKey: 'common.nav.entities', icon: IdentificationCard },
];

const DRIVE_ENTRY: NavEntry = { to: '/drive', labelKey: 'common.nav.drive', icon: HardDrives };

const TRASH_ENTRY: NavEntry = { to: '/trash', labelKey: 'common.nav.trash', icon: Trash };

const SYSTEM_ITEMS: readonly NavEntry[] = [
  { to: '/integrations', labelKey: 'common.nav.integrations', icon: PlugsConnected },
];

const toItems = (entries: readonly NavEntry[], t: TFunction): readonly PrimaryNavItem[] =>
  entries.map(({ labelKey, ...rest }) => ({ ...rest, label: t(labelKey) }));

/** The switches that add an entry. */
interface NavOptions {
  readonly chat?: boolean;
  readonly drive?: boolean;
  readonly trash?: boolean;
  readonly community?: boolean;
}

/** Grouped sidebar navigation (Workspace, Build & Run, Data, System). */
export function primaryNavGroups(
  t: TFunction = i18n.t,
  options: NavOptions = {},
): readonly PrimaryNavGroup[] {
  return [
    {
      id: 'workspace',
      label: t('common.nav.groups.workspace'),
      items: toItems(
        [
          HOME_ENTRY,
          ...(options.chat ? [CHAT_ENTRY] : []),
          EXPLORE_ENTRY,
          ...(options.community ? [COMMUNITY_ENTRY] : []),
        ],
        t,
      ),
    },
    {
      id: 'build',
      label: t('common.nav.groups.build'),
      items: toItems(BUILD_ITEMS, t),
    },
    {
      id: 'data',
      label: t('common.nav.groups.data'),
      items: toItems(
        [
          ...DATA_ITEMS,
          ...(options.drive ? [DRIVE_ENTRY] : []),
          ...(options.trash ? [TRASH_ENTRY] : []),
        ],
        t,
      ),
    },
    {
      id: 'system',
      label: t('common.nav.groups.system'),
      items: toItems(SYSTEM_ITEMS, t),
    },
  ];
}

/** Flattened primary navigation items in visual group order. */
export function primaryNavItems(
  t: TFunction = i18n.t,
  options: NavOptions = {},
): readonly PrimaryNavItem[] {
  return primaryNavGroups(t, options).flatMap((group) => group.items);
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
