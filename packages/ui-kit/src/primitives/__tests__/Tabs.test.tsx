import { fireEvent, render, screen } from '@testing-library/react';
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

  it('supports roving focus with ArrowRight, ArrowLeft, Home, and End across enabled tabs', () => {
    const onValueChange = vi.fn();
    render(
      <Tabs
        defaultValue="overview"
        items={ITEMS}
        onValueChange={onValueChange}
        listLabel="Workflow tabs"
      />,
    );

    const overviewTab = screen.getByRole('tab', { name: 'Overview' });
    const logsTab = screen.getByRole('tab', { name: 'Logs' });
    const settingsTab = screen.getByRole('tab', { name: 'Settings' });

    overviewTab.focus();
    fireEvent.keyDown(overviewTab, { key: 'ArrowRight' });
    expect(logsTab).toHaveFocus();
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Logs body');

    fireEvent.keyDown(logsTab, { key: 'ArrowRight' });
    expect(settingsTab).toHaveFocus();
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Settings body');

    fireEvent.keyDown(settingsTab, { key: 'Home' });
    expect(overviewTab).toHaveFocus();
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Overview body');

    fireEvent.keyDown(overviewTab, { key: 'End' });
    expect(settingsTab).toHaveFocus();
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Settings body');

    fireEvent.keyDown(settingsTab, { key: 'ArrowLeft' });
    expect(logsTab).toHaveFocus();
    expect(onValueChange).toHaveBeenCalledWith('logs');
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
