import type { ReviewImageResponse } from '@flow-cortex/api-client';
import { CaretLeft, CaretRight, X } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../../lib/useModalDialog';
import { useBackdropClose } from './useBackdropClose';

interface ReviewLightboxProps {
  readonly images: readonly ReviewImageResponse[];
  readonly initialIndex: number;
  readonly open: boolean;
  readonly onClose: () => void;
}

export function ReviewLightbox({
  images,
  initialIndex,
  open,
  onClose,
}: Readonly<ReviewLightboxProps>) {
  const { t } = useTranslation();
  const [index, setIndex] = useState(initialIndex);
  const titleId = useId();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, closeRef);
  useBackdropClose(dialogRef, onClose);

  useEffect(() => {
    setIndex(initialIndex);
  }, [initialIndex, open]);

  const count = images.length;
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog || count < 2) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'ArrowLeft') setIndex((prev) => (prev - 1 + count) % count);
      else if (event.key === 'ArrowRight') setIndex((prev) => (prev + 1) % count);
    };
    dialog.addEventListener('keydown', onKeyDown);
    return () => dialog.removeEventListener('keydown', onKeyDown);
  }, [dialogRef, count]);

  const current = images[index] ?? images[0];

  const step = (delta: number) => {
    setIndex((prev) => (prev + delta + images.length) % images.length);
  };

  return (
    <dialog
      ref={dialogRef}
      className="review-lightbox"
      aria-labelledby={titleId}
      onCancel={(event) => {
        if (event.target !== event.currentTarget) return;
        event.preventDefault();
        onClose();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={(event) => {
        if (open && event.target === event.currentTarget) onClose();
      }}
    >
      {open && current && (
        <div className="review-lightbox__card">
          <div className="review-lightbox__head">
            <h3 id={titleId}>{t('reviews.lightbox.title')}</h3>
            <div className="review-lightbox__head-actions">
              {images.length > 1 && (
                <span className="review-count-pill">
                  {t('reviews.lightbox.counter', { current: index + 1, total: images.length })}
                </span>
              )}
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
          </div>
          <div className="review-lightbox__stage">
            {images.length > 1 && (
              <button
                type="button"
                className="review-lightbox__nav"
                aria-label={t('reviews.lightbox.prev')}
                onClick={() => step(-1)}
              >
                <CaretLeft size={20} aria-hidden="true" />
              </button>
            )}
            <img
              className="review-lightbox__img"
              src={current.url}
              alt={t('reviews.imageAlt', { n: index + 1 })}
            />
            {images.length > 1 && (
              <button
                type="button"
                className="review-lightbox__nav"
                aria-label={t('reviews.lightbox.next')}
                onClick={() => step(1)}
              >
                <CaretRight size={20} aria-hidden="true" />
              </button>
            )}
          </div>
          {images.length > 1 && (
            <ul className="review-lightbox__strip">
              {images.map((image, i) => (
                <li key={image.id}>
                  <button
                    type="button"
                    className={
                      i === index
                        ? 'review-lightbox__thumb review-lightbox__thumb--active'
                        : 'review-lightbox__thumb'
                    }
                    aria-label={t('reviews.imageAlt', { n: i + 1 })}
                    aria-pressed={i === index}
                    onClick={() => setIndex(i)}
                  >
                    <img src={image.url} alt="" />
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
    </dialog>
  );
}
