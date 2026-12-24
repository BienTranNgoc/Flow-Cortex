import type { ReviewResponse } from '@flow-cortex/api-client';
import { Image as ImageIcon, Star, X } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import {
  MAX_REVIEW_IMAGES,
  REVIEW_IMAGE_MAX_MB,
  useReviewImages,
  type ImageProblem,
} from './useReviewImages';
import { useSaveReview } from './useReviews';

const STARS = [1, 2, 3, 4, 5] as const;
const BODY_MAX = 5000;

interface ReviewFormProps {
  readonly workflowId: string;
  /** The review being edited, or null for a first one. */
  readonly review: ReviewResponse | null;
  readonly onDone: () => void;
  readonly onCancel: () => void;
}

/** Stars, an optional comment and up to five images. */
export function ReviewForm({ workflowId, review, onDone, onCancel }: Readonly<ReviewFormProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const save = useSaveReview(workflowId);
  const images = useReviewImages(workflowId, review?.images ?? []);
  const [rating, setRating] = useState<number | null>(review?.rating ?? null);
  const [body, setBody] = useState(review?.body ?? '');
  const [missing, setMissing] = useState(false);
  const firstStar = useRef<HTMLInputElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const uploadBtn = useRef<HTMLButtonElement>(null);
  const name = useId();
  const bodyId = useId();
  const fileId = useId();
  const hintId = useId();
  const missingId = useId();

  useEffect(() => firstStar.current?.focus(), []);

  const problemText = (problem: ImageProblem) =>
    'text' in problem
      ? problem.text
      : t(`reviews.form.image.${problem.key}`, {
          name: problem.name,
          max: problem.key === 'size' ? REVIEW_IMAGE_MAX_MB : MAX_REVIEW_IMAGES,
        });

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (save.isPending || images.uploading) return;
    if (rating === null) {
      setMissing(true);
      firstStar.current?.focus();
      return;
    }
    save.mutate({ rating, body: body.trim() || null, images: images.ids }, { onSuccess: onDone });
  };

  const atLimit = images.images.length >= MAX_REVIEW_IMAGES;

  return (
    <form
      className="review-form"
      onSubmit={submit}
      noValidate
      aria-label={t('reviews.form.label')}
    >
      <fieldset className="review-stars" aria-describedby={missing ? missingId : undefined}>
        <legend className="visually-hidden">{t('reviews.form.rating')}</legend>
        <div className="review-stars__row">
          {STARS.map((value) => (
            <label key={value}>
              <input
                ref={value === 1 ? firstStar : undefined}
                type="radio"
                name={name}
                value={value}
                checked={rating === value}
                onChange={() => {
                  setRating(value);
                  setMissing(false);
                }}
              />
              <Star
                size={24}
                weight={rating !== null && value <= rating ? 'fill' : 'regular'}
                aria-hidden="true"
              />
              <span className="visually-hidden">{t('reviews.stars', { count: value })}</span>
            </label>
          ))}
          {rating !== null && (
            <span className="review-stars__label">{t('reviews.stars', { count: rating })}</span>
          )}
        </div>
      </fieldset>
      {missing && (
        <p id={missingId} className="review-error" role="alert">
          {t('reviews.form.ratingMissing')}
        </p>
      )}
      <div className="review-form__field">
        <label htmlFor={bodyId}>{t('reviews.form.body')}</label>
        <textarea
          id={bodyId}
          className="review-textarea"
          rows={4}
          maxLength={BODY_MAX}
          value={body}
          onChange={(event) => setBody(event.target.value)}
        />
        <span className="review-hint">
          {t('reviews.form.charCount', {
            count: formatNumber(body.length, locale),
            max: formatNumber(BODY_MAX, locale),
          })}
        </span>
      </div>
      <div className="review-form__field">
        <label className="visually-hidden" htmlFor={fileId}>
          {t('reviews.form.images')}
        </label>
        <input
          ref={fileInput}
          id={fileId}
          type="file"
          hidden
          multiple
          accept="image/jpeg,image/png,image/webp"
          disabled={atLimit}
          onChange={(event) => {
            images.add([...(event.target.files ?? [])]);
            event.target.value = '';
          }}
        />
        <button
          ref={uploadBtn}
          type="button"
          className="review-upload-btn"
          disabled={atLimit}
          aria-describedby={hintId}
          onClick={() => fileInput.current?.click()}
        >
          <ImageIcon size={16} aria-hidden="true" />
          <span>
            {t('reviews.form.addImages', {
              count: images.images.length,
              max: MAX_REVIEW_IMAGES,
            })}
          </span>
        </button>
        <p id={hintId} className="review-hint">
          {t('reviews.form.imagesHint', { count: MAX_REVIEW_IMAGES, max: REVIEW_IMAGE_MAX_MB })}
        </p>
      </div>
      {images.images.length > 0 && (
        <ul className="review-images review-images--compact">
          {images.images.map((image, index) => (
            <li key={image.localId} aria-busy={image.id === null || undefined}>
              <img src={image.url} alt={t('reviews.imageAlt', { n: index + 1 })} />
              <button
                type="button"
                className="review-images__remove"
                aria-label={t('reviews.form.removeImage', { n: index + 1 })}
                onClick={() => {
                  images.remove(image.localId);
                  uploadBtn.current?.focus();
                }}
              >
                <X size={12} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      {images.uploading && <output className="review-hint">{t('reviews.form.uploading')}</output>}
      {images.problem && (
        <p className="review-error" role="alert">
          {problemText(images.problem)}
        </p>
      )}
      {save.isError && (
        <p className="review-error" role="alert">
          {problemDetailOf(save.error) ?? t('reviews.form.failed')}
        </p>
      )}
      <div className="review-form__actions">
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary"
          disabled={save.isPending || images.uploading}
          aria-busy={save.isPending || undefined}
        >
          {t(save.isPending ? 'reviews.form.saving' : 'reviews.form.save')}
        </button>
        <button
          type="button"
          className="review-secondary-btn"
          disabled={save.isPending}
          onClick={onCancel}
        >
          {t('reviews.cancel')}
        </button>
      </div>
    </form>
  );
}
