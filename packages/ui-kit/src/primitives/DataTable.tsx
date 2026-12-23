import * as React from 'react';
import { cn } from '../lib/cn';
import { SkeletonTableRow } from './Skeleton';
import { EmptyState, ErrorState } from './StateView';

export interface DataTableColumn<T> {
  id: string;
  header: React.ReactNode;
  cell: (row: T, index: number) => React.ReactNode;
  align?: 'left' | 'center' | 'right' | undefined;
  mono?: boolean | undefined;
  clip?: boolean | undefined;
  hideBelow?: 'md' | 'lg' | undefined;
  pinned?: 'right' | undefined;
  headerClassName?: string | undefined;
  cellClassName?: string | undefined;
  mobileLabel?: React.ReactNode;
  hideOnMobileCard?: boolean | undefined;
}

export interface DataTableProps<T> {
  columns: readonly DataTableColumn<T>[];
  data: readonly T[];
  rowKey: (row: T, index: number) => React.Key;
  caption?: React.ReactNode;
  dense?: boolean | undefined;
  mobileMode?: 'cards' | 'scroll' | undefined;
  loading?: boolean | undefined;
  loadingRows?: number | undefined;
  loadingLabel?: string | undefined;
  error?: boolean | undefined;
  errorTitle?: React.ReactNode;
  errorMessage?: React.ReactNode;
  retryLabel?: string | undefined;
  onRetry?: (() => void) | undefined;
  emptyTitle?: React.ReactNode;
  emptyDescription?: React.ReactNode;
  emptyAction?: React.ReactNode;
  emptyIllustration?: React.ReactNode;
  onRowClick?: ((row: T, index: number) => void) | undefined;
  className?: string | undefined;
}

const ALIGN_CLASS: Record<'left' | 'center' | 'right', string> = {
  left: 'text-left',
  center: 'text-center',
  right: 'text-right',
};

function hideBelowClass(hideBelow: 'md' | 'lg' | undefined): string | undefined {
  if (hideBelow === 'md') return 'hidden md:table-cell';
  if (hideBelow === 'lg') return 'hidden lg:table-cell';
  return undefined;
}

