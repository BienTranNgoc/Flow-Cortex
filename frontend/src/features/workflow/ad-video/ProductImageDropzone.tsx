import { Plus, UploadSimple, X } from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import type { ChangeEvent, DragEvent, RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import {
  MAX_IMAGES,
  type ImageProblem,
  type ImageRejection,
  type PickImagesResult,
} from './adVideoUpload';

export type ImageError =
  | { kind: 'check'; problem: ImageProblem }
  | { kind: 'server'; message: string };

export function rejectionReasonText(rejection: ImageRejection, maxImages: number, t: TFunction): string {
  switch (rejection.reason) {
    case 'invalid_type':
      return t('workflow.adVideo.imageFeedback.reasonInvalidType');
    case 'empty_file':
      return t('workflow.adVideo.imageFeedback.reasonEmpty');
    case 'too_large':
      return t('workflow.adVideo.imageFeedback.reasonTooLarge', { max: rejection.maxMb ?? 10 });
    case 'duplicate':
      return t('workflow.adVideo.imageFeedback.reasonDuplicate');
    case 'limit_exceeded':
      return t('workflow.adVideo.imageFeedback.reasonLimit', { max: maxImages });
  }
}

function formatBytes(bytes: number): string {
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

interface ProductImageDropzoneProps {
  files: File[];
  previewUrls: string[];
  dragOver: boolean;
  disabled: boolean;
  imageError: ImageError | null;
  pickFeedback?: PickImagesResult | null;
  onDismissFeedback?: () => void;
  restoringImages: boolean;
  unrestoredImages: number;
  fileInputRef: RefObject<HTMLInputElement>;
  onDragOverChange: (active: boolean) => void;
  onPick: (event: ChangeEvent<HTMLInputElement>) => void;
  onDrop: (event: DragEvent<HTMLDivElement>) => void;
  onRemoveImage: (index: number) => void;
  onClearImage: () => void;
}

export function ProductImageDropzone({
  files,
  previewUrls,
  dragOver,
  disabled,
  imageError,
  pickFeedback = null,
  onDismissFeedback,
  restoringImages,
  unrestoredImages,
  fileInputRef,
  onDragOverChange,
  onPick,
  onDrop,
  onRemoveImage,
  onClearImage,
}: Readonly<ProductImageDropzoneProps>) {
  const { t } = useTranslation();
  const hasFeedback = Boolean(pickFeedback && pickFeedback.rejected.length > 0);
  let imageProblemId: string | undefined;
  if (imageError) {
    imageProblemId = 'product-images-problem';
  } else if (hasFeedback) {
    imageProblemId = 'product-images-feedback';
  }

  return (
    <div className="pv-field">
      <div className="pv-field-header">
        <label htmlFor="product-images">{t('workflow.adVideo.image')}</label>
        <div className="pv-field-header-right">
          <span className="pv-char-count">
            {t('workflow.adVideo.imageCount', {
              count: files.length,
              max: MAX_IMAGES,
            })}
          </span>
          {files.length > 1 && (
            <button
              type="button"
              className="pv-link-btn"
              disabled={disabled}
              onClick={onClearImage}
            >
              {t('workflow.adVideo.clearAllImages')}
            </button>
          )}
        </div>
      </div>
      <div
        className={dragOver ? 'pv-dropzone pv-dropzone--active' : 'pv-dropzone'}
        onDragOver={(event) => {
          event.preventDefault();
          onDragOverChange(true);
        }}
        onDragLeave={(event) => {
          if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
            onDragOverChange(false);
          }
        }}
        onDrop={onDrop}
      >
        <input
          ref={fileInputRef}
          id="product-images"
          className="pv-dropzone-input"
          type="file"
          multiple
          accept="image/jpeg,image/png,image/webp"
          required
          tabIndex={-1}
          onChange={onPick}
          aria-invalid={imageError ? true : undefined}
          aria-describedby={imageProblemId}
        />
        {files.length === 0 ? (
          <button
            type="button"
            className="pv-dropzone-empty"
            disabled={disabled}
            aria-describedby={imageProblemId}
            onClick={() => fileInputRef.current?.click()}
          >
            <span className="pv-dropzone-icon" aria-hidden="true">
              <UploadSimple size={24} />
            </span>
            <span className="pv-dropzone-title">{t('workflow.adVideo.dropzoneTitle')}</span>
            <span className="pv-dropzone-hint">{t('workflow.adVideo.dropzoneHint')}</span>
          </button>
        ) : (
          <ul className="pv-image-grid">
            {files.map((file, index) => (
              <li className="pv-image-tile" key={`${file.name}-${file.size}-${index}`}>
                <div className="pv-image-tile-media">
                  {previewUrls[index] && (
                    <img
                      src={previewUrls[index]}
                      alt={t('workflow.adVideo.imagePreviewAlt')}
                      className="pv-image-tile-img"
                    />
                  )}
                  <span className="pv-image-badge" aria-hidden="true">
                    {index + 1}
                  </span>
                  <button
                    type="button"
                    className="pv-image-remove"
                    disabled={disabled}
                    onClick={() => onRemoveImage(index)}
                    aria-label={t('workflow.adVideo.removeImageAt', {
                      name: file.name,
                    })}
                  >
                    <X size={14} weight="bold" aria-hidden="true" />
                  </button>
                </div>
                <p className="pv-image-tile-caption" title={file.name}>
                  <span className="pv-image-tile-name">{file.name}</span>
                  <span className="pv-image-tile-size">{formatBytes(file.size)}</span>
                </p>
              </li>
            ))}
            {files.length < MAX_IMAGES && (
              <li className="pv-image-tile pv-image-tile--add">
                <button
                  type="button"
                  className="pv-image-add-btn"
                  disabled={disabled}
                  aria-describedby={imageProblemId}
                  onClick={() => fileInputRef.current?.click()}
                >
                  <Plus size={20} aria-hidden="true" />
                  <span>{t('workflow.adVideo.addMoreImages')}</span>
                </button>
              </li>
            )}
          </ul>
        )}
      </div>
      {pickFeedback && pickFeedback.rejected.length > 0 && (
        <div
          id="product-images-feedback"
          className="pv-image-feedback"
          role={pickFeedback.addedCount === 0 ? 'alert' : undefined}
          aria-live={pickFeedback.addedCount === 0 ? undefined : 'polite'}
        >
          <div className="pv-image-feedback-head">
            <p className="pv-image-feedback-summary">
              {pickFeedback.addedCount > 0
                ? t('workflow.adVideo.imageFeedback.partialSummary', {
                    added: pickFeedback.addedCount,
                    skipped: pickFeedback.rejected.length,
                  })
                : t('workflow.adVideo.imageFeedback.noneAddedSummary', {
                    skipped: pickFeedback.rejected.length,
                  })}
            </p>
            {onDismissFeedback && (
              <button
                type="button"
                className="pv-image-feedback-close"
                onClick={onDismissFeedback}
                aria-label={t('workflow.adVideo.imageFeedback.dismiss')}
              >
                <X size={14} weight="bold" aria-hidden="true" />
              </button>
            )}
          </div>
          <ul className="pv-image-feedback-list">
            {pickFeedback.rejected.map((item, idx) => (
              <li key={`${item.fileName}-${item.reason}-${idx}`}>
                <span className="pv-image-feedback-name">{item.fileName}</span>
                {' — '}
                <span>{rejectionReasonText(item, pickFeedback.maxImages, t)}</span>
              </li>
            ))}
          </ul>
        </div>
      )}
      {imageError && (
        <div id="product-images-problem" className="field-error" role="alert">
          <p>
            {imageError.kind === 'server'
              ? imageError.message
              : t(imageError.problem.messageKey, imageError.problem.values ?? {})}
          </p>
        </div>
      )}
      {restoringImages && (
        <p className="field-hint" role="status">
          {t('workflow.adVideo.restoringImages')}
        </p>
      )}
      {unrestoredImages > 0 && (
        <div className="field-error" role="alert">
          <p>{t('workflow.adVideo.restoreFailed', { count: unrestoredImages })}</p>
        </div>
      )}
    </div>
  );
}
