import {
  BookOpen,
  ChatsCircle,
  Compass,
  FlowArrow,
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

  it('lists Home, Explore, Workflows, Runs, Library, Entities and Integrations while the demo pages flag is off', () => {
    vi.stubEnv('VITE_DEMO_PAGES_ENABLED', 'false');
    expect(labels()).toEqual([
      'Home',
      'Explore',
      'Workflows',
      'Runs',
      'Library',
      'Entities',
      'Integrations',
    ]);
  });

  it('points Library at /assets and Entities at /entities', () => {
    expect(primaryNavItems().find((item) => item.label === 'Library')?.to).toBe('/assets');
    expect(primaryNavItems().find((item) => item.label === 'Entities')?.to).toBe('/entities');
  });

  it('gives every entry its icon, and Docs the shared docs icon', () => {
    expect(primaryNavItems().map((item) => [item.label, item.icon])).toEqual([
      ['Home', House],
      ['Explore', Compass],
      ['Workflows', FlowArrow],
      ['Runs', PlayCircle],
      ['Library', Images],
      ['Entities', IdentificationCard],
      ['Integrations', PlugsConnected],
    ]);
    expect(DOCS_ICON).toBe(BookOpen);
  });

  it('adds Chat in the Workspace group only while the chat switch is on', () => {
    const withChat = primaryNavItems(undefined, { chat: true });
    expect(withChat.map((item) => item.label)).toEqual([
      'Home',
      'Explore',
      'Chat',
      'Workflows',
      'Runs',
      'Library',
      'Entities',
      'Integrations',
    ]);
    expect(withChat.find((item) => item.label === 'Chat')?.to).toBe('/chat');
    expect(withChat.find((item) => item.label === 'Chat')?.icon).toBe(ChatsCircle);
    expect(primaryNavItems(undefined, { chat: false }).map((item) => item.label)).not.toContain(
      'Chat',
    );
  });

  it('adds Community in the Workspace group only while the community switch is on', () => {
    const on = primaryNavItems(undefined, { chat: true, community: true });
    const names = on.map((item) => item.label);
    expect(names[names.indexOf('Chat') + 1]).toBe('Community');
    expect(on.find((item) => item.label === 'Community')?.to).toBe('/community');
    expect(labels()).not.toContain('Community');
  });

  it('ends the data entries with Trash only while its option is on', () => {
    const on = primaryNavItems(undefined, { trash: true });
    const at = on.findIndex((item) => item.to === '/trash');

    expect(on[at]?.label).toBe('Trash');
    expect(on[at - 1]?.to).toBe('/entities');
    expect(primaryNavItems().some((item) => item.to === '/trash')).toBe(false);
  });
});
