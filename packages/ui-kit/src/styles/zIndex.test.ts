import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const readCss = (relativePath: string) =>
  readFileSync(new URL(relativePath, import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

const tokensCss = readCss('./tokens.css');

function rootBlock(css: string): string {
  const match = /(?:^|\n):root\s*\{([^}]*)\}/.exec(css);
  if (!match?.[1]) throw new Error(':root block not found in tokens.css');
  return match[1];
}

const zScaleOrder = [
  'sticky',
  'header',
  'launcher',
  'sidebar',
  'drawer',
  'modal',
  'popover',
  'toast',
  'skip-link',
] as const;

const rootTokens = rootBlock(tokensCss);

function readZToken(name: string): number {
  const match = new RegExp(`(?:^|\\s)--z-${name}:\\s*(\\d+)\\s*;`).exec(rootTokens);
  if (!match?.[1]) throw new Error(`token --z-${name} not declared as integer`);
  return Number.parseInt(match[1], 10);
}

function readDeclaration(relativePath: string, selector: string, property: string): string {
  const css = readCss(relativePath);
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const rulePattern = new RegExp(`^\\s*${escaped}\\s*\\{([^}]*)\\}`, 'gm');
  const declPattern = new RegExp(`(?:^|;|\\s)${property}\\s*:\\s*([^;]+);`);

  let match: RegExpExecArray | null;
  while ((match = rulePattern.exec(css)) !== null) {
    const body = match[1] ?? '';
    const decl = declPattern.exec(body);
    if (decl?.[1]) return decl[1].trim();
  }
  throw new Error(`${property} not found for "${selector}" in ${relativePath}`);
}

function resolveZIndex(rawValue: string): number {
  const tokenMatch = /^var\(--z-([\w-]+)\)$/.exec(rawValue);
  if (tokenMatch?.[1]) return readZToken(tokenMatch[1]);
  if (/^-?\d+$/.test(rawValue)) return Number.parseInt(rawValue, 10);
  throw new Error(`unsupported z-index value: ${rawValue}`);
}

interface LayerSpec {
  readonly label: string;
  readonly file: string;
  readonly selector: string;
}

const memberLayers = {
  toast: { label: 'Member .app-toast', file: '../../../../frontend/src/app/Toast.css', selector: '.app-toast' },
  networkStatus: {
    label: 'Member .network-status',
    file: '../../../../frontend/src/app/NetworkStatus.css',
    selector: '.network-status',
  },
  topbar: { label: 'Member .topbar', file: '../../../../frontend/src/app/Topbar.css', selector: '.topbar' },
  skipLink: { label: 'Member .skip-link', file: '../../../../frontend/src/app/base.css', selector: '.skip-link' },
  sidebar: {
    label: 'Member .sidebar',
    file: '../../../../frontend/src/app/sidebar/Sidebar.css',
    selector: '.sidebar',
  },
  sidebarTip: {
    label: 'Member .sidebar-nav__tip',
    file: '../../../../frontend/src/app/sidebar/Sidebar.css',
    selector: '.sidebar-nav__tip',
  },
  userMenu: {
    label: 'Member .cortex-user-menu__panel',
    file: '../../../../frontend/src/app/user-menu/UserMenu.css',
    selector: '.cortex-user-menu__panel',
  },
  notificationBell: {
    label: 'Member .notification-bell__panel',
    file: '../../../../frontend/src/features/notifications/NotificationBell.css',
    selector: '.notification-bell__panel',
  },
  runTray: {
    label: 'Member .run-tray__panel',
    file: '../../../../frontend/src/features/runHistory/RunTray.css',
    selector: '.run-tray__panel',
  },
  supportLauncher: {
    label: 'Member .support-launcher-wrap',
    file: '../../../../frontend/src/features/support/support.css',
    selector: '.support-launcher-wrap',
  },
  supportPanel: {
    label: 'Member .support-panel',
    file: '../../../../frontend/src/features/support/support.css',
    selector: '.support-panel',
  },
} as const satisfies Record<string, LayerSpec>;

const adminLayers = {
  header: {
    label: 'Admin .cortex-admin-header',
    file: '../../../../admin/src/styles/base.css',
    selector: '.cortex-admin-header',
  },
  collapsedSidebar: {
    label: 'Admin .cortex-admin-nav--collapsed',
    file: '../../../../admin/src/styles/base.css',
    selector: '.cortex-admin-nav--collapsed',
  },
  userMenu: {
    label: 'Admin .cortex-admin-user-menu__panel',
    file: '../../../../admin/src/styles/base.css',
    selector: '.cortex-admin-user-menu__panel',
  },
  sidebarTip: {
    label: 'Admin .cortex-admin-nav__tip',
    file: '../../../../admin/src/styles/base.css',
    selector: '.cortex-admin-nav--collapsed .cortex-admin-nav__tip',
  },
  bell: {
    label: 'Admin .admin-bell__panel',
    file: '../../../../admin/src/app/shell/adminBell.css',
    selector: '.admin-bell__panel',
  },
} as const satisfies Record<string, LayerSpec>;

const allAuditedLayers: readonly LayerSpec[] = [
  ...Object.values(memberLayers),
  ...Object.values(adminLayers),
];

function zOf(layer: LayerSpec): number {
  return resolveZIndex(readDeclaration(layer.file, layer.selector, 'z-index'));
}

describe('z-index stacking scale', () => {
  it('declares a strictly monotonic 9-level --z-* scale', () => {
    const values = zScaleOrder.map((name) => readZToken(name));
    expect(values).toHaveLength(9);
    for (let i = 1; i < values.length; i += 1) {
      expect(values[i]!).toBeGreaterThan(values[i - 1]!);
    }
  });

  it.each(allAuditedLayers)('$label references a --z-* token rather than a literal', (layer) => {
    const raw = readDeclaration(layer.file, layer.selector, 'z-index');
    expect(raw).toMatch(/^var\(--z-[\w-]+\)$/);
  });

  it('stacks Member toasts and network status above topbar, menus, tray, sidebar, and Help Center', () => {
    const toastZ = zOf(memberLayers.toast);
    const networkZ = zOf(memberLayers.networkStatus);
    const belowToast = [
      memberLayers.topbar,
      memberLayers.sidebar,
      memberLayers.sidebarTip,
      memberLayers.userMenu,
      memberLayers.notificationBell,
      memberLayers.runTray,
      memberLayers.supportLauncher,
      memberLayers.supportPanel,
    ];

    for (const lower of belowToast) {
      expect(toastZ, `${memberLayers.toast.label} > ${lower.label}`).toBeGreaterThan(zOf(lower));
      expect(networkZ, `${memberLayers.networkStatus.label} > ${lower.label}`).toBeGreaterThan(
        zOf(lower),
      );
    }

    expect(zOf(memberLayers.skipLink)).toBeGreaterThan(toastZ);
    expect(zOf(memberLayers.skipLink)).toBeGreaterThan(networkZ);
    expect(zOf(memberLayers.sidebarTip)).toBeGreaterThan(zOf(memberLayers.sidebar));
  });

  it('offsets Member .network-status below --topbar-h so topbar controls stay clickable', () => {
    const topValue = readDeclaration(
      memberLayers.networkStatus.file,
      memberLayers.networkStatus.selector,
      'top',
    );
    expect(topValue).toMatch(/^calc\(\s*var\(--topbar-h\)\s*\+/);
  });

  it('stacks Admin popovers and sidebar tooltip above sticky header and collapsed sidebar rail', () => {
    const headerZ = zOf(adminLayers.header);
    const sidebarZ = zOf(adminLayers.collapsedSidebar);
    const popovers = [adminLayers.userMenu, adminLayers.bell, adminLayers.sidebarTip];

    expect(sidebarZ).toBeGreaterThan(headerZ);

    for (const popover of popovers) {
      expect(zOf(popover), `${popover.label} > ${adminLayers.header.label}`).toBeGreaterThan(
        headerZ,
      );
      expect(
        zOf(popover),
        `${popover.label} > ${adminLayers.collapsedSidebar.label}`,
      ).toBeGreaterThan(sidebarZ);
    }
  });
});
