import {
  BookOpen,
  ChatsCircle,
  Compass,
  FilmSlate,
  Folders,
  GearSix,
  House,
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
  /** Addresses, with everything below them, on which the entry is the current one. */
  readonly paths: readonly string[];
}

export type NavGroupId = 'workspace' | 'system';

export interface PrimaryNavGroup {
  readonly id: NavGroupId;
  readonly label: string;
  readonly items: readonly PrimaryNavItem[];
}

interface NavEntry {
  readonly to: string;
  readonly labelKey: string;
  readonly icon: Icon;
  readonly paths: readonly string[];
}

/** The two sidebar entries that open several pages. */
export type SectionId = 'mySpace' | 'settings';

interface SectionTab {
  readonly to: string;
  readonly labelKey: string;
  readonly paths: readonly string[];
  readonly option?: 'trash';
}

const SECTION_TABS: Readonly<Record<SectionId, readonly SectionTab[]>> = {
  mySpace: [
    { to: '/workflows', labelKey: 'common.nav.workflows', paths: ['/workflows'] },
    { to: '/assets', labelKey: 'common.nav.assets', paths: ['/assets'] },
    { to: '/entities', labelKey: 'common.nav.entities', paths: ['/entities'] },
    { to: '/runs', labelKey: 'common.nav.runs', paths: ['/runs'] },
    { to: '/trash', labelKey: 'common.nav.trash', paths: ['/trash'], option: 'trash' },
  ],
  settings: [
    { to: '/profile', labelKey: 'common.nav.profile', paths: ['/profile'] },
    { to: '/integrations', labelKey: 'common.nav.integrations', paths: ['/integrations'] },
    {
      to: '/billing/transactions',
      labelKey: 'common.nav.billing',
      paths: ['/billing', '/pricing'],
    },
    {
      to: '/notifications/preferences',
      labelKey: 'common.nav.notifications',
      paths: ['/notifications/preferences'],
    },
    { to: '/wording-memory', labelKey: 'common.nav.memory', paths: ['/wording-memory'] },
  ],
};

/** True on one of `paths` and on every address below it; `/` stands for itself only. */
export function matchesPath(pathname: string, paths: readonly string[]): boolean {
  return paths.some(
    (path) => pathname === path || (path !== '/' && pathname.startsWith(`${path}/`)),
  );
}

/** The pages of a section, in menu order, without those whose switch is off. */
export function sectionTabs(
  section: SectionId,
  options: { readonly trash?: boolean } = {},
): readonly SectionTab[] {
  return SECTION_TABS[section].filter((tab) => !tab.option || options[tab.option]);
}

/** Icon of the Docs group, which is not a primary entry. */
export const DOCS_ICON: Icon = BookOpen;

const HOME_ENTRY: NavEntry = {
  to: '/',
  labelKey: 'common.nav.home',
  icon: House,
  paths: ['/'],
};

const EXPLORE_ENTRY: NavEntry = {
  to: '/explore',
  labelKey: 'common.nav.explore',
  icon: Compass,
  paths: ['/explore'],
};

const CHAT_ENTRY: NavEntry = {
  to: '/chat',
  labelKey: 'common.nav.chat',
  icon: ChatsCircle,
  paths: ['/chat'],
};

const FILM_ENTRY: NavEntry = {
  to: '/films',
  labelKey: 'common.nav.filmStudio',
  icon: FilmSlate,
  paths: ['/films'],
};

const MY_SPACE_ENTRY: NavEntry = {
  to: '/workflows',
  labelKey: 'common.nav.mySpace',
  icon: Folders,
  paths: SECTION_TABS.mySpace.flatMap((tab) => tab.paths),
};

const COMMUNITY_ENTRY: NavEntry = {
  to: '/community',
  labelKey: 'common.nav.community',
  icon: UsersThree,
  paths: ['/community'],
};

const SETTINGS_ENTRY: NavEntry = {
  to: '/profile',
  labelKey: 'common.nav.settings',
  icon: GearSix,
  paths: SECTION_TABS.settings.flatMap((tab) => tab.paths),
};

const toItems = (entries: readonly NavEntry[], t: TFunction): readonly PrimaryNavItem[] =>
  entries.map(({ labelKey, ...rest }) => ({ ...rest, label: t(labelKey) }));

/** The switches that add an entry. */
interface NavOptions {
  readonly chat?: boolean;
  readonly community?: boolean;
  readonly filmStudio?: boolean;
}

/** Grouped sidebar navigation (Workspace, System). */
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
          EXPLORE_ENTRY,
          ...(options.chat ? [CHAT_ENTRY] : []),
          ...(options.filmStudio ? [FILM_ENTRY] : []),
          MY_SPACE_ENTRY,
          ...(options.community ? [COMMUNITY_ENTRY] : []),
        ],
        t,
      ),
    },
    {
      id: 'system',
      label: t('common.nav.groups.system'),
      items: toItems([SETTINGS_ENTRY], t),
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
