import type { RunInputResponse, RunStepResponse } from '@flow-cortex/api-client';
import {
  ArrowCounterClockwiseIcon,
  ArrowsOutSimpleIcon,
  CaretDownIcon,
  XIcon,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useEffect, useId, useRef, useState, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { linkNeedsRenewal } from '../../../lib/signedLinks';
import { RunInputs } from '../RunInputs';
import { useRunInputsQuery } from '../useWorkflows';
import { backgroundPresetLabel } from './adVideoPresets';
import { parseSpeechOutput, type ProductBrief } from './adVideoSchemas';
import { MAX_IMAGES } from './adVideoUpload';
import { FILM_SCENES } from './filmScenes';

interface AdVideoCompletedInputsProps {
  runId: string;
  brief: ProductBrief | null;
  isMcTemplate: boolean;
  isFilm?: boolean;
  steps: readonly RunStepResponse[];
  fileName?: string | undefined;
}

interface LightboxSelection {
  bindingKey: string;
  title: string;
}

type ImageRunInput = RunInputResponse & { url: string };

const NON_PRODUCT_IMAGE_KEYS = new Set(['mc', 'background']);

function isProductImageKey(bindingKey: string | undefined): boolean {
  if (!bindingKey) return false;
  const key = bindingKey.trim().toLowerCase();
  if (NON_PRODUCT_IMAGE_KEYS.has(key)) return false;
  return key === 'image' || key.startsWith('image_') || key.startsWith('product_');
}

function resolveAudioSummary(steps: readonly RunStepResponse[], t: TFunction): string {
  const speechStep = steps.find((step) => step.type === 'generate_speech');
  if (!speechStep || speechStep.status === 'skipped') {
    return t('workflow.adVideo.audioMusicOnly');
  }
  const speech = parseSpeechOutput(speechStep.editedOutput ?? speechStep.output);
  const voiceRaw = speech?.voice?.toLowerCase();
  if (voiceRaw && (voiceRaw.includes('female') || voiceRaw.includes('nu'))) {
    return `${t('workflow.adVideo.audioVoiceBgm')} · ${t('workflow.adVideo.voiceFemale')}`;
  }
  if (voiceRaw && (voiceRaw.includes('male') || voiceRaw.includes('nam'))) {
    return `${t('workflow.adVideo.audioVoiceBgm')} · ${t('workflow.adVideo.voiceMale')}`;
  }
  return t('workflow.adVideo.audioVoiceBgm');
}

function resolveBackgroundSummary(
  brief: ProductBrief,
  hasBgImage: boolean,
  t: TFunction,
): string | null {
  if (brief.scenePreset) return backgroundPresetLabel(t, brief.scenePreset);
  if (brief.sceneNote) return t('workflow.adVideo.completedInputs.bgCustomNote');
  if (hasBgImage) return t('workflow.adVideo.completedInputs.bgCustomImage');
  return null;
}

function toggleSetItem(
  prev: ReadonlySet<string>,
  value: string,
  present: boolean,
): ReadonlySet<string> {
  if (prev.has(value) === present) return prev;
  const next = new Set(prev);
  if (present) next.add(value);
  else next.delete(value);
  return next;
}

async function renewExpiredImageUrl(
  input: ImageRunInput,
  refetch: () => Promise<{ isError: boolean; data?: readonly RunInputResponse[] | undefined }>,
): Promise<boolean> {
  if (!linkNeedsRenewal(input.expiresAt)) return false;
  try {
    const result = await refetch();
    const refreshed = result.data?.find((item) => item.bindingKey === input.bindingKey);
    return !result.isError && Boolean(refreshed?.url) && refreshed?.url !== input.url;
  } catch {
    return false;
  }
}

function showNativeDialog(dialog: HTMLDialogElement) {
  if (typeof dialog.showModal === 'function') dialog.showModal();
  else dialog.setAttribute('open', '');
}

function closeNativeDialog(dialog: HTMLDialogElement) {
  if (typeof dialog.close === 'function') dialog.close();
  else dialog.removeAttribute('open');
}

interface BriefMetaListProps {
  brief: ProductBrief;
  isMcTemplate: boolean;
  isFilm: boolean;
  steps: readonly RunStepResponse[];
  bgSummary: string | null;
}

function BriefMetaList({
  brief,
  isMcTemplate,
  isFilm,
  steps,
  bgSummary,
}: Readonly<BriefMetaListProps>) {
  const { t } = useTranslation();
  const formatSummary = [
    t(isFilm ? 'workflow.adVideo.film.aspect' : 'workflow.adVideo.specAspectShort'),
    t(isFilm ? 'workflow.adVideo.film.duration' : 'workflow.adVideo.specDurationShort'),
    t('workflow.adVideo.specFormatShort'),
  ].join(' · ');

  return (
    <div className="pv-completed-inputs-info">
      <div>
        <h3 className="pv-completed-inputs-name">{brief.productName}</h3>
        <p className="pv-completed-inputs-desc">{brief.description}</p>
      </div>
      <dl className="pv-completed-inputs-meta">
        <div className="pv-completed-inputs-meta-item">
          <dt>{t('workflow.adVideo.completedInputs.template')}</dt>
          <dd>
            {isFilm
              ? t('workflow.adVideo.template.film-v1.name')
              : isMcTemplate
                ? t('workflow.adVideo.previewMetaTemplateMc')
                : t('workflow.adVideo.previewMetaTemplateShowroom')}
          </dd>
        </div>
        <div className="pv-completed-inputs-meta-item">
          <dt>{t('workflow.adVideo.completedInputs.format')}</dt>
          <dd>{formatSummary}</dd>
        </div>
        <div className="pv-completed-inputs-meta-item">
          <dt>{t('workflow.adVideo.completedInputs.audio')}</dt>
          <dd>{resolveAudioSummary(steps, t)}</dd>
        </div>
        {bgSummary && (
          <div className="pv-completed-inputs-meta-item">
            <dt>{t('workflow.adVideo.completedInputs.background')}</dt>
            <dd>{bgSummary}</dd>
          </div>
        )}
        {brief.sceneNote && (
          <div className="pv-completed-inputs-meta-item pv-completed-inputs-meta-item--full">
            <dt>{t('workflow.adVideo.completedInputs.sceneNote')}</dt>
            <dd>{brief.sceneNote}</dd>
          </div>
        )}
        {isFilm &&
          FILM_SCENES.map((scene, index) => (
            <div
              key={scene.id}
              className="pv-completed-inputs-meta-item pv-completed-inputs-meta-item--full"
            >
              <dt>{t(scene.labelKey)}</dt>
              <dd>{brief.sceneTexts?.[index]}</dd>
            </div>
          ))}
      </dl>
    </div>
  );
}

interface ReferenceAssetCardProps {
  asset: ImageRunInput;
  roleLabel: string;
  nameLabel?: string | null;
  lightboxTitle: string;
  isFailed: boolean;
  retrying: boolean;
  onImageError: (asset: ImageRunInput) => void;
  onRetry: (bindingKey: string, failedUrl?: string) => void;
  onOpen: (selection: LightboxSelection) => void;
}

function ReferenceAssetCard({
  asset,
  roleLabel,
  nameLabel,
  lightboxTitle,
  isFailed,
  retrying,
  onImageError,
  onRetry,
  onOpen,
}: Readonly<ReferenceAssetCardProps>) {
  const { t } = useTranslation();
  return (
    <button
      type="button"
      className="pv-completed-inputs-ref-card"
      aria-disabled={isFailed && retrying ? true : undefined}
      aria-busy={isFailed && retrying}
      onClick={() => {
        if (isFailed) {
          if (!retrying) onRetry(asset.bindingKey, asset.url);
          return;
        }
        onOpen({ bindingKey: asset.bindingKey, title: lightboxTitle });
      }}
    >
      {isFailed ? (
        <span className="pv-completed-inputs-ref-fallback" aria-hidden="true">
          <ArrowCounterClockwiseIcon size={16} />
        </span>
      ) : (
        <img
          src={asset.url}
          alt={roleLabel}
          className="pv-completed-inputs-ref-thumb"
          loading="lazy"
          onError={() => onImageError(asset)}
        />
      )}
      <span className="pv-completed-inputs-ref-meta">
        <span className="pv-completed-inputs-ref-role">{roleLabel}</span>
        {(isFailed || nameLabel) && (
          <span className="pv-completed-inputs-ref-name">
            {isFailed ? t('common.state.retry') : nameLabel}
          </span>
        )}
      </span>
    </button>
  );
}

interface InputsMediaGalleryProps {
  productImages: readonly ImageRunInput[];
  mcImage?: ImageRunInput | undefined;
  bgImage?: ImageRunInput | undefined;
  bgSummary: string | null;
  failedUrls: ReadonlySet<string>;
  retrying: boolean;
  onImageError: (asset: ImageRunInput) => void;
  onRetry: (bindingKey: string, failedUrl?: string) => void;
  onOpenLightbox: (selection: LightboxSelection) => void;
}

function InputsMediaGallery({
  productImages,
  mcImage,
  bgImage,
  bgSummary,
  failedUrls,
  retrying,
  onImageError,
  onRetry,
  onOpenLightbox,
}: Readonly<InputsMediaGalleryProps>) {
  const { t } = useTranslation();
  if (productImages.length === 0 && !mcImage && !bgImage) {
    return null;
  }

  return (
    <div className="pv-completed-inputs-media">
      {productImages.length > 0 && (
        <div>
          <div className="pv-completed-inputs-media-label">
            <span>
              {t('workflow.adVideo.completedInputs.productImages', {
                count: productImages.length,
                max: MAX_IMAGES,
              })}
            </span>
          </div>
          <div className="pv-completed-inputs-thumbs">
            {productImages.map((img, index) => {
              const alt = t('workflow.inputs.imageAlt', { number: index + 1 });
              const title = t('workflow.adVideo.completedInputs.productImageTitle', {
                index: index + 1,
                total: productImages.length,
              });
              if (failedUrls.has(img.url)) {
                return (
                  <button
                    key={img.bindingKey}
                    type="button"
                    className="pv-completed-inputs-thumb pv-completed-inputs-thumb--failed"
                    aria-disabled={retrying ? true : undefined}
                    aria-busy={retrying}
                    aria-label={`${title} — ${t('common.state.retry')}`}
                    onClick={() => {
                      if (!retrying) onRetry(img.bindingKey, img.url);
                    }}
                  >
                    <ArrowCounterClockwiseIcon size={16} aria-hidden="true" />
                    <span className="pv-completed-inputs-thumb-retry">{t('common.state.retry')}</span>
                  </button>
                );
              }
              return (
                <button
                  key={img.bindingKey}
                  type="button"
                  className="pv-completed-inputs-thumb"
                  aria-label={t('workflow.adVideo.completedInputs.zoomImage', { label: title })}
                  onClick={() => onOpenLightbox({ bindingKey: img.bindingKey, title })}
                >
                  <img
                    src={img.url}
                    alt={alt}
                    loading="lazy"
                    onError={() => onImageError(img)}
                  />
                  <span className="pv-completed-inputs-thumb-tag">
                    {t('workflow.adVideo.completedInputs.imageTag', { number: index + 1 })}
                  </span>
                  <span className="pv-completed-inputs-thumb-zoom" aria-hidden="true">
                    <ArrowsOutSimpleIcon size={12} weight="bold" />
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      )}

      {(mcImage || bgImage) && (
        <div>
          <div className="pv-completed-inputs-media-label">
            <span>{t('workflow.adVideo.completedInputs.referenceImages')}</span>
          </div>
          <div className="pv-completed-inputs-refs">
            {mcImage && (
              <ReferenceAssetCard
                asset={mcImage}
                roleLabel={t('workflow.adVideo.completedInputs.mcRole')}
                lightboxTitle={t('workflow.adVideo.completedInputs.mcRole')}
                isFailed={failedUrls.has(mcImage.url)}
                retrying={retrying}
                onImageError={onImageError}
                onRetry={onRetry}
                onOpen={onOpenLightbox}
              />
            )}
            {bgImage && (
              <ReferenceAssetCard
                asset={bgImage}
                roleLabel={t('workflow.adVideo.completedInputs.background')}
                nameLabel={bgSummary}
                lightboxTitle={
                  bgSummary
                    ? `${t('workflow.adVideo.completedInputs.background')} — ${bgSummary}`
                    : t('workflow.adVideo.completedInputs.background')
                }
                isFailed={failedUrls.has(bgImage.url)}
                retrying={retrying}
                onImageError={onImageError}
                onRetry={onRetry}
                onOpen={onOpenLightbox}
              />
            )}
          </div>
        </div>
      )}
    </div>
  );
}

interface InputLightboxDialogProps {
  lightbox: LightboxSelection | null;
  activeInput: ImageRunInput | null;
  imageFailed: boolean;
  retrying: boolean;
  toggleBtnRef: RefObject<HTMLButtonElement>;
  closeBtnRef: RefObject<HTMLButtonElement>;
  onClose: () => void;
  onImageError: (asset: ImageRunInput) => void;
  onRetry: (bindingKey: string, failedUrl?: string) => void;
}

function InputLightboxDialog({
  lightbox,
  activeInput,
  imageFailed,
  retrying,
  toggleBtnRef,
  closeBtnRef,
  onClose,
  onImageError,
  onRetry,
}: Readonly<InputLightboxDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const openerRef = useRef<HTMLElement | null>(null);
  const wasOpenRef = useRef(false);
  const open = Boolean(lightbox);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open) {
      wasOpenRef.current = true;
      if (!dialog.open) {
        openerRef.current =
          document.activeElement instanceof HTMLElement ? document.activeElement : null;
        showNativeDialog(dialog);
        closeBtnRef.current?.focus();
      }
      return;
    }
    if (!wasOpenRef.current) return;
    wasOpenRef.current = false;
    if (dialog.open) closeNativeDialog(dialog);
    const opener = openerRef.current;
    openerRef.current = null;
    (opener?.isConnected ? opener : toggleBtnRef.current)?.focus();
  }, [open, closeBtnRef, toggleBtnRef]);

  return (
    <dialog
      ref={dialogRef}
      className="pv-lightbox-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClose={() => {
        if (open) onClose();
      }}
    >
      {lightbox && (
        <div className="pv-lightbox-content">
          <div className="pv-lightbox-head">
            <h4 id={titleId} className="pv-lightbox-title">
              {lightbox.title}
            </h4>
            <button
              ref={closeBtnRef}
              type="button"
              className="pv-lightbox-close"
              aria-label={t('workflow.adVideo.completedInputs.closeLightbox')}
              onClick={onClose}
            >
              <XIcon size={16} weight="bold" aria-hidden="true" />
            </button>
          </div>
          <div className="pv-lightbox-body">
            {imageFailed || !activeInput ? (
              <div className="pv-lightbox-error-state" role="alert">
                <p className="pv-lightbox-error-text">
                  {t('workflow.adVideo.completedInputs.imageUnavailable')}
                </p>
                <button
                  type="button"
                  className="pv-secondary-btn"
                  aria-disabled={retrying ? true : undefined}
                  aria-busy={retrying}
                  onClick={() => {
                    if (!retrying) onRetry(lightbox.bindingKey, activeInput?.url);
                  }}
                >
                  {t('common.state.retry')}
                </button>
              </div>
            ) : (
              <img
                src={activeInput.url}
                alt={lightbox.title}
                onError={() => onImageError(activeInput)}
              />
            )}
          </div>
        </div>
      )}
    </dialog>
  );
}

