import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button } from '../Button';
import { DataTable, type DataTableColumn } from '../DataTable';

interface JobRow {
  id: string;
  name: string;
  durationMs: number;
  summary: string;
  region: string;
}

const ROWS: readonly JobRow[] = [
  {
    id: 'run-1',
    name: 'CV Evaluation',
    durationMs: 1420,
    summary: 'Long summary text that should truncate cleanly in narrow columns',
    region: 'ap-southeast-1',
  },
  {
    id: 'run-2',
    name: 'Dubbing Pipeline',
    durationMs: 3890,
    summary: 'Audio synthesis and subtitle alignment',
    region: 'us-east-1',
  },
];

const COLUMNS: readonly DataTableColumn<JobRow>[] = [
  { id: 'name', header: 'Workflow', cell: (row) => row.name },
  { id: 'duration', header: 'Duration', cell: (row) => `${row.durationMs} ms`, mono: true, align: 'right' },
  { id: 'summary', header: 'Summary', cell: (row) => row.summary, clip: true, hideBelow: 'md' },
  { id: 'region', header: 'Region', cell: (row) => row.region, hideBelow: 'lg' },
  {
    id: 'actions',
    header: 'Actions',
    cell: (row) => (
      <Button size="sm" variant="ghost">
        Open {row.id}
      </Button>
    ),
    pinned: 'right',
    align: 'right',
  },
];

describe('DataTable', () => {
  it('renders semantic table with sticky --z-sticky thead, dense, mono, clip, responsive hiding, and pinned action column', () => {
    render(
      <DataTable
        caption="Recent runs"
        columns={COLUMNS}
        data={ROWS}
        rowKey={(row) => row.id}
        dense
      />,
    );

    const table = screen.getByRole('table', { name: 'Recent runs' });
    const thead = table.querySelector('thead');
    expect(thead).toHaveClass('sticky', 'top-0', 'z-[var(--z-sticky)]');

    const headers = within(table).getAllByRole('columnheader');
    expect(headers).toHaveLength(5);
    expect(headers[2]).toHaveClass('hidden', 'md:table-cell');
    expect(headers[3]).toHaveClass('hidden', 'lg:table-cell');
    expect(headers[4]).toHaveClass('sticky', 'right-0');

    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(3);

    const firstDataCells = within(rows[1]!).getAllByRole('cell');
    expect(firstDataCells[0]).toHaveClass('py-1.5');
    expect(firstDataCells[1]).toHaveClass('tabular-nums');
    expect(firstDataCells[2]).toHaveClass('truncate', 'hidden', 'md:table-cell');
    expect(firstDataCells[3]).toHaveClass('hidden', 'lg:table-cell');
    expect(firstDataCells[4]).toHaveClass('sticky', 'right-0');
  });

  it('renders mobile stacked cards with column labels below 768px by default', () => {
    render(<DataTable columns={COLUMNS} data={ROWS} rowKey={(row) => row.id} />);

    const table = screen.getByRole('table');
    expect(table.parentElement).toHaveClass('hidden', 'md:block');

    const cardList = screen.getByRole('list');
    expect(cardList).toHaveClass('md:hidden');

    const cards = within(cardList).getAllByRole('listitem');
    expect(cards).toHaveLength(2);
    expect(within(cards[0]!).getByText('Workflow')).toBeInTheDocument();
    expect(within(cards[0]!).getByText('CV Evaluation')).toBeInTheDocument();
    expect(within(cards[0]!).getByText('Duration')).toBeInTheDocument();
    expect(within(cards[0]!).getByText('1420 ms')).toBeInTheDocument();
  });

  it('renders mutually exclusive loading, error, and empty states without fabricating data rows', () => {
    const onRetry = vi.fn();
    const { rerender } = render(
      <DataTable
        columns={COLUMNS}
        data={ROWS}
        rowKey={(row) => row.id}
        loading
        loadingRows={3}
        loadingLabel="Loading runs"
        error
        errorTitle="Load failed"
        retryLabel="Retry"
        onRetry={onRetry}
      />,
    );

    const statuses = screen.getAllByRole('status');
    expect(statuses).toHaveLength(3);
    expect(screen.getByText('Loading runs')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByText('CV Evaluation')).toBeNull();

    rerender(
      <DataTable
        columns={COLUMNS}
        data={[]}
        rowKey={(row) => row.id}
        error
        errorTitle="Service unavailable"
        errorMessage="Upstream returned 503."
        retryLabel="Try again"
        onRetry={onRetry}
        emptyTitle="No runs"
      />,
    );

    expect(screen.getByRole('alert')).toHaveTextContent('Service unavailable');
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetry).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('table')).toBeNull();

    rerender(
      <DataTable
        columns={COLUMNS}
        data={[]}
        rowKey={(row) => row.id}
        emptyTitle="No workflow runs yet"
        emptyDescription="Create a run to populate this table."
        emptyAction={<Button>Start run</Button>}
      />,
    );

    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByRole('table')).toBeNull();
    expect(screen.getByRole('heading', { name: 'No workflow runs yet' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Start run' })).toBeInTheDocument();
  });
});
