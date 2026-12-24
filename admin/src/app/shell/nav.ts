import {
  BookOpen,
  Books,
  ChartBar,
  ChatCenteredText,
  ChatsCircle,
  ChatText,
  ClipboardText,
  Coins,
  Cpu,
  CreditCard,
  Cube,
  DeviceMobile,
  FileText,
  Flag,
  GearSix,
  Headset,
  Images,
  ListChecks,
  LockKey,
  PaintBrush,
  Play,
  Pulse,
  ShieldCheck,
  SlidersHorizontal,
  Sparkle,
  SquaresFour,
  Stack,
  Tag,
  UserGear,
  Users,
  UsersThree,
  Waveform,
  type Icon,
} from '@phosphor-icons/react';
import { can, type Caller, type PermissionKey } from '../permissions';

/** A live source `useLiveNav` reads into an entry's `badge`; it also picks the count's wording. */
export type NavLiveCount = 'openSupportRequests';

/**
 * `label` and `tag` are i18n keys; the sidebar translates them. A `badge` above 0 shows a count.
 * `key` is the permission an entry and its route need; a disabled entry has none.
 */
export interface NavItem {
  label: string;
  path: string;
  icon: Icon;
  key?: PermissionKey;
  disabled?: boolean;
  tag?: string;
  badge?: number;
  liveCount?: NavLiveCount;
}

export interface NavGroup {
  id: string;
  label: string;
  items: NavItem[];
}

const COMING_SOON = 'common.shell.nav.comingSoon';

