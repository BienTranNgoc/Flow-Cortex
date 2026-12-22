import {
  ReportRequestReason,
  type ReviewImageResponse,
  type ReviewListItemResponse,
} from '@flow-cortex/api-client';
import { Star } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../../app/LazyDialog';
import { formatDateTime, formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { useHelpful, useReportReview } from './useReviews';

const loadReportDialog = () =>
  import('./ReportDialog').then((module) => ({
    default: module.ReportDialog<ReportRequestReason>,
  }));

const REASONS = Object.values(ReportRequestReason);
const REVIEW_DATE = { dateStyle: 'medium' } as const;

/** A rating as stars, read out as one phrase. */
export function Stars({ rating }: Readonly<{ rating: number }>) {
  const { t } = useTranslation();
  return (
    <span className="review-rating">
      <span className="visually-hidden">{t('reviews.stars', { count: rating })}</span>
      {[1, 2, 3, 4, 5].map((value) => (
        <Star key={value} size={16} weight={value <= rating ? 'fill' : 'regular'} aria-hidden="true" />
      ))}
    </span>
  );
}

export function ReviewImages({ images }: Readonly<{ images: readonly ReviewImageResponse[] }>) {
  const { t } = useTranslation();
  if (images.length === 0) return null;
  return (
    <ul className="review-images">
      {images.map((image, index) => (
        <li key={image.id}>
          <a href={image.url} target="_blank" rel="noreferrer">
            <img src={image.url} alt={t('reviews.imageAlt', { n: index + 1 })} loading="lazy" />
          </a>
        </li>
      ))}
    </ul>
  );
}

interface ReviewItemProps {
  readonly workflowId: string;
  readonly review: ReviewListItemResponse;
}

/** One review of the list; the member's own carries no helpful or report button. */
export function ReviewItem({ workflowId, review }: Readonly<ReviewItemProps>) {
  const { t } = useTranslation();
  const helpful = useHelpful(workflowId);
  const report = useReportReview(workflowId, review.id);
  const [reporting, setReporting] = useState(false);
  const locale = activeLocale();
  const author = review.authorName ?? t('reviews.deletedAuthor');

  return (
    <li className="review-item">
      <p className="review-item__head">
        <strong>{author}</strong>
        {review.mine && <span className="review-hint">{t('reviews.you')}</span>}
        <Stars rating={review.rating} />
        <time className="review-hint" dateTime={review.updatedAt}>
          {formatDateTime(review.updatedAt, locale, REVIEW_DATE)}
        </time>
      </p>
      {review.body && <p className="review-item__body">{review.body}</p>}
      <ReviewImages images={review.images} />
      {review.mine ? (
        review.helpfulCount > 0 && (
          <p className="review-hint">
            {t('reviews.helpful.count', {
              count: review.helpfulCount,
              n: formatNumber(review.helpfulCount, locale),
            })}
          </p>
        )
      ) : (
        <div className="review-actions">
          <button
            type="button"
            aria-pressed={review.helpfulByMe}
            aria-label={t('reviews.helpful.named', { name: author, count: review.helpfulCount })}
            aria-disabled={helpful.isPending || undefined}
            onClick={() => {
              if (!helpful.isPending) {
                helpful.mutate({ reviewId: review.id, helpful: !review.helpfulByMe });
              }
            }}
          >
            {t('reviews.helpful.button', { n: formatNumber(review.helpfulCount, locale) })}
          </button>
          <button
            type="button"
            aria-label={t('reviews.report.review', { name: author })}
            onClick={() => {
              if (!report.isSuccess) report.reset();
              setReporting(true);
            }}
          >
            {t('reviews.report.open')}
          </button>
        </div>
      )}
      {helpful.isError && (
        <p role="alert">{problemDetailOf(helpful.error) ?? t('reviews.helpful.failed')}</p>
      )}
      <LazyDialog open={reporting} load={loadReportDialog} onClose={() => setReporting(false)}>
        {(ReportDialog) => (
          <ReportDialog
            open={reporting}
            title={t('reviews.report.review', { name: author })}
            reasons={REASONS}
            pending={report.isPending}
            error={report.error}
            reported={report.isSuccess}
            onSubmit={(body) => report.mutate(body)}
            onClose={() => setReporting(false)}
          />
        )}
      </LazyDialog>
    </li>
  );
}
