import { ListWorkflowReviewsSort, type ReviewSummaryResponse } from '@flow-cortex/api-client';
import { ArrowRight, ArrowUp, Lock, PencilSimple, Star, X } from '@phosphor-icons/react';
import { useId, useRef, useState, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { LazyDialog } from '../../../app/LazyDialog';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { useModalDialog } from '../../../lib/useModalDialog';
import type { WorkflowSlotProps } from '../detailSlots/slotProps';
import { ReviewForm } from './ReviewForm';
import { ReviewImages, ReviewItem, Stars } from './ReviewItem';
import { useDeleteReview, useMyReview, useReviewList, useReviewSummary } from './useReviews';
import { useWorkflowQuery } from '../useWorkflows';
import './reviews.css';

const loadConfirmDialog = () =>
  import('../../drive/shared/ConfirmDialog').then((module) => ({ default: module.ConfirmDialog }));

const SORTS = Object.values(ListWorkflowReviewsSort);
const STARS = [5, 4, 3, 2, 1] as const;

type ModalMode = 'closed' | 'view' | 'write';

/** Compact 1-row summary bar on the workflow page; opens the full 2-column reviews modal. */
export function WorkflowReviews({
  workflow,
  emphasizeWrite = false,
}: Readonly<Pick<WorkflowSlotProps, 'workflow'> & { emphasizeWrite?: boolean }>) {
  const { t } = useTranslation();
  const headingId = useId();
  const [modalMode, setModalMode] = useState<ModalMode>('closed');
  const isVisible = Boolean(workflow.id && workflow.visibility !== 'private');
  const workflowId = workflow.id ?? '';
  const summaryQuery = useReviewSummary(workflowId, isVisible);

  if (!isVisible) return null;

  const summary = summaryQuery.data;
  const total = summary?.total ?? 0;
  const locale = activeLocale();
  const formattedAvg = formatNumber(summary?.average ?? 0, locale, {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1,
  });

  const handleScrollToRun = () => {
    setModalMode('closed');
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  return (
    <section className="reviews" aria-labelledby={headingId}>
      <h2 id={headingId} className="visually-hidden">
        {t('reviews.heading')}
      </h2>
      <div className="reviews-bar">
        {summaryQuery.isError ? (
          <div className="reviews-bar__error">
            <span className="review-hint">
              {problemDetailOf(summaryQuery.error) ?? t('reviews.bar.loadError')}
            </span>
            <button
              type="button"
              className="review-secondary-btn"
              onClick={() => void summaryQuery.refetch()}
            >
              {t('common.state.retry')}
            </button>
          </div>
        ) : (
          <div className="reviews-bar__summary">
            <Star
              size={16}
              weight={total > 0 ? 'fill' : 'regular'}
              className={total > 0 ? 'review-star--filled' : 'review-star--empty'}
              aria-hidden="true"
            />
            <strong className="reviews-bar__score">{formattedAvg}</strong>
            <span className="review-hint" aria-hidden="true">
              ·
            </span>
            <span className="review-hint">
              {total > 0
                ? t('reviews.count', { count: total, n: formatNumber(total, locale) })
                : t('reviews.bar.empty')}
            </span>
          </div>
        )}
        <div className="reviews-bar__actions">
          {!workflow.owned && summary?.canReview && (
            <button
              type="button"
              className={
                emphasizeWrite ? 'cortex-btn cortex-btn--primary reviews-bar__write' : 'review-ghost-btn'
              }
              onClick={() => setModalMode('write')}
            >
              {emphasizeWrite && <PencilSimple size={14} aria-hidden="true" />}
              <span>{t('reviews.mine.write')}</span>
            </button>
          )}
          <button
            type="button"
            className="reviews-bar__open"
            onClick={() => setModalMode('view')}
          >
            <span>{t('reviews.bar.viewAll')}</span>
            <ArrowRight size={14} aria-hidden="true" />
          </button>
        </div>
      </div>

      <ReviewsModal
        open={modalMode !== 'closed'}
        workflowId={workflowId}
        owned={Boolean(workflow.owned)}
        summary={summary}
        startWriting={modalMode === 'write'}
        onClose={() => setModalMode('closed')}
        onScrollToRun={handleScrollToRun}
      />
    </section>
  );
}

/** Shows the compact reviews bar after a run finishes, emphasizing the review CTA. */
export function CompletedRunReviews({ workflowId }: Readonly<{ workflowId: string }>) {
  const workflowQuery = useWorkflowQuery(workflowId);
  if (!workflowQuery.data) return null;
  return <WorkflowReviews workflow={workflowQuery.data} emphasizeWrite />;
}

interface ReviewsModalContentProps {
  readonly workflowId: string;
  readonly owned: boolean;
  readonly summary: ReviewSummaryResponse | undefined;
  readonly startWriting: boolean;
  readonly titleId: string;
  readonly closeRef: RefObject<HTMLButtonElement>;
  readonly onClose: () => void;
  readonly onScrollToRun: () => void;
}

interface ReviewsModalProps extends Omit<ReviewsModalContentProps, 'titleId' | 'closeRef'> {
  readonly open: boolean;
}

/** The content is mounted only while open, so filters and the form start fresh and nothing loads before. */
function ReviewsModal({ open, onClose, ...content }: Readonly<ReviewsModalProps>) {
  const titleId = useId();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, closeRef);
  // Text selected in the form and released on the backdrop also ends in a click on the dialog; it must not close.
  const pressedBackdrop = useRef(false);

  return (
    <dialog
      ref={dialogRef}
      className="reviews-modal"
      aria-labelledby={titleId}
      // The cancel of the file picker and of dialogs opened inside this one arrives here too; only its own counts.
      onCancel={(event) => {
        if (event.target !== event.currentTarget) return;
        event.preventDefault();
        onClose();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={(event) => {
        if (open && event.target === event.currentTarget) onClose();
      }}
      onPointerDown={(event) => {
        pressedBackdrop.current = event.target === event.currentTarget;
      }}
      onClick={(event) => {
        if (pressedBackdrop.current && event.target === event.currentTarget) onClose();
      }}
    >
      {open && (
        <ReviewsModalContent {...content} titleId={titleId} closeRef={closeRef} onClose={onClose} />
      )}
    </dialog>
  );
}

function ReviewsModalContent({
  workflowId,
  owned,
  summary,
  startWriting,
  titleId,
  closeRef,
  onClose,
  onScrollToRun,
}: Readonly<ReviewsModalContentProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [ratingFilter, setRatingFilter] = useState<number | null>(null);
  const total = summary?.total ?? 0;

  const toggleStar = (star: number) => {
    setRatingFilter((current) => (current === star ? null : star));
  };

  return (
    <div className="reviews-modal__card">
      <div className="reviews-modal__head">
        <div className="reviews-modal__title">
          <h2 id={titleId}>{t('reviews.heading')}</h2>
          <span className="review-count-pill">
            {t('reviews.count', { count: total, n: formatNumber(total, locale) })}
          </span>
        </div>
        <button
          ref={closeRef}
          type="button"
          className="review-icon-btn"
          aria-label={t('reviews.close')}
          onClick={onClose}
        >
          <X size={16} aria-hidden="true" />
        </button>
      </div>

      <div className="reviews-modal__grid">
        <div className="reviews-modal__left">
          <ReviewSummaryPanel
            summary={summary}
            activeRating={ratingFilter}
            onToggleRating={toggleStar}
          />
          {!owned && (
            <>
              <hr className="review-divider" />
              <MyReview
                workflowId={workflowId}
                canReview={summary?.canReview ?? true}
                startWriting={startWriting}
                onScrollToRun={onScrollToRun}
              />
            </>
          )}
        </div>
        <div className="reviews-modal__right">
          <ReviewList
            workflowId={workflowId}
            totalReviews={total}
            rating={ratingFilter}
            onClearRating={() => setRatingFilter(null)}
          />
        </div>
      </div>
    </div>
  );
}

interface ReviewSummaryPanelProps {
  readonly summary: ReviewSummaryResponse | undefined;
  readonly activeRating: number | null;
  readonly onToggleRating: (star: number) => void;
}

function ReviewSummaryPanel({
  summary,
  activeRating,
  onToggleRating,
}: Readonly<ReviewSummaryPanelProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const total = summary?.total ?? 0;
  const average = summary?.average ?? 0;

  return (
    <div className="review-summary">
      <div className="review-summary__hero">
        <span
          className={
            total > 0 ? 'review-summary__score' : 'review-summary__score review-summary__score--empty'
          }
        >
          {formatNumber(average, locale, {
            minimumFractionDigits: 1,
            maximumFractionDigits: 1,
          })}
        </span>
        <div className="review-summary__meta">
          <Stars rating={total > 0 ? Math.round(average) : 0} size={18} />
          <p className="review-hint">
            {total > 0
              ? t('reviews.basedOn', { count: total, n: formatNumber(total, locale) })
              : t('reviews.list.empty')}
          </p>
        </div>
      </div>
      <ul className="review-summary__bars">
        {STARS.map((stars) => {
          const count = summary?.distribution[String(stars)] ?? 0;
          const isActive = activeRating === stars;
          return (
            <li key={stars}>
              <button
                type="button"
                className={
                  isActive
                    ? 'review-bar-btn review-bar-btn--active'
                    : 'review-bar-btn'
                }
                aria-pressed={isActive}
                onClick={() => onToggleRating(stars)}
              >
                <span className="review-bar-btn__label">{t('reviews.stars', { count: stars })}</span>
                <meter
                  min={0}
                  max={Math.max(total, 1)}
                  value={count}
                  aria-label={t('reviews.stars', { count: stars })}
                />
                <span className="review-bar-btn__count">{formatNumber(count, locale)}</span>
              </button>
            </li>
          );
        })}
      </ul>
      {total > 0 && <p className="review-hint">{t('reviews.bar.filterHint')}</p>}
    </div>
  );
}

interface MyReviewProps {
  readonly workflowId: string;
  readonly canReview: boolean;
  readonly startWriting: boolean;
  readonly onScrollToRun: () => void;
}

function MyReview({
  workflowId,
  canReview,
  startWriting,
  onScrollToRun,
}: Readonly<MyReviewProps>) {
  const { t } = useTranslation();
  const mine = useMyReview(workflowId, true);
  const remove = useDeleteReview(workflowId);
  const [editing, setEditing] = useState(startWriting);
  const [confirming, setConfirming] = useState(false);
  const [status, setStatus] = useState<'saved' | 'deleted' | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const review = mine.data;

  const finish = (next: 'saved' | 'deleted' | null) => {
    setEditing(false);
    setConfirming(false);
    setStatus(next);
    headingRef.current?.focus();
  };

  return (
    <div className={editing ? 'review-mine review-mine--editing' : 'review-mine'}>
      <h3 ref={headingRef} tabIndex={-1}>
        {t('reviews.mine.heading')}
      </h3>
      {mine.isPending && (
        <BusyRegion label={t('reviews.mine.loading')}>
          <Skeleton shape="row" />
        </BusyRegion>
      )}
      {mine.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(mine.error) ?? t('reviews.mine.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void mine.refetch() }}
        />
      )}
      {review !== undefined && editing && (
        <ReviewForm
          workflowId={workflowId}
          review={review}
          onDone={() => finish('saved')}
          onCancel={() => finish(null)}
        />
      )}
      {review === null && !editing && (
        <MyReviewEmptyPrompt
          canReview={canReview}
          onStartWrite={() => {
            setStatus(null);
            setEditing(true);
          }}
          onScrollToRun={onScrollToRun}
        />
      )}
      {review && !editing && (
        <div className="review-mine__existing">
          <Stars rating={review.rating} />
          {review.body && <p className="review-item__body">{review.body}</p>}
          <ReviewImages images={review.images} />
          <div className="review-actions">
            <button
              type="button"
              className="review-secondary-btn"
              onClick={() => {
                setStatus(null);
                setEditing(true);
              }}
            >
              {t('reviews.mine.edit')}
            </button>
            <button
              type="button"
              className="review-ghost-btn"
              onClick={() => {
                remove.reset();
                setStatus(null);
                setConfirming(true);
              }}
            >
              {t('reviews.mine.delete')}
            </button>
          </div>
        </div>
      )}
      <output className="review-hint">{status && t(`reviews.mine.${status}`)}</output>
      <LazyDialog open={confirming} load={loadConfirmDialog} onClose={() => setConfirming(false)}>
        {(ConfirmDialog) => (
          <ConfirmDialog
            open={confirming}
            title={t('reviews.mine.deleteTitle')}
            message={t('reviews.mine.deleteMessage')}
            confirmLabel={t('reviews.mine.delete')}
            busyLabel={t('reviews.mine.deleting')}
            error={
              remove.isError
                ? (problemDetailOf(remove.error) ?? t('reviews.mine.deleteFailed'))
                : null
            }
            busy={remove.isPending}
            onCancel={() => setConfirming(false)}
            onConfirm={() => remove.mutate(undefined, { onSuccess: () => finish('deleted') })}
          />
        )}
      </LazyDialog>
    </div>
  );
}

function MyReviewEmptyPrompt({
  canReview,
  onStartWrite,
  onScrollToRun,
}: Readonly<{
  canReview: boolean;
  onStartWrite: () => void;
  onScrollToRun: () => void;
}>) {
  const { t } = useTranslation();
  if (!canReview) {
    return (
      <>
        <p className="review-hint">{t('reviews.mine.hint')}</p>
        <button type="button" className="review-locked-btn" disabled>
          <Lock size={14} aria-hidden="true" />
          <span>{t('reviews.mine.write')}</span>
        </button>
        <button type="button" className="review-run-link" onClick={onScrollToRun}>
          <ArrowUp size={13} aria-hidden="true" />
          <span>{t('reviews.mine.runFirst')}</span>
        </button>
      </>
    );
  }
  return (
    <>
      <p className="review-hint">{t('reviews.mine.eligibleHint')}</p>
      <button type="button" className="cortex-btn cortex-btn--primary review-write-btn" onClick={onStartWrite}>
        <PencilSimple size={15} aria-hidden="true" />
        <span>{t('reviews.mine.write')}</span>
      </button>
    </>
  );
}

interface ReviewListProps {
  readonly workflowId: string;
  readonly totalReviews: number;
  readonly rating: number | null;
  readonly onClearRating: () => void;
}

function ReviewList({
  workflowId,
  totalReviews,
  rating,
  onClearRating,
}: Readonly<ReviewListProps>) {
  const { t } = useTranslation();
  const [sort, setSort] = useState<ListWorkflowReviewsSort>('newest');
  const [withComment, setWithComment] = useState(false);
  const [withImages, setWithImages] = useState(false);
  const reviews = useReviewList(workflowId, { sort, rating, withComment, withImages }, true);
  const sortId = useId();
  const items = reviews.data?.items ?? [];
  const hasFilters = rating !== null || withComment || withImages;
  const retry = () =>
    void (reviews.isFetchNextPageError ? reviews.fetchNextPage() : reviews.refetch());

  const clearAllFilters = () => {
    onClearRating();
    setWithComment(false);
    setWithImages(false);
  };

  const showToolbar = items.length > 0 || hasFilters || totalReviews > 0;

  return (
    <div className="review-list-panel">
      {showToolbar && (
        <div className="review-toolbar">
          <fieldset className="review-chips">
            <legend className="visually-hidden">{t('reviews.list.filters')}</legend>
            <button
              type="button"
              className={hasFilters ? 'review-chip' : 'review-chip review-chip--active'}
              aria-pressed={!hasFilters}
              onClick={clearAllFilters}
            >
              {t('reviews.list.all')}
            </button>
            {rating !== null && (
              <button
                type="button"
                className="review-chip review-chip--star"
                aria-pressed="true"
                onClick={onClearRating}
              >
                <span>{t('reviews.stars', { count: rating })}</span>
                <X size={12} aria-hidden="true" />
              </button>
            )}
            <button
              type="button"
              className={withComment ? 'review-chip review-chip--active' : 'review-chip'}
              aria-pressed={withComment}
              onClick={() => setWithComment((current) => !current)}
            >
              {t('reviews.list.withComment')}
            </button>
            <button
              type="button"
              className={withImages ? 'review-chip review-chip--active' : 'review-chip'}
              aria-pressed={withImages}
              onClick={() => setWithImages((current) => !current)}
            >
              {t('reviews.list.withImages')}
            </button>
          </fieldset>
          <div className="review-sort">
            <label htmlFor={sortId} className="visually-hidden">
              {t('reviews.list.sort')}
            </label>
            <select
              id={sortId}
              className="review-sort__select"
              aria-label={t('reviews.list.sort')}
              value={sort}
              onChange={(event) => setSort(event.target.value as ListWorkflowReviewsSort)}
            >
              {SORTS.map((value) => (
                <option key={value} value={value}>
                  {t(`reviews.list.${value}`)}
                </option>
              ))}
            </select>
          </div>
        </div>
      )}
      {reviews.isPending && (
        <BusyRegion label={t('reviews.list.loading')}>
          <Skeleton shape="row" count={2} />
        </BusyRegion>
      )}
      {reviews.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(reviews.error) ?? t('reviews.list.loadError')}
          action={{ label: t('common.state.retry'), onClick: retry }}
        />
      )}
      {reviews.isSuccess && items.length === 0 && (
        <ReviewEmptyState hasFilters={hasFilters} onClearFilters={clearAllFilters} />
      )}
      {items.length > 0 && (
        <ul className="review-list">
          {items.map((review) => (
            <ReviewItem key={review.id} workflowId={workflowId} review={review} />
          ))}
        </ul>
      )}
      {reviews.hasNextPage && !reviews.isError && (
        <div className="review-list__more">
          <button
            type="button"
            className="review-secondary-btn"
            disabled={reviews.isFetchingNextPage}
            onClick={() => void reviews.fetchNextPage()}
          >
            {t('reviews.list.more')}
          </button>
        </div>
      )}
    </div>
  );
}

function ReviewEmptyState({
  hasFilters,
  onClearFilters,
}: Readonly<{ hasFilters: boolean; onClearFilters: () => void }>) {
  const { t } = useTranslation();
  return (
    <div className="review-empty">
      <span className="review-empty__icon" aria-hidden="true">
        <Star size={24} />
      </span>
      <p className="review-empty__title">
        {t(hasFilters ? 'reviews.list.noMatch' : 'reviews.list.emptyTitle')}
      </p>
      {!hasFilters && <p className="review-empty__desc">{t('reviews.list.emptyDesc')}</p>}
      {hasFilters && (
        <button type="button" className="review-secondary-btn" onClick={onClearFilters}>
          {t('reviews.list.clearFilters')}
        </button>
      )}
    </div>
  );
}
