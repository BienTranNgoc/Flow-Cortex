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
} from '@phosphor-icons/react';
import { DOCS_ICON, primaryNavItems } from './navItems';

const labels = () => primaryNavItems().map((item) => item.label);

describe('primaryNavItems', () => {
  afterEach(() => {
    vi.unstubAllEnvs();
  });

  it('lists Home, Explore, Workflows, Runs, Assets, Entities and Integrations while the demo pages flag is off', () => {
    vi.stubEnv('VITE_DEMO_PAGES_ENABLED', 'false');
    expect(labels()).toEqual([
      'Home',
      'Explore',
      'Workflows',
      'Runs',
      'Assets',
      'Entities',
      'Integrations',
    ]);
  });

  it('points Assets at /assets and Entities at /entities', () => {
    expect(primaryNavItems().find((item) => item.label === 'Assets')?.to).toBe('/assets');
    expect(primaryNavItems().find((item) => item.label === 'Entities')?.to).toBe('/entities');
  });

  it('gives every entry its icon, and Docs the shared docs icon', () => {
    expect(primaryNavItems().map((item) => [item.label, item.icon])).toEqual([
      ['Home', House],
      ['Explore', Compass],
      ['Workflows', FlowArrow],
      ['Runs', Play],
      ['Assets', Images],
      ['Entities', IdentificationCard],
      ['Integrations', PlugsConnected],
    ]);
    expect(DOCS_ICON).toBe(BookOpen);
  });

  it('adds Chat after Entities only while the chat switch is on', () => {
    const withChat = primaryNavItems(undefined, { chat: true });
    expect(withChat.map((item) => item.label)).toEqual([
      'Home',
      'Explore',
      'Workflows',
      'Runs',
      'Assets',
      'Entities',
      'Chat',
      'Integrations',
    ]);
    expect(withChat.find((item) => item.label === 'Chat')?.to).toBe('/chat');
    expect(withChat.find((item) => item.label === 'Chat')?.icon).toBe(ChatsCircle);
    expect(primaryNavItems(undefined, { chat: false }).map((item) => item.label)).not.toContain(
      'Chat',
    );
  });

  it('adds Drive after Entities, and after Chat when both switches are on', () => {
    const labelsOf = (options: { chat?: boolean; drive?: boolean }) =>
      primaryNavItems(undefined, options).map((item) => item.label);

    const both = labelsOf({ chat: true, drive: true });
    expect(both[both.indexOf('Chat') + 1]).toBe('Drive');

    const driveOnly = labelsOf({ drive: true });
    expect(driveOnly[driveOnly.indexOf('Entities') + 1]).toBe('Drive');
    expect(driveOnly.indexOf('Drive')).toBeLessThan(driveOnly.indexOf('Integrations'));
    expect(both.indexOf('Drive')).toBeLessThan(both.indexOf('Integrations'));

    expect(labelsOf({ drive: false })).not.toContain('Drive');
    expect(labelsOf({})).not.toContain('Drive');

    const drive = primaryNavItems(undefined, { drive: true }).find((item) => item.label === 'Drive');
    expect(drive?.to).toBe('/drive');
    expect(drive?.icon).toBe(HardDrives);
  });
});