export function DataTable<T>({
  columns,
  data,
  rowKey,
  caption,
  dense = false,
  mobileMode = 'cards',
  loading = false,
  loadingRows = 5,
  loadingLabel,
  error = false,
  errorTitle,
  errorMessage,
  retryLabel,
  onRetry,
  emptyTitle,
  emptyDescription,
  emptyAction,
  emptyIllustration,
  onRowClick,
  className,
}: DataTableProps<T>): React.ReactElement {
  const cellPad = dense ? 'px-2.5 py-1.5' : 'px-3.5 py-2.5';

  if (loading) {
    const rowCount = Math.max(1, loadingRows);
    return (
      <div
        className={cn(
          'overflow-x-auto rounded-[var(--radius-lg)] border border-card-edge bg-paper-2',
          className,
        )}
      >
        <table className="w-full border-collapse text-left text-[length:var(--fs-sm)] text-ink">
          {caption !== undefined && caption !== null ? (
            <caption className="sr-only">{caption}</caption>
          ) : null}
          <thead className="sticky top-0 z-[var(--z-sticky)] border-b border-border-subtle bg-paper-3 text-[length:var(--fs-xs)] font-semibold text-ink-3">
            <tr>
              {columns.map((column) => (
                <th
                  key={column.id}
                  scope="col"
                  className={cn(
                    cellPad,
                    ALIGN_CLASS[column.align ?? 'left'],
                    hideBelowClass(column.hideBelow),
                    column.pinned === 'right' &&
                      'sticky right-0 z-10 border-l border-border-subtle bg-paper-3',
                    column.headerClassName,
                  )}
                >
                  {column.header}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {Array.from({ length: rowCount }, (_, index) => (
              <SkeletonTableRow
                key={index}
                columns={columns.length}
                label={index === 0 ? loadingLabel : undefined}
              />
            ))}
          </tbody>
        </table>
      </div>
    );
  }

  if (error) {
    return (
      <ErrorState
        title={errorTitle ?? ''}
        {...(errorMessage !== undefined ? { message: errorMessage } : {})}
        {...(retryLabel !== undefined ? { retryLabel } : {})}
        {...(onRetry !== undefined ? { onRetry } : {})}
        className={className}
      />
    );
  }

  if (data.length === 0) {
    return (
      <EmptyState
        title={emptyTitle ?? ''}
        {...(emptyDescription !== undefined ? { description: emptyDescription } : {})}
        {...(emptyAction !== undefined ? { action: emptyAction } : {})}
        {...(emptyIllustration !== undefined ? { illustration: emptyIllustration } : {})}
        className={className}
      />
    );
  }

  const cardColumns = columns.filter((col) => !col.hideOnMobileCard);

  return (
    <div className={cn('w-full', className)}>
      <div
        className={cn(
          'overflow-x-auto rounded-[var(--radius-lg)] border border-card-edge bg-paper-2',
          mobileMode === 'cards' && 'hidden md:block',
        )}
      >
        <table className="w-full border-collapse text-left text-[length:var(--fs-sm)] text-ink">
          {caption !== undefined && caption !== null ? (
            <caption className="sr-only">{caption}</caption>
          ) : null}
          <thead className="sticky top-0 z-[var(--z-sticky)] border-b border-border-subtle bg-paper-3 text-[length:var(--fs-xs)] font-semibold text-ink-3">
            <tr>
              {columns.map((column) => (
                <th
                  key={column.id}
                  scope="col"
                  className={cn(
                    cellPad,
                    ALIGN_CLASS[column.align ?? 'left'],
                    hideBelowClass(column.hideBelow),
                    column.pinned === 'right' &&
                      'sticky right-0 z-10 border-l border-border-subtle bg-paper-3',
                    column.headerClassName,
                  )}
                >
                  {column.header}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {data.map((row, rowIndex) => (
              <tr
                key={rowKey(row, rowIndex)}
                {...(onRowClick !== undefined
                  ? {
                      onClick: () => onRowClick(row, rowIndex),
                      className:
                        'cursor-pointer border-b border-border-subtle transition-colors duration-[var(--dur-quick)] last:border-b-0 hover:bg-chrome-hover',
                    }
                  : {
                      className:
                        'border-b border-border-subtle transition-colors duration-[var(--dur-quick)] last:border-b-0 hover:bg-chrome-hover',
                    })}
              >
                {columns.map((column) => (
                  <td
                    key={column.id}
                    className={cn(
                      cellPad,
                      ALIGN_CLASS[column.align ?? 'left'],
                      column.mono && 'font-mono tabular-nums',
                      column.clip && 'max-w-[16rem] truncate',
                      hideBelowClass(column.hideBelow),
                      column.pinned === 'right' &&
                        'sticky right-0 border-l border-border-subtle bg-paper-2',
                      column.cellClassName,
                    )}
                  >
                    {column.cell(row, rowIndex)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {mobileMode === 'cards' ? (
        <div role="list" className="flex flex-col gap-3 md:hidden">
          {data.map((row, rowIndex) => (
            <article
              key={rowKey(row, rowIndex)}
              role="listitem"
              {...(onRowClick !== undefined ? { onClick: () => onRowClick(row, rowIndex) } : {})}
              className={cn(
                'rounded-[var(--radius-lg)] border border-card-edge bg-paper-2 p-4 text-[length:var(--fs-sm)] text-ink',
                onRowClick !== undefined && 'cursor-pointer hover:bg-chrome-hover',
              )}
            >
              <dl className="flex flex-col gap-2">
                {cardColumns.map((column) => (
                  <div key={column.id} className="flex items-start justify-between gap-3">
                    <dt className="shrink-0 text-[length:var(--fs-xs)] font-medium text-ink-4">
                      {column.mobileLabel ?? column.header}
                    </dt>
                    <dd
                      className={cn(
                        'min-w-0 text-right text-ink',
                        column.mono && 'font-mono tabular-nums',
                        column.clip && 'truncate',
                      )}
                    >
                      {column.cell(row, rowIndex)}
                    </dd>
                  </div>
                ))}
              </dl>
            </article>
          ))}
        </div>
      ) : null}
    </div>
  );
}
