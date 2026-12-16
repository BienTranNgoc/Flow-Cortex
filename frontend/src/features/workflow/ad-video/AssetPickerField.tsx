import { CaretDown, CaretUp, Check, UploadSimple, X } from '@phosphor-icons/react';
import { useRef, useState, type ChangeEvent, type DragEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { classifyPickedImages, type PickImagesResult } from './adVideoUpload';
import { rejectionReasonText } from './ProductImageDropzone';
import { useObjectUrl } from './useProductDraftImages';

export type AssetMode = 'preset' | 'upload' | 'note';

export interface PresetThumb {
  id: string;
  label: string;
  imageUrl: string;
  badge?: string;
}

interface AssetPickerFieldProps {
  id: string;
  label: string;
  presets: PresetThumb[];
  mode: AssetMode;
  onModeChange: (mode: AssetMode) => void;
  selectedPresetId: string | null;
  onSelectPreset: (id: string) => void;
  uploadedFile: File | null;
  onUploadFile: (file: File | null) => void;
  allowNote?: boolean;
  noteValue?: string;
  onNoteChange?: (value: string) => void;
  notePlaceholder?: string;
  collapsible?: boolean;
  collapsedSummary?: string | null;
  disabled?: boolean;
}

/** Reusable preset/upload/note selector for MC models and optional 9:16 backgrounds. */
export function AssetPickerField({
  id,
  label,
  presets,
  mode,
  onModeChange,
  selectedPresetId,
  onSelectPreset,
  uploadedFile,
  onUploadFile,
  allowNote = false,
  noteValue = '',
  onNoteChange,
  notePlaceholder,
  collapsible = false,
  collapsedSummary,
  disabled = false,
}: Readonly<AssetPickerFieldProps>) {
  const { t } = useTranslation();
  const inputRef = useRef<HTMLInputElement>(null);
  const uploadPreview = useObjectUrl(uploadedFile);
  const hasSelection = Boolean(selectedPresetId || uploadedFile || noteValue.trim());
  const [expanded, setExpanded] = useState(!collapsible || hasSelection);
  const [dragOver, setDragOver] = useState(false);
  const [pickFeedback, setPickFeedback] = useState<PickImagesResult | null>(null);

  const applyFiles = (fileList: FileList | null) => {
    if (disabled || !fileList || fileList.length === 0) return;
    const result = classifyPickedImages([], Array.from(fileList), 1);
    if (result.accepted[0]) {
      onUploadFile(result.accepted[0]);
    }
    setPickFeedback(result.rejected.length > 0 ? result : null);
  };

  const handlePick = (event: ChangeEvent<HTMLInputElement>) => {
    applyFiles(event.target.files);
    event.target.value = '';
  };

  const handleDrop = (event: DragEvent<HTMLDivElement>) => {
    event.preventDefault();
    setDragOver(false);
    applyFiles(event.dataTransfer.files);
  };

  const handleModeChange = (next: AssetMode) => {
    setPickFeedback(null);
    onModeChange(next);
  };

  if (collapsible && !expanded) {
    return (
      <div className="pv-collapsible-bar">
        <div className="pv-collapsible-info">
          <span className="pv-inline-label">{label}</span>
          <span className="pv-summary-pill">
            {collapsedSummary ?? t('workflow.adVideo.bgAuto')}
          </span>
        </div>
        <button
          type="button"
          className="pv-secondary-btn pv-secondary-btn--compact"
          disabled={disabled}
          aria-expanded={false}
          aria-controls={`${id}-panel`}
          onClick={() => setExpanded(true)}
        >
          <span>{t('workflow.adVideo.bgCustomize')}</span>
          <CaretDown size={14} aria-hidden="true" />
        </button>
      </div>
    );
  }

  return (
    <div
      id={`${id}-panel`}
      className={collapsible ? 'pv-field pv-collapsible-open' : 'pv-field'}
    >
      <div className="pv-field-header">
        <span id={`${id}-label`} className="pv-field-label">
          {label}
        </span>
        <div className="pv-field-header-right">
          <div
            id={`${id}-tabs`}
            className="pv-segmented"
            role="tablist"
            aria-labelledby={`${id}-label`}
          >
            <button
              type="button"
              role="tab"
              aria-selected={mode === 'preset'}
              className={mode === 'preset' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              disabled={disabled}
              onClick={() => handleModeChange('preset')}
            >
              {t('workflow.adVideo.tabPreset')}
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={mode === 'upload'}
              className={mode === 'upload' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              disabled={disabled}
              onClick={() => handleModeChange('upload')}
            >
              {t('workflow.adVideo.tabUpload')}
            </button>
            {allowNote && (
              <button
                type="button"
                role="tab"
                aria-selected={mode === 'note'}
                className={mode === 'note' ? 'pv-tab pv-tab--active' : 'pv-tab'}
                disabled={disabled}
                onClick={() => handleModeChange('note')}
              >
                {t('workflow.adVideo.tabNote')}
              </button>
            )}
          </div>
          {collapsible && (
            <button
              type="button"
              className="pv-link-btn"
              disabled={disabled}
              aria-expanded={true}
              aria-controls={`${id}-panel`}
              onClick={() => setExpanded(false)}
            >
              <span>{t('workflow.adVideo.bgCollapse')}</span>
              <CaretUp size={14} aria-hidden="true" />
            </button>
          )}
        </div>
      </div>

      {mode === 'preset' && (
        <div className="pv-preset-grid">
          {presets.map((preset) => {
            const active = selectedPresetId === preset.id;
            return (
              <button
                key={preset.id}
                type="button"
                disabled={disabled}
                aria-pressed={active}
                className={active ? 'pv-preset-card pv-preset-card--active' : 'pv-preset-card'}
                onClick={() => onSelectPreset(preset.id)}
              >
                <div className="pv-preset-thumb-wrap">
                  <img src={preset.imageUrl} alt={preset.label} className="pv-preset-thumb" />
                  {active && (
                    <span className="pv-preset-check" aria-hidden="true">
                      <Check size={12} weight="bold" />
                    </span>
                  )}
                </div>
                <span className="pv-preset-label">{preset.label}</span>
                {preset.badge && <span className="pv-preset-badge">{preset.badge}</span>}
              </button>
            );
          })}
        </div>
      )}

      {mode === 'upload' && (
        <>
          <div
            className={dragOver ? 'pv-dropzone pv-dropzone--active' : 'pv-dropzone'}
            onDragOver={(event) => {
              event.preventDefault();
              if (!disabled) setDragOver(true);
            }}
            onDragLeave={(event) => {
              if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
                setDragOver(false);
              }
            }}
            onDrop={handleDrop}
          >
            <input
              ref={inputRef}
              id={`${id}-upload`}
              className="pv-dropzone-input"
              type="file"
              accept="image/jpeg,image/png,image/webp"
              tabIndex={-1}
              onChange={handlePick}
            />
            {uploadedFile ? (
              <div className="pv-image-item">
                <div className="pv-image-thumb-wrap">
                  {uploadPreview && (
                    <img
                      src={uploadPreview}
                      alt={uploadedFile.name}
                      className="pv-dropzone-thumb"
                    />
                  )}
                </div>
                <div className="pv-dropzone-meta">
                  <p className="pv-dropzone-filename">{uploadedFile.name}</p>
                </div>
                <button
                  type="button"
                  className="pv-image-remove pv-image-remove--inline"
                  disabled={disabled}
                  onClick={() => {
                    onUploadFile(null);
                    setPickFeedback(null);
                  }}
                  aria-label={t('workflow.adVideo.removeImageAt', { name: uploadedFile.name })}
                >
                  <X size={16} aria-hidden="true" />
                </button>
              </div>
            ) : (
              <button
                type="button"
                className="pv-dropzone-empty"
                disabled={disabled}
                onClick={() => inputRef.current?.click()}
              >
                <UploadSimple size={20} aria-hidden="true" />
                <span className="pv-dropzone-title">
                  {t('workflow.adVideo.pickImageFromDevice')}
                </span>
              </button>
            )}
          </div>
          {pickFeedback && pickFeedback.rejected.length > 0 && (
            <div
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
                <button
                  type="button"
                  className="pv-image-feedback-close"
                  onClick={() => setPickFeedback(null)}
                  aria-label={t('workflow.adVideo.imageFeedback.dismiss')}
                >
                  <X size={14} weight="bold" aria-hidden="true" />
                </button>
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
        </>
      )}

      {mode === 'note' && allowNote && onNoteChange && (
        <input
          id={`${id}-note`}
          type="text"
          className="pv-input"
          maxLength={500}
          value={noteValue}
          disabled={disabled}
          placeholder={notePlaceholder ?? t('workflow.adVideo.sceneNotePlaceholder')}
          onChange={(event) => onNoteChange(event.target.value)}
        />
      )}
    </div>
  );
}
