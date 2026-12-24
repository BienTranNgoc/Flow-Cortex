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
      ['Runs', PlayCircle],
      ['Assets', Images],
      ['Entities', IdentificationCard],
      ['Integrations', PlugsConnected],
    ]);
    expect(DOCS_ICON).toBe(BookOpen);
  });

  it('adds the assistant right after Home only while the chat switch is on', () => {
    const withChat = primaryNavItems(undefined, { chat: true });
    expect(withChat.map((item) => item.label)).toEqual([
      'Home',
      'Assistant',
      'Explore',
      'Workflows',
      'Runs',
      'Assets',
      'Entities',
      'Integrations',
    ]);
    expect(withChat.find((item) => item.label === 'Assistant')?.to).toBe('/chat');
    expect(withChat.find((item) => item.label === 'Assistant')?.icon).toBe(ChatsCircle);
    expect(primaryNavItems(undefined, { chat: false }).map((item) => item.label)).not.toContain(
      'Assistant',
    );
  });

  it('adds Community in the Workspace group only while the community switch is on', () => {
    const on = primaryNavItems(undefined, { chat: true, community: true });
    const names = on.map((item) => item.label);
    expect(names[names.indexOf('Explore') + 1]).toBe('Community');
    expect(on.find((item) => item.label === 'Community')?.to).toBe('/community');
    expect(labels()).not.toContain('Community');
  });

  it('adds Drive in the Data group after Entities when the drive switch is on', () => {
    const labelsOf = (options: { chat?: boolean; drive?: boolean }) =>
      primaryNavItems(undefined, options).map((item) => item.label);

    const both = labelsOf({ chat: true, drive: true });
    expect(both[both.indexOf('Home') + 1]).toBe('Assistant');
    expect(both[both.indexOf('Entities') + 1]).toBe('Drive');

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

  it('ends the data entries with Trash only while its option is on', () => {
    const on = primaryNavItems(undefined, { drive: true, trash: true });
    const at = on.findIndex((item) => item.to === '/trash');

    expect(on[at]?.label).toBe('Trash');
    expect(on[at - 1]?.to).toBe('/drive');
    expect(primaryNavItems(undefined, { drive: true }).some((item) => item.to === '/trash')).toBe(
      false,
    );
  });
});
