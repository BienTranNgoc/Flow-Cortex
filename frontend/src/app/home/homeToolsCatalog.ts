import type { FeaturesResponse } from '@flow-cortex/api-client';
import {
  BookOpen,
  CalendarBlank,
  Compass,
  FileText,
  FlowArrow,
  FolderSimple,
  HardDrives,
  PlugsConnected,
  UsersThree,
  type Icon,
} from '@phosphor-icons/react';

export const HOME_TOOL_TABS = ['all', 'create', 'workspace'] as const;
export type HomeToolTab = (typeof HOME_TOOL_TABS)[number];

export interface HomeToolItem {
  readonly id: string;
  readonly to: string;
  readonly category: Exclude<HomeToolTab, 'all'>;
  readonly titleKey: string;
  readonly descKey: string;
  readonly icon: Icon;
  readonly feature?: keyof FeaturesResponse;
}

const ALL_HOME_TOOLS: readonly HomeToolItem[] = [
  {
    id: 'workflows',
    to: '/workflows',
    category: 'create',
    titleKey: 'common.home.toolsPanel.items.workflows.title',
    descKey: 'common.home.toolsPanel.items.workflows.desc',
    icon: FlowArrow,
  },
  {
    id: 'cv-check',
    to: '/check-cv',
    category: 'create',
    titleKey: 'common.home.toolsPanel.items.cvCheck.title',
    descKey: 'common.home.toolsPanel.items.cvCheck.desc',
    icon: FileText,
  },
  {
    id: 'explore',
    to: '/explore',
    category: 'create',
    titleKey: 'common.home.toolsPanel.items.explore.title',
    descKey: 'common.home.toolsPanel.items.explore.desc',
    icon: Compass,
  },
  {
    id: 'assets',
    to: '/assets',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.assets.title',
    descKey: 'common.home.toolsPanel.items.assets.desc',
    icon: FolderSimple,
  },
  {
    id: 'entities',
    to: '/entities',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.entities.title',
    descKey: 'common.home.toolsPanel.items.entities.desc',
    icon: UsersThree,
  },
  {
    id: 'drive',
    to: '/drive',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.drive.title',
    descKey: 'common.home.toolsPanel.items.drive.desc',
    icon: HardDrives,
    feature: 'drive',
  },
  {
    id: 'schedules',
    to: '/runs/schedules',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.schedules.title',
    descKey: 'common.home.toolsPanel.items.schedules.desc',
    icon: CalendarBlank,
    feature: 'schedules',
  },
  {
    id: 'integrations',
    to: '/integrations',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.integrations.title',
    descKey: 'common.home.toolsPanel.items.integrations.desc',
    icon: PlugsConnected,
  },
  {
    id: 'docs',
    to: '/docs',
    category: 'workspace',
    titleKey: 'common.home.toolsPanel.items.docs.title',
    descKey: 'common.home.toolsPanel.items.docs.desc',
    icon: BookOpen,
  },
];

export const HOME_TOOL_LIMIT = 8;

export function homeToolsForTab(
  tab: HomeToolTab,
  features: FeaturesResponse,
): readonly HomeToolItem[] {
  const visible = ALL_HOME_TOOLS.filter((item) => !item.feature || features[item.feature]);
  const filtered = tab === 'all' ? visible : visible.filter((item) => item.category === tab);
  return filtered.slice(0, HOME_TOOL_LIMIT);
}
