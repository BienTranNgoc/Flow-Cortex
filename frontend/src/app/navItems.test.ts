import {
  BookOpen,
  ChatsCircle,
  Compass,
  FlowArrow,
  HardDrives,
  House,
  Images,
  PlugsConnected,
  Play,
} from '@phosphor-icons/react';
import { DOCS_ICON, primaryNavItems } from './navItems';

const labels = () => primaryNavItems().map((item) => item.label);

describe('primaryNavItems', () => {
  afterEach(() => {
    vi.unstubAllEnvs();
  });

  it('lists Home, Explore, Workflows, Runs, Assets and Integrations while the demo pages flag is off', () => {
    vi.stubEnv('VITE_DEMO_PAGES_ENABLED', 'false');
    expect(labels()).toEqual(['Home', 'Explore', 'Workflows', 'Runs', 'Assets', 'Integrations']);
  });

  it('points Assets at /assets', () => {
    expect(primaryNavItems().find((item) => item.label === 'Assets')?.to).toBe('/assets');
  });

  it('gives every entry its icon, and Docs the shared docs icon', () => {
    expect(primaryNavItems().map((item) => [item.label, item.icon])).toEqual([
      ['Home', House],
      ['Explore', Compass],
      ['Workflows', FlowArrow],
      ['Runs', Play],
      ['Assets', Images],
      ['Integrations', PlugsConnected],
    ]);
    expect(DOCS_ICON).toBe(BookOpen);
  });

  it('adds Chat after Assets only while the chat switch is on', () => {
    const withChat = primaryNavItems(undefined, { chat: true });
    expect(withChat.map((item) => item.label)).toEqual([
      'Home',
      'Explore',
      'Workflows',
      'Runs',
      'Assets',
      'Chat',
      'Integrations',
    ]);
    expect(withChat.find((item) => item.label === 'Chat')?.to).toBe('/chat');
    expect(withChat.find((item) => item.label === 'Chat')?.icon).toBe(ChatsCircle);
    expect(primaryNavItems(undefined, { chat: false }).map((item) => item.label)).not.toContain(
      'Chat',
    );
  });

  it('adds Drive after Assets, and after Chat when both switches are on', () => {
    const labelsOf = (options: { chat?: boolean; drive?: boolean }) =>
      primaryNavItems(undefined, options).map((item) => item.label);

    const both = labelsOf({ chat: true, drive: true });
    expect(both[both.indexOf('Chat') + 1]).toBe('Drive');

    const driveOnly = labelsOf({ drive: true });
    expect(driveOnly[driveOnly.indexOf('Assets') + 1]).toBe('Drive');
    expect(driveOnly.indexOf('Drive')).toBeLessThan(driveOnly.indexOf('Integrations'));
    expect(both.indexOf('Drive')).toBeLessThan(both.indexOf('Integrations'));

    expect(labelsOf({ drive: false })).not.toContain('Drive');
    expect(labelsOf({})).not.toContain('Drive');

    const drive = primaryNavItems(undefined, { drive: true }).find((item) => item.label === 'Drive');
    expect(drive?.to).toBe('/drive');
    expect(drive?.icon).toBe(HardDrives);
  });
});
