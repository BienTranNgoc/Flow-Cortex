import { useTranslation } from 'react-i18next';

interface EntityPaginationProps {
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly onPageChange: (page: number) => void;
}

type PageSlot = number | 'gap-left' | 'gap-right';

function buildPageSlots(page: number, totalPages: number): PageSlot[] {
  if (totalPages <= 7) {
    return Array.from({ length: totalPages }, (_, index) => index);
  }
  const slots: PageSlot[] = [0];
  const start = Math.max(1, page - 1);
  const end = Math.min(totalPages - 2, page + 1);
  if (start > 1) slots.push('gap-left');
  for (let idx = start; idx <= end; idx += 1) {
    slots.push(idx);
  }
  if (end < totalPages - 2) slots.push('gap-right');
  slots.push(totalPages - 1);
  return slots;
}

export function EntityPagination({
  page,
  pageSize,
  total,
  onPageChange,
}: Readonly<EntityPaginationProps>) {
  const { t } = useTranslation();
  const totalPages = Math.ceil(total / pageSize);
  if (totalPages <= 1) return null;

  const slots = buildPageSlots(page, totalPages);

  return (
    <nav className="entities-pagination" aria-label={t('entities.list.paginationLabel')}>
      <button
        type="button"
        className="entities-button entities-button--sm"
        disabled={page <= 0}
        onClick={() => onPageChange(page - 1)}
      >
        {t('entities.list.prevPage')}
      </button>

      {slots.map((slot) =>
        typeof slot === 'string' ? (
          <span key={slot} className="entities-pagination__gap" aria-hidden="true" />
        ) : (
          <button
            key={slot}
            type="button"
            className="entities-button entities-button--sm entities-pagination__page entities-num"
            aria-label={t('entities.list.pageNumber', { page: slot + 1 })}
            aria-current={slot === page ? 'page' : undefined}
            onClick={() => onPageChange(slot)}
          >
            {slot + 1}
          </button>
        ),
      )}

      <button
        type="button"
        className="entities-button entities-button--sm"
        disabled={page >= totalPages - 1}
        onClick={() => onPageChange(page + 1)}
      >
        {t('entities.list.nextPage')}
      </button>
    </nav>
  );
}
