import type { ReviewResponse } from '@flow-cortex/api-client';
import { Star, X } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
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
  const save = useSaveReview(workflowId);
  const images = useReviewImages(workflowId, review?.images ?? []);
  const [rating, setRating] = useState<number | null>(review?.rating ?? null);
  const [body, setBody] = useState(review?.body ?? '');
  const [missing, setMissing] = useState(false);
  const firstStar = useRef<HTMLInputElement>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const name = useId();
  const bodyId = useId();
  const fileId = useId();
  const hintId = useId();
  const missingId = useId();

  // The button that opened the form is gone, so the keyboard starts here.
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

  return (
    <form
      className="review-form"
      onSubmit={submit}
      noValidate
      aria-label={t('reviews.form.label')}
    >
      <fieldset className="review-stars" aria-describedby={missing ? missingId : undefined}>
        <legend>{t('reviews.form.rating')}</legend>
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
      </fieldset>
      {missing && (
        <p id={missingId} role="alert">
          {t('reviews.form.ratingMissing')}
        </p>
      )}
      <label htmlFor={bodyId}>{t('reviews.form.body')}</label>
      <textarea
        id={bodyId}
        className="review-textarea"
        rows={4}
        maxLength={BODY_MAX}
        value={body}
        onChange={(event) => setBody(event.target.value)}
      />
      <label htmlFor={fileId}>{t('reviews.form.images')}</label>
      <input
        ref={fileInput}
        id={fileId}
        type="file"
        multiple
        accept="image/jpeg,image/png,image/webp"
        aria-describedby={hintId}
        disabled={images.images.length >= MAX_REVIEW_IMAGES}
        onChange={(event) => {
          images.add([...(event.target.files ?? [])]);
          event.target.value = '';
        }}
      />
      <p id={hintId} className="review-hint">
        {t('reviews.form.imagesHint', { count: MAX_REVIEW_IMAGES, max: REVIEW_IMAGE_MAX_MB })}
      </p>
      {images.images.length > 0 && (
        <ul className="review-images">
          {images.images.map((image, index) => (
            <li key={image.localId} aria-busy={image.id === null || undefined}>
              <img src={image.url} alt={t('reviews.imageAlt', { n: index + 1 })} />
              <button
                type="button"
                aria-label={t('reviews.form.removeImage', { n: index + 1 })}
                onClick={() => {
                  images.remove(image.localId);
                  fileInput.current?.focus();
                }}
              >
                <X size={14} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      {images.uploading && <p role="status">{t('reviews.form.uploading')}</p>}
      {images.problem && <p role="alert">{problemText(images.problem)}</p>}
      {save.isError && (
        <p role="alert">{problemDetailOf(save.error) ?? t('reviews.form.failed')}</p>
      )}
      <div className="review-actions">
        <button
          type="submit"
          className="cortex-btn cortex-btn--primary"
          disabled={save.isPending || images.uploading}
          aria-busy={save.isPending || undefined}
        >
          {t(save.isPending ? 'reviews.form.saving' : 'reviews.form.save')}
        </button>
        <button type="button" disabled={save.isPending} onClick={onCancel}>
          {t('reviews.cancel')}
        </button>
      </div>
    </form>
  );
}