export function AdVideoCompletedInputs({
  runId,
  brief,
  isMcTemplate,
  isFilm = false,
  steps,
  fileName,
}: Readonly<AdVideoCompletedInputsProps>) {
  const { t } = useTranslation();
  const bodyId = useId();
  const [expanded, setExpanded] = useState(false);
  const [failedUrls, setFailedUrls] = useState<ReadonlySet<string>>(() => new Set());
  const [retryingInputs, setRetryingInputs] = useState(false);
  const [lightbox, setLightbox] = useState<LightboxSelection | null>(null);
  const toggleBtnRef = useRef<HTMLButtonElement>(null);
  const closeBtnRef = useRef<HTMLButtonElement>(null);
  const inputsQuery = useRunInputsQuery(runId);

  const allImages = (inputsQuery.data ?? []).filter(
    (item): item is ImageRunInput => item.kind === 'image' && Boolean(item.url),
  );
  const productImages = allImages
    .filter((item) => isProductImageKey(item.bindingKey))
    .slice(0, MAX_IMAGES);
  const mcImage = allImages.find((item) => item.bindingKey?.trim().toLowerCase() === 'mc');
  const bgImage = allImages.find((item) => item.bindingKey?.trim().toLowerCase() === 'background');
  const activeLightboxInput = lightbox
    ? allImages.find((item) => item.bindingKey === lightbox.bindingKey) ?? null
    : null;
  const lightboxImageFailed =
    Boolean(lightbox) && (!activeLightboxInput || failedUrls.has(activeLightboxInput.url));

  const updateFailedUrl = (url: string, failed: boolean) => {
    setFailedUrls((prev) => toggleSetItem(prev, url, failed));
  };

  const onImageError = async (input: ImageRunInput) => {
    const renewed = await renewExpiredImageUrl(input, inputsQuery.refetch);
    updateFailedUrl(input.url, !renewed);
  };

  const onRetryImage = async (bindingKey: string, failedUrl?: string, inLightbox = false) => {
    if (retryingInputs) return;
    setRetryingInputs(true);
    try {
      const result = await inputsQuery.refetch();
      const refreshed = result.data?.find((item) => item.bindingKey === bindingKey);
      if (result.isError || !refreshed?.url) return;
      if (failedUrl) updateFailedUrl(failedUrl, false);
      updateFailedUrl(refreshed.url, false);
      if (inLightbox) closeBtnRef.current?.focus();
    } finally {
      setRetryingInputs(false);
    }
  };

  const bgSummary = brief ? resolveBackgroundSummary(brief, Boolean(bgImage), t) : null;

  return (
    <section className="pv-completed-inputs-card">
      <button
        ref={toggleBtnRef}
        type="button"
        className="pv-completed-inputs-toggle"
        aria-expanded={expanded}
        aria-controls={bodyId}
        onClick={() => setExpanded((open) => !open)}
      >
        <CaretDownIcon
          size={16}
          weight="bold"
          className="pv-completed-inputs-chevron"
          aria-hidden="true"
        />
        <span className="pv-completed-inputs-title">{t('workflow.inputPanel.title')}</span>
      </button>

      <div id={bodyId} className="pv-completed-inputs-body" hidden={!expanded}>
        {expanded && (
          <>
            {fileName && <p className="run-file">{t('workflow.file', { name: fileName })}</p>}
            {brief ? (
              <section
                aria-label={t('workflow.adVideo.briefSummary')}
                className="pv-completed-inputs-grid"
              >
                <BriefMetaList
                  brief={brief}
                  isMcTemplate={isMcTemplate}
                  isFilm={isFilm}
                  steps={steps}
                  bgSummary={bgSummary}
                />
                <InputsMediaGallery
                  productImages={productImages}
                  mcImage={mcImage}
                  bgImage={bgImage}
                  bgSummary={bgSummary}
                  failedUrls={failedUrls}
                  retrying={retryingInputs}
                  onImageError={(asset) => void onImageError(asset)}
                  onRetry={(key, url) => void onRetryImage(key, url)}
                  onOpenLightbox={setLightbox}
                />
              </section>
            ) : (
              <RunInputs runId={runId} />
            )}
          </>
        )}
      </div>

      <InputLightboxDialog
        lightbox={lightbox}
        activeInput={activeLightboxInput}
        imageFailed={lightboxImageFailed}
        retrying={retryingInputs}
        toggleBtnRef={toggleBtnRef}
        closeBtnRef={closeBtnRef}
        onClose={() => setLightbox(null)}
        onImageError={(asset) => void onImageError(asset)}
        onRetry={(key, url) => void onRetryImage(key, url, true)}
      />
    </section>
  );
}
