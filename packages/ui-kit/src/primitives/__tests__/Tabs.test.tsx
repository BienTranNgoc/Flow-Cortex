import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Tabs, TabsList, TabsPanel, TabsRoot, TabsTab, type TabItem } from '../Tabs';

const ITEMS: readonly TabItem[] = [
  { value: 'overview', label: 'Overview', content: <p>Overview body</p> },
  { value: 'logs', label: 'Logs', content: <p>Logs body</p> },
  { value: 'disabled', label: 'Disabled', content: <p>Hidden body</p>, disabled: true },
  { value: 'settings', label: 'Settings', content: <p>Settings body</p> },
];

describe('Tabs', () => {
  it.each([
    ['underline', 'border-b'],
    ['pill', 'gap-1.5'],
    ['segmented', 'bg-paper-3'],
  ] as const)('renders %s variant with flex-wrap on tablist and semantic roles', (variant, listClass) => {
    render(<Tabs variant={variant} defaultValue="overview" items={ITEMS} listLabel="Sections" />);

    const tablist = screen.getByRole('tablist', { name: 'Sections' });
    expect(tablist).toHaveClass('flex-wrap', listClass);

    const tabs = screen.getAllByRole('tab');
    expect(tabs).toHaveLength(4);
    expect(tabs[0]).toHaveAttribute('aria-selected', 'true');

    const panel = screen.getByRole('tabpanel');
    expect(panel).toHaveTextContent('Overview body');
  });

  it('moves focus with the arrow, Home and End keys and never opens a disabled tab', async () => {
    const onValueChange = vi.fn();
    render(
      <Tabs
        defaultValue="overview"
        items={ITEMS}
        onValueChange={onValueChange}
        listLabel="Workflow tabs"
      />,
    );

    const tab = (name: string) => screen.getByRole('tab', { name });
    const press = async (from: string, key: string, to: string, body: string) => {
      fireEvent.keyDown(tab(from), { key });
      await waitFor(() => expect(tab(to)).toHaveFocus());
      await waitFor(() => expect(screen.getByRole('tabpanel')).toHaveTextContent(body));
    };

    act(() => tab('Overview').focus());
    await press('Overview', 'ArrowRight', 'Logs', 'Logs body');
    // A disabled tab stays reachable, so a screen reader can announce it.
    await press('Logs', 'ArrowRight', 'Disabled', 'Logs body');
    await press('Disabled', 'ArrowRight', 'Settings', 'Settings body');
    await press('Settings', 'Home', 'Overview', 'Overview body');
    await press('Overview', 'End', 'Settings', 'Settings body');

    expect(onValueChange).toHaveBeenCalledWith('logs');
    expect(onValueChange).not.toHaveBeenCalledWith('disabled');
  });

  it('supports composable TabsRoot, TabsList, TabsTab, and TabsPanel primitives', () => {
    render(
      <TabsRoot variant="segmented" defaultValue="first">
        <TabsList aria-label="View mode">
          <TabsTab value="first">First</TabsTab>
          <TabsTab value="second">Second</TabsTab>
        </TabsList>
        <TabsPanel value="first">First panel</TabsPanel>
        <TabsPanel value="second">Second panel</TabsPanel>
      </TabsRoot>,
    );

    expect(screen.getByRole('tabpanel')).toHaveTextContent('First panel');
    fireEvent.click(screen.getByRole('tab', { name: 'Second' }));
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Second panel');
  });
});
