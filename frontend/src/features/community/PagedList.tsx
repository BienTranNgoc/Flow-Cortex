import type { InfiniteData, UseInfiniteQueryResult } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';

interface PagedListProps<T> {
  readonly query: UseInfiniteQueryResult<InfiniteData<{ readonly items: readonly T[] }>>;
  readonly label: string;
  readonly empty: string;
  readonly keyOf: (item: T) => string;
  readonly render: (item: T) => ReactNode;
}

/** A cursor-paged list with its loading, empty and error states and a button for the next page. */
export function PagedList<T>({ query, label, empty, keyOf, render }: PagedListProps<T>) {
  const { t } = useTranslation();
  if (query.isPending) {
    return (
      <BusyRegion label={t('community.list.loading')}>
        <Skeleton shape="row" count={3} />
      </BusyRegion>
    );
  }
  const items = (query.data?.pages ?? []).flatMap((page) => page.items);
  if (query.isError && items.length === 0) {
    return (
      <StatusBlock
        kind="error"
        message={t('community.list.failed')}
        action={{ label: t('common.state.retry'), onClick: () => void query.refetch() }}
      />
    );
  }
  if (items.length === 0) return <p className="community-list__empty">{empty}</p>;
  return (
    <>
      <ul className="community-list" aria-label={label}>
        {items.map((item) => (
          <li key={keyOf(item)} className="community-list__item">
            {render(item)}
          </li>
        ))}
      </ul>
      {query.isFetchNextPageError && (
        <p role="alert" className="form-error">
          {t('community.list.failed')}
        </p>
      )}
      {query.hasNextPage && (
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          disabled={query.isFetchingNextPage}
          aria-busy={query.isFetchingNextPage}
          onClick={() => void query.fetchNextPage()}
        >
          {t(query.isFetchingNextPage ? 'community.list.loading' : 'community.list.more')}
        </button>
      )}
    </>
  );
}
