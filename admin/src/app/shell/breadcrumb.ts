import type { NavGroup } from './nav';

export interface BreadcrumbMatch {
  readonly groupLabelKey: string;
  readonly itemLabelKey: string;
  readonly itemPath: string;
}

/**
 * Resolves the active sidebar group and item for a pathname, including nested detail routes
 * such as `/runs/:runId` or `/users/:userId`.
 */
export function resolveBreadcrumb(
  pathname: string,
  nav: readonly NavGroup[],
): BreadcrumbMatch | null {
  let best: BreadcrumbMatch | null = null;
  for (const group of nav) {
    for (const item of group.items) {
      if (item.disabled) continue;
      const matches = pathname === item.path || pathname.startsWith(`${item.path}/`);
      if (matches && (!best || item.path.length > best.itemPath.length)) {
        best = {
          groupLabelKey: group.label,
          itemLabelKey: item.label,
          itemPath: item.path,
        };
      }
    }
  }
  return best;
}
