import { useEffect, useState, type KeyboardEvent } from 'react';

export interface PaginationLabels {
  /** Accessible name for `<nav aria-label="...">`. */
  readonly nav: string;
  /** Total item count label on the left, e.g. "Total 4,820 users". */
  readonly summary: string;
  /** Label for the previous-page button. */
  readonly previous: string;
  /** Label for the next-page button. */
  readonly next: string;
  /** Word before the page number input, e.g. "Page" / "Trang". */
  readonly pagePrefix: string;
  /** `aria-label` for the page number input. */
  readonly pageInput: string;
}

export interface PaginationProps {
  /** Current page (1-indexed, >= 1). */
  readonly page: number;
  /** Total number of pages (>= 1). */
  readonly totalPages: number;
  readonly labels: PaginationLabels;
  /** Called with the next 1-indexed page when navigating via buttons or page input. */
  readonly onPageChange: (nextPage: number) => void;
  /** Optionally disables all controls while loading. */
  readonly disabled?: boolean;
  readonly className?: string;
}

/**
 * Shared pagination bar with integrated jump-to-page input.
 * Uses `aria-disabled` on buttons so keyboard focus is preserved when reaching page 1 or the last page.
 */
export function Pagination({
  page,
  totalPages,
  labels,
  onPageChange,
  disabled = false,
  className,
}: Readonly<PaginationProps>) {
  const safeTotal = Math.max(1, totalPages);
  const safePage = Math.min(safeTotal, Math.max(1, page));
  const [draft, setDraft] = useState(String(safePage));

  useEffect(() => {
    setDraft(String(safePage));
  }, [safePage]);

  const hasPrevious = !disabled && safePage > 1;
  const hasNext = !disabled && safePage < safeTotal;
  const isSinglePage = safeTotal <= 1;

  const commitDraft = () => {
    if (disabled || isSinglePage) {
      setDraft(String(safePage));
      return;
    }
    const trimmed = draft.trim();
    if (!/^-?\d+$/.test(trimmed)) {
      setDraft(String(safePage));
      return;
    }
    const parsed = Number.parseInt(trimmed, 10);
    if (Number.isNaN(parsed)) {
      setDraft(String(safePage));
      return;
    }
    const target = Math.min(safeTotal, Math.max(1, parsed));
    setDraft(String(target));
    if (target !== safePage) {
      onPageChange(target);
    }
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter') {
      event.preventDefault();
      commitDraft();
    } else if (event.key === 'Escape') {
      event.preventDefault();
      setDraft(String(safePage));
      event.currentTarget.blur();
    }
  };

  return (
    <nav
      aria-label={labels.nav}
      className={className ? `cortex-pagination ${className}` : 'cortex-pagination'}
    >
      <span className="cortex-pagination__summary">{labels.summary}</span>

      <div className="cortex-pagination__controls">
        <button
          type="button"
          className="cortex-pagination__btn"
          aria-disabled={!hasPrevious}
          onClick={() => hasPrevious && onPageChange(safePage - 1)}
        >
          <span aria-hidden="true">‹</span>
          <span>{labels.previous}</span>
        </button>

        <div className="cortex-pagination__jump">
          <span className="cortex-pagination__prefix">{labels.pagePrefix}</span>
          <input
            type="text"
            inputMode="numeric"
            pattern="[0-9]*"
            className="cortex-pagination__input"
            aria-label={labels.pageInput}
            value={draft}
            readOnly={disabled || isSinglePage}
            aria-disabled={disabled || isSinglePage ? 'true' : undefined}
            onChange={(event) => setDraft(event.target.value)}
            onBlur={commitDraft}
            onKeyDown={handleKeyDown}
          />
          <span className="cortex-pagination__total">/ {safeTotal}</span>
        </div>

        <button
          type="button"
          className="cortex-pagination__btn"
          aria-disabled={!hasNext}
          onClick={() => hasNext && onPageChange(safePage + 1)}
        >
          <span>{labels.next}</span>
          <span aria-hidden="true">›</span>
        </button>
      </div>
    </nav>
  );
}