export const NAV: NavGroup[] = [
  {
    id: 'overview',
    label: 'common.shell.nav.groups.overview',
    items: [
      {
        label: 'common.shell.nav.items.dashboard',
        path: '/dashboard',
        icon: SquaresFour,
        key: 'workflow.run.view',
      },
    ],
  },
  {
    id: 'workflow-ops',
    label: 'common.shell.nav.groups.workflowOps',
    items: [
      {
        label: 'common.shell.nav.items.workflows',
        path: '/workflows',
        icon: Cube,
        key: 'workflow.workflow.view',
      },
      { label: 'common.shell.nav.items.runs', path: '/runs', icon: Play, key: 'workflow.run.view' },
      {
        label: 'common.shell.nav.items.workflowReports',
        path: '/workflow-reports',
        icon: Flag,
        key: 'moderation.report.view',
      },
      {
        label: 'common.shell.nav.items.communityReports',
        path: '/community-reports',
        icon: UsersThree,
        key: 'moderation.report.view',
      },
      {
        label: 'common.shell.nav.items.approvals',
        path: '/approvals',
        icon: ListChecks,
        disabled: true,
        tag: COMING_SOON,
      },
    ],
  },
  {
    id: 'credits-billing',
    label: 'common.shell.nav.groups.creditsBilling',
    items: [
      {
        label: 'common.shell.nav.items.credits',
        path: '/credits',
        icon: Coins,
        key: 'user.account.view',
      },
      {
        label: 'common.shell.nav.items.providers',
        path: '/providers',
        icon: Cpu,
        key: 'ai.provider.view',
      },
      {
        label: 'common.shell.nav.items.modelCatalog',
        path: '/model-catalog',
        icon: Books,
        key: 'ai.model.view',
      },
      {
        label: 'common.shell.nav.items.paymentSettings',
        path: '/payment-settings',
        icon: CreditCard,
        key: 'payment.setting.view',
      },
      {
        label: 'common.shell.nav.items.paymentReviews',
        path: '/payment-reviews',
        icon: ListChecks,
        key: 'payment.review.view',
      },
    ],
  },
  {
    id: 'administration',
    label: 'common.shell.nav.groups.administration',
    items: [
      {
        label: 'common.shell.nav.items.users',
        path: '/users',
        icon: Users,
        key: 'user.account.view',
      },
      {
        label: 'common.shell.nav.items.smsOutbox',
        path: '/sms-outbox',
        icon: ChatText,
        key: 'platform.sms_outbox.view',
      },
      {
        label: 'common.shell.nav.items.phoneVerification',
        path: '/phone-verification',
        icon: DeviceMobile,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.settings',
        path: '/settings',
        icon: SlidersHorizontal,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.authLook',
        path: '/auth-look',
        icon: PaintBrush,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.onboardingSample',
        path: '/onboarding-sample',
        icon: Sparkle,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.features',
        path: '/features',
        icon: GearSix,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.auditLog',
        path: '/audit',
        icon: ClipboardText,
        key: 'system.audit_log.view',
      },
    ],
  },
  {
    id: 'system',
    label: 'common.shell.nav.groups.system',
    items: [
      {
        label: 'common.shell.nav.items.mediaJobs',
        path: '/media-jobs',
        icon: Pulse,
        key: 'workflow.run.view',
      },
      {
        label: 'common.shell.nav.items.adminAccounts',
        path: '/admin-accounts',
        icon: UserGear,
        key: 'system.admin_account.view',
      },
      {
        label: 'common.shell.nav.items.roles',
        path: '/roles',
        icon: LockKey,
        key: 'system.role.view',
      },
      {
        label: 'common.shell.nav.items.voiceQuota',
        path: '/voice-quota',
        icon: Waveform,
        disabled: true,
        tag: COMING_SOON,
      },
      {
        label: 'common.shell.nav.items.health',
        path: '/health',
        icon: ShieldCheck,
        disabled: true,
        tag: COMING_SOON,
      },
    ],
  },
  {
    id: 'support',
    label: 'common.shell.nav.groups.support',
    items: [
      {
        label: 'common.shell.nav.items.supportArticles',
        path: '/support/articles',
        icon: BookOpen,
        key: 'content.help_article.view',
      },
      {
        label: 'common.shell.nav.items.supportGroups',
        path: '/support/groups',
        icon: Stack,
        key: 'content.help_topic.view',
      },
      {
        label: 'common.shell.nav.items.supportRequests',
        path: '/support/requests',
        icon: Headset,
        key: 'support.ticket.view',
        liveCount: 'openSupportRequests',
      },
      {
        label: 'common.shell.nav.items.supportSettings',
        path: '/support/settings',
        icon: Sparkle,
        key: 'platform.setting.view',
      },
    ],
  },
  {
    id: 'content',
    label: 'common.shell.nav.groups.content',
    items: [
      {
        label: 'common.shell.nav.items.contentDocuments',
        path: '/content/documents',
        icon: FileText,
        key: 'content.document.view',
      },
      {
        label: 'common.shell.nav.items.contentMedia',
        path: '/content/media',
        icon: Images,
        key: 'content.media.view',
      },
      {
        label: 'common.shell.nav.items.trendTaxonomy',
        path: '/content/trend-taxonomy',
        icon: Tag,
        key: 'content.trend_template.view',
      },
    ],
  },
  {
    id: 'chat',
    label: 'common.shell.nav.groups.chat',
    items: [
      {
        label: 'common.shell.nav.items.chatSettings',
        path: '/chat/settings',
        icon: ChatsCircle,
        key: 'platform.setting.view',
      },
      {
        label: 'common.shell.nav.items.chatUsage',
        path: '/chat/usage',
        icon: ChartBar,
        key: 'ai.model.view',
      },
      {
        label: 'common.shell.nav.items.chatConversations',
        path: '/chat/conversations',
        icon: ChatCenteredText,
        key: 'chat.conversation.view',
      },
    ],
  },
];

/** Whether the caller sees `item` in the sidebar: a disabled entry carries no key and is shown to every admin. */
export function isVisible(me: Caller | undefined, item: NavItem): boolean {
  return item.key === undefined || can(me, item.key);
}

/** Enabled entries the caller may open, in sidebar order: these are also the only routable pages. */
export function reachableItems(me: Caller | undefined): NavItem[] {
  return NAV.flatMap((group) => group.items).filter(
    (item) => !item.disabled && item.key !== undefined && can(me, item.key),
  );
}
