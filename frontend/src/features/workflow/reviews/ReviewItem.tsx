import {
  ReportRequestReason,
  type ReviewImageResponse,
  type ReviewListItemResponse,
} from '@flow-cortex/api-client';
import { CheckCircle, Flag, MagnifyingGlassPlus, Star, ThumbsUp } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../../app/LazyDialog';
import { formatDateTime, formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ReviewLightbox } from './ReviewLightbox';
import { useHelpful, useReportReview } from './useReviews';

const loadReportDialog = () =>
  import('./ReportDialog').then((module) => ({
    default: module.ReportDialog<ReportRequestReason>,
  }));

const REASONS = Object.values(ReportRequestReason);
const REVIEW_DATE = { dateStyle: 'medium' } as const;

function initialsOf(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  const first = parts.at(0);
  if (!first) return '?';
  const last = parts.at(-1);
  if (parts.length === 1 || !last) return first.slice(0, 2).toUpperCase();
  return `${first.charAt(0)}${last.charAt(0)}`.toUpperCase();
}

/** A rating as stars, read out as one phrase. */
export function Stars({ rating, size = 16 }: Readonly<{ rating: number; size?: number }>) {
  const { t } = useTranslation();
  return (
    <span className="review-rating">
      <span className="visually-hidden">{t('reviews.stars', { count: rating })}</span>
      {[1, 2, 3, 4, 5].map((value) => (
        <Star
          key={value}
          size={size}
          weight={value <= rating ? 'fill' : 'regular'}
          className={value <= rating ? 'review-star--filled' : 'review-star--empty'}
          aria-hidden="true"
        />
      ))}
    </span>
  );
}

export function ReviewImages({ images }: Readonly<{ images: readonly ReviewImageResponse[] }>) {
  const { t } = useTranslation();
  const [lightboxIndex, setLightboxIndex] = useState<number | null>(null);
  if (images.length === 0) return null;
  return (
    <>
      <ul className="review-images">
        {images.map((image, index) => (
          <li key={image.id}>
            <button
              type="button"
              className="review-images__trigger"
              aria-label={t('reviews.lightbox.openImage', { n: index + 1 })}
              onClick={() => setLightboxIndex(index)}
            >
              <img src={image.url} alt={t('reviews.imageAlt', { n: index + 1 })} loading="lazy" />
              <span className="review-images__zoom" aria-hidden="true">
                <MagnifyingGlassPlus size={12} />
              </span>
            </button>
          </li>
        ))}
      </ul>
      <ReviewLightbox
        images={images}
        initialIndex={lightboxIndex ?? 0}
        open={lightboxIndex !== null}
        onClose={() => setLightboxIndex(null)}
      />
    </>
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
      <div className="review-item__header">
        <span className="review-avatar" aria-hidden="true">
          {initialsOf(author)}
        </span>
        <div className="review-item__meta">
          <div className="review-item__head">
            <strong>{author}</strong>
            {review.mine && <span className="review-badge review-badge--you">{t('reviews.you')}</span>}
            <span className="review-badge review-badge--verified">
              <CheckCircle size={13} weight="fill" aria-hidden="true" />
              {t('reviews.verifiedRun')}
            </span>
          </div>
          <div className="review-item__sub">
            <Stars rating={review.rating} size={14} />
            <span className="review-hint" aria-hidden="true">
              ·
            </span>
            <time className="review-hint" dateTime={review.updatedAt}>
              {formatDateTime(review.updatedAt, locale, REVIEW_DATE)}
            </time>
          </div>
        </div>
      </div>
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
            className="review-action-btn"
            aria-pressed={review.helpfulByMe}
            aria-label={t('reviews.helpful.named', { name: author, count: review.helpfulCount })}
            aria-disabled={helpful.isPending || undefined}
            onClick={() => {
              if (!helpful.isPending) {
                helpful.mutate({ reviewId: review.id, helpful: !review.helpfulByMe });
              }
            }}
          >
            <ThumbsUp size={14} weight={review.helpfulByMe ? 'fill' : 'regular'} aria-hidden="true" />
            <span>{t('reviews.helpful.button', { n: formatNumber(review.helpfulCount, locale) })}</span>
          </button>
          <button
            type="button"
            className="review-ghost-btn"
            aria-label={t('reviews.report.review', { name: author })}
            onClick={() => {
              if (!report.isSuccess) report.reset();
              setReporting(true);
            }}
          >
            <Flag size={13} aria-hidden="true" />
            <span>{t('reviews.report.open')}</span>
          </button>
        </div>
      )}
      {helpful.isError && (
        <p className="review-error" role="alert">
          {problemDetailOf(helpful.error) ?? t('reviews.helpful.failed')}
        </p>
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
