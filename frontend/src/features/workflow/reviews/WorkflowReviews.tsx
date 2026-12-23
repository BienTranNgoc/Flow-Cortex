import { ListWorkflowReviewsSort } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { LazyDialog } from '../../../app/LazyDialog';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import type { WorkflowSlotProps } from '../detailSlots/slotProps';
import { ReviewForm } from './ReviewForm';
import { ReviewImages, ReviewItem, Stars } from './ReviewItem';
import { useDeleteReview, useMyReview, useReviewList, useReviewSummary } from './useReviews';
import './reviews.css';

const loadConfirmDialog = () =>
  import('../../drive/shared/ConfirmDialog').then((module) => ({ default: module.ConfirmDialog }));

const SORTS = Object.values(ListWorkflowReviewsSort);
const STARS = [5, 4, 3, 2, 1] as const;

/** Reviews of a workflow other members can open; a private one has nobody to review it. */
export function WorkflowReviews({ workflow }: Readonly<Pick<WorkflowSlotProps, 'workflow'>>) {
  const { t } = useTranslation();
  const headingId = useId();
  if (!workflow.id || workflow.visibility === 'private') return null;
  return (
    <section className="reviews" aria-labelledby={headingId}>
      <h2 id={headingId}>{t('reviews.heading')}</h2>
      <ReviewSummary workflowId={workflow.id} />
      {!workflow.owned && <MyReview workflowId={workflow.id} />}
      <ReviewList workflowId={workflow.id} />
    </section>
  );
}

function ReviewSummary({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const summary = useReviewSummary(workflowId).data;
  const locale = activeLocale();
  // The list below reports its own failure, so a missing summary stays silent.
  if (!summary || summary.total === 0) return null;
  return (
    <div className="review-summary">
      <p>
        {t('reviews.summary', {
          count: summary.total,
          n: formatNumber(summary.total, locale),
          average: formatNumber(summary.average ?? 0, locale, {
            minimumFractionDigits: 1,
            maximumFractionDigits: 1,
          }),
        })}
      </p>
      <ul>
        {STARS.map((stars) => {
          const count = summary.distribution[String(stars)] ?? 0;
          return (
            <li key={stars}>
              <span>{t('reviews.stars', { count: stars })}</span>
              <meter
                min={0}
                max={summary.total}
                value={count}
                aria-label={t('reviews.stars', { count: stars })}
              />
              <span>{formatNumber(count, locale)}</span>
            </li>
          );
        })}
      </ul>
    </div>
  );
}

function MyReview({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const mine = useMyReview(workflowId, true);
  const remove = useDeleteReview(workflowId);
  const [editing, setEditing] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [status, setStatus] = useState<'saved' | 'deleted' | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const review = mine.data;

  const finish = (next: 'saved' | 'deleted' | null) => {
    setEditing(false);
    setConfirming(false);
    setStatus(next);
    // The form or the button that was used is gone, so focus goes to the block it was in.
    headingRef.current?.focus();
  };

  return (
    <div className="review-mine">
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
        <>
          <p className="review-hint">{t('reviews.mine.hint')}</p>
          <button
            type="button"
            onClick={() => {
              setStatus(null);
              setEditing(true);
            }}
          >
            {t('reviews.mine.write')}
          </button>
        </>
      )}
      {review && !editing && (
        <>
          <Stars rating={review.rating} />
          {review.body && <p className="review-item__body">{review.body}</p>}
          <ReviewImages images={review.images} />
          <div className="review-actions">
            <button
              type="button"
              onClick={() => {
                setStatus(null);
                setEditing(true);
              }}
            >
              {t('reviews.mine.edit')}
            </button>
            <button
              type="button"
              onClick={() => {
                remove.reset();
                setStatus(null);
                setConfirming(true);
              }}
            >
              {t('reviews.mine.delete')}
            </button>
          </div>
        </>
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

function ReviewList({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const [sort, setSort] = useState<ListWorkflowReviewsSort>('newest');
  const [rating, setRating] = useState<number | null>(null);
  const reviews = useReviewList(workflowId, { sort, rating });
  const sortId = useId();
  const ratingId = useId();
  const items = reviews.data?.items ?? [];
  const retry = () =>
    void (reviews.isFetchNextPageError ? reviews.fetchNextPage() : reviews.refetch());

  return (
    <>
      {(items.length > 0 || rating !== null) && (
        <div className="review-filters">
          <label htmlFor={sortId}>{t('reviews.list.sort')}</label>
          <select
            id={sortId}
            value={sort}
            onChange={(event) => setSort(event.target.value as ListWorkflowReviewsSort)}
          >
            {SORTS.map((value) => (
              <option key={value} value={value}>
                {t(`reviews.list.${value}`)}
              </option>
            ))}
          </select>
          <label htmlFor={ratingId}>{t('reviews.list.rating')}</label>
          <select
            id={ratingId}
            value={rating ?? ''}
            onChange={(event) =>
              setRating(event.target.value === '' ? null : Number(event.target.value))
            }
          >
            <option value="">{t('reviews.list.allRatings')}</option>
            {STARS.map((stars) => (
              <option key={stars} value={stars}>
                {t('reviews.stars', { count: stars })}
              </option>
            ))}
          </select>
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
        <p className="review-hint">
          {t(rating === null ? 'reviews.list.empty' : 'reviews.list.noMatch')}
        </p>
      )}
      {items.length > 0 && (
        <ul className="review-list">
          {items.map((review) => (
            <ReviewItem key={review.id} workflowId={workflowId} review={review} />
          ))}
        </ul>
      )}
      {reviews.hasNextPage && !reviews.isError && (
        <button
          type="button"
          disabled={reviews.isFetchingNextPage}
          onClick={() => void reviews.fetchNextPage()}
        >
          {t('reviews.list.more')}
        </button>
      )}
    </>
  );
}
