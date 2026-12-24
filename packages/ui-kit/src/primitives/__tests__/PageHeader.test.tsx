import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Badge } from '../Badge';
import { Button } from '../Button';
import { PageHeader } from '../PageHeader';

describe('PageHeader', () => {
  it('renders a single h1, labelled breadcrumb nav, max-w-[60ch] description, chips, and actions', () => {
    render(
      <PageHeader
        title="Workflow Runs"
        description="Inspect execution history, latency metrics, and retry failed steps across active workspaces."
        breadcrumbsLabel="Breadcrumb"
        breadcrumbs={[
          { label: 'Home', href: '/' },
          { label: 'Studio', render: <a href="/studio">Studio</a> },
          { label: 'Runs' },
        ]}
        chips={
          <>
            <Badge tone="ok" dot>
              Healthy
            </Badge>
            <Badge tone="neutral">12 active</Badge>
          </>
        }
        actions={
          <>
            <Button variant="secondary" size="sm">
              Export
            </Button>
            <Button size="sm">New run</Button>
          </>
        }
      />,
    );

    const headings = screen.getAllByRole('heading', { level: 1 });
    expect(headings).toHaveLength(1);
    expect(headings[0]).toHaveTextContent('Workflow Runs');
    expect(headings[0]).toHaveClass('tracking-tight');

    const nav = screen.getByRole('navigation', { name: 'Breadcrumb' });
    expect(nav).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Home' })).toHaveAttribute('href', '/');
    expect(screen.getByRole('link', { name: 'Studio' })).toHaveAttribute('href', '/studio');
    expect(screen.getByText('Runs')).toHaveAttribute('aria-current', 'page');

    const desc = screen.getByText(/Inspect execution history/);
    expect(desc).toHaveClass('max-w-[60ch]');

    expect(screen.getByText('Healthy')).toBeInTheDocument();
    expect(screen.getByText('12 active')).toBeInTheDocument();

    const newRunBtn = screen.getByRole('button', { name: 'New run' });
    expect(newRunBtn.parentElement).toHaveClass('flex-wrap');
  });

  it('omits optional landmarks and slots when not provided', () => {
    render(<PageHeader title="Minimal Page" />);

    expect(screen.getByRole('heading', { level: 1, name: 'Minimal Page' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation')).toBeNull();
  });
});
