import { Info, Plus, UploadSimple, X } from '@phosphor-icons/react';
import {
  useEffect,
  useId,
  useRef,
  useState,
  type ChangeEvent,
  type DragEvent,
  type RefObject,
} from 'react';
import { useTranslation } from 'react-i18next';
import { MAX_IMAGES, type ImageProblem } from './adVideoUpload';

export type ImageError =
  { kind: 'check'; problem: ImageProblem } | { kind: 'server'; message: string };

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
  const imageHelpId = useId();
  const imageHelpRef = useRef<HTMLSpanElement>(null);
  const [imageHelp, setImageHelp] = useState<'hover' | 'pinned' | null>(null);
  const imageHelpOpen = imageHelp !== null;
  const uploadHint = t('workflow.adVideo.dropzoneHint');
  const imageProblemId = imageError ? 'product-images-problem' : undefined;
  const imageDescription = imageProblemId ? `${imageProblemId} ${imageHelpId}` : imageHelpId;

  useEffect(() => {
    if (!imageHelpOpen) return;

    const onPointerDown = (event: PointerEvent) => {
      if (event.target instanceof Node && !imageHelpRef.current?.contains(event.target)) {
        setImageHelp(null);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setImageHelp(null);
    };

    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [imageHelpOpen]);

  return (
    <div className="pv-field">
      <div className="pv-field-header">
        <div className="pv-image-label">
          <label htmlFor="product-images">{t('workflow.adVideo.image')}</label>
          <span
            className="pv-image-help"
            ref={imageHelpRef}
            onPointerEnter={(event) => {
              if (event.pointerType === 'mouse') setImageHelp((current) => current ?? 'hover');
            }}
            onPointerLeave={() => setImageHelp((current) => (current === 'hover' ? null : current))}
          >
            <button
              type="button"
              className="pv-image-help-button"
              aria-label={t('workflow.adVideo.imageRequirements')}
              aria-expanded={imageHelpOpen}
              aria-controls={imageHelpId}
              onClick={() => setImageHelp((current) => (current === 'pinned' ? null : 'pinned'))}
            >
              <Info size={18} aria-hidden="true" />
            </button>
            <span id={imageHelpId} className="pv-image-help-note" hidden={!imageHelpOpen}>
              {uploadHint}
            </span>
          </span>
        </div>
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
          aria-describedby={imageDescription}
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
            <span className="pv-dropzone-hint">{uploadHint}</span>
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
                  aria-describedby={imageDescription}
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
