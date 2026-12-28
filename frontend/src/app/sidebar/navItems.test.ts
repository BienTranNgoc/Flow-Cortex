import {
  BookOpen,
  ChatsCircle,
  Compass,
  Folders,
  GearSix,
  House,
  UsersThree,
} from '@phosphor-icons/react';
import { DOCS_ICON, matchesPath, primaryNavItems, sectionTabs } from './navItems';

describe('primaryNavItems', () => {
  it('lists every entry with its icon and address while all switches are on', () => {
    const items = primaryNavItems(undefined, { chat: true, community: true });

    expect(items.map((item) => [item.label, item.to, item.icon])).toEqual([
      ['Home', '/', House],
      ['Assistant', '/chat', ChatsCircle],
      ['Explore', '/explore', Compass],
      ['My space', '/workflows', Folders],
      ['Community', '/community', UsersThree],
      ['Settings', '/profile', GearSix],
    ]);
    expect(DOCS_ICON).toBe(BookOpen);
  });

  it('adds Film studio only while its switch is on', () => {
    const to = (filmStudio: boolean) =>
      primaryNavItems(undefined, { filmStudio }).map((item) => item.to);

    expect(to(true)).toContain('/films');
    expect(to(false)).not.toContain('/films');
  });

  it('leaves the assistant and Community out while their switches are off', () => {
    expect(primaryNavItems().map((item) => item.label)).toEqual([
      'Home',
      'Explore',
      'My space',
      'Settings',
    ]);
  });

  it.each([
    ['/runs/r1', 'My space'],
    ['/workflows/w1/edit', 'My space'],
    ['/trash', 'My space'],
    ['/billing/return', 'Settings'],
    ['/notifications/preferences', 'Settings'],
    ['/', 'Home'],
  ])('has one current entry on %s: %s', (pathname, label) => {
    const items = primaryNavItems(undefined, { chat: true, community: true });

    expect(
      items.filter((item) => matchesPath(pathname, item.paths)).map((item) => item.label),
    ).toEqual([label]);
  });
});

describe('sectionTabs', () => {
  it('shows Trash only while its switch is on', () => {
    const all = ['/workflows', '/assets', '/entities', '/runs', '/trash'];

    expect(sectionTabs('mySpace', { trash: true }).map((tab) => tab.to)).toEqual(all);
    expect(sectionTabs('mySpace').map((tab) => tab.to)).toEqual(
      all.filter((to) => to !== '/trash'),
    );
  });

  it('lists the settings pages', () => {
    expect(sectionTabs('settings').map((tab) => tab.to)).toEqual([
      '/profile',
      '/integrations',
      '/billing/transactions',
      '/notifications/preferences',
      '/wording-memory',
    ]);
  });
});

describe('matchesPath', () => {
  it('matches a path and what lies below it, not a longer name', () => {
    expect(matchesPath('/runs', ['/runs'])).toBe(true);
    expect(matchesPath('/runs/r1', ['/runs'])).toBe(true);
    expect(matchesPath('/runs-old', ['/runs'])).toBe(false);
    expect(matchesPath('/explore', ['/'])).toBe(false);
  });
});
