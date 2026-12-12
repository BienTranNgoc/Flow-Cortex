import { Plus, UploadSimple, X } from '@phosphor-icons/react';
import type { ChangeEvent, DragEvent, RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { MAX_IMAGES, type ImageProblem } from './productVideoUpload';

export type ImageError =
  | { kind: 'check'; problem: ImageProblem }
  | { kind: 'server'; message: string };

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
  const imageProblemId = imageError ? 'product-images-problem' : undefined;

  return (
    <div className="pv-field">
      <div className="pv-field-header">
        <label htmlFor="product-images">{t('workflow.productVideo.image')}</label>
        <span className="pv-char-count">
          {t('workflow.productVideo.imageCount', {
            count: files.length,
            max: MAX_IMAGES,
          })}
        </span>
      </div>
      <div
        className={dragOver ? 'pv-dropzone pv-dropzone--active' : 'pv-dropzone'}
        onDragOver={(event) => {
          event.preventDefault();
          onDragOverChange(true);
        }}
        onDragLeave={() => onDragOverChange(false)}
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
            <span className="pv-dropzone-title">
              {t('workflow.productVideo.dropzoneTitle')}
            </span>
            <span className="pv-dropzone-hint">
              {t('workflow.productVideo.dropzoneHint')}
            </span>
          </button>
        ) : (
          <div className="pv-image-list-wrap">
            <ul className="pv-image-list">
              {files.map((file, index) => (
                <li className="pv-image-item" key={`${file.name}-${file.size}-${index}`}>
                  <div className="pv-image-thumb-wrap">
                    {previewUrls[index] && (
                      <img
                        src={previewUrls[index]}
                        alt={t('workflow.productVideo.imagePreviewAlt')}
                        className="pv-dropzone-thumb"
                      />
                    )}
                    <span className="pv-image-badge">{index + 1}</span>
                  </div>
                  <div className="pv-dropzone-meta">
                    <p className="pv-dropzone-filename">{file.name}</p>
                    <p className="pv-dropzone-sub">
                      {t('workflow.productVideo.fileReady', {
                        size: formatBytes(file.size),
                      })}
                    </p>
                  </div>
                  <button
                    type="button"
                    className="pv-image-remove"
                    disabled={disabled}
                    onClick={() => onRemoveImage(index)}
                    aria-label={t('workflow.productVideo.removeImageAt', {
                      name: file.name,
                    })}
                  >
                    <X size={16} aria-hidden="true" />
                  </button>
                </li>
              ))}
            </ul>
            <div className="pv-dropzone-actions">
              {files.length < MAX_IMAGES && (
                <button
                  type="button"
                  className="pv-secondary-btn"
                  disabled={disabled}
                  aria-describedby={imageProblemId}
                  onClick={() => fileInputRef.current?.click()}
                >
                  <Plus size={16} aria-hidden="true" />
                  {t('workflow.productVideo.addMoreImages')}
                </button>
              )}
              <button
                type="button"
                className="pv-secondary-btn"
                disabled={disabled}
                onClick={onClearImage}
              >
                {files.length > 1
                  ? t('workflow.productVideo.clearAllImages')
                  : t('workflow.productVideo.removeImage')}
              </button>
            </div>
          </div>
        )}
      </div>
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
          {t('workflow.productVideo.restoringImages')}
        </p>
      )}
      {unrestoredImages > 0 && (
        <div className="field-error" role="alert">
          <p>{t('workflow.productVideo.restoreFailed', { count: unrestoredImages })}</p>
        </div>
      )}
    </div>
  );
}
