import { ArrowCounterClockwise } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { linkNeedsRenewal } from '../../../lib/signedLinks';
import { templateName } from './adVideoPresets';
import type { ProductBrief } from './adVideoSchemas';
import { MAX_IMAGES } from './adVideoUpload';
import { useRunInputsQuery } from '../useWorkflows';

interface ProductBriefBannerProps {
  runId: string;
  brief: ProductBrief;
  workflowId?: string | undefined;
  isMcTemplate?: boolean | undefined;
  isFilm?: boolean | undefined;
  showRetryAction?: boolean | undefined;
}

const NON_PRODUCT_IMAGE_KEYS = new Set(['mc', 'background']);

function isProductImageKey(bindingKey: string | undefined): boolean {
  if (!bindingKey) return false;
  const key = bindingKey.trim().toLowerCase();
  if (NON_PRODUCT_IMAGE_KEYS.has(key)) return false;
  return key === 'image' || key.startsWith('image_') || key.startsWith('product_');
}

/** Compact context strip showing product thumbnail, name, description, and target video format pills. */
export function ProductBriefBanner({
  runId,
  brief,
  workflowId,
  isMcTemplate,
  isFilm = false,
  showRetryAction,
}: Readonly<ProductBriefBannerProps>) {
  const { t } = useTranslation();
  const inputsQuery = useRunInputsQuery(runId);
  const [brokenUrl, setBrokenUrl] = useState<string | null>(null);
  const imageInputs = (inputsQuery.data ?? []).filter(
    (item) => item.kind === 'image' && isProductImageKey(item.bindingKey),
  );
  const firstImage = imageInputs[0];
  const imageUrl = firstImage?.url && firstImage.url !== brokenUrl ? firstImage.url : undefined;
  const draftImages = imageInputs
    .filter((item) => Boolean(item.url))
    .slice(0, MAX_IMAGES)
    .map((item) => ({
      name: item.bindingKey,
      mimeType: item.mimeType,
      url: item.url,
    }));

  const onImageError = () => {
    if (!firstImage?.url) return;
    if (linkNeedsRenewal(firstImage.expiresAt)) {
      void inputsQuery.refetch();
      return;
    }
    setBrokenUrl(firstImage.url);
  };

  return (
    <section className="pv-brief-banner" aria-label={t('workflow.adVideo.briefSummary')}>
      {imageUrl && (
        <img
          src={imageUrl}
          alt={t('workflow.inputs.imageAlt', { number: 1 })}
          className="pv-brief-thumb"
          onError={onImageError}
        />
      )}
      <div className="pv-brief-body">
        <h2 className="pv-brief-title">{brief.productName}</h2>
        <p className="pv-brief-desc">{brief.description}</p>
      </div>
      <div className="pv-brief-right">
        <div className="pv-brief-specs">
          {isMcTemplate !== undefined && (
            <span className="pv-spec-chip">
              {isFilm
                ? templateName(t, 'film-v1')
                : isMcTemplate
                  ? t('workflow.adVideo.previewMetaTemplateMc')
                  : t('workflow.adVideo.previewMetaTemplateShowroom')}
            </span>
          )}
          <span className="pv-spec-chip">
            {t(isFilm ? 'workflow.adVideo.film.aspect' : 'workflow.adVideo.specAspectShort')}
          </span>
          <span className="pv-spec-chip">
            {t(isFilm ? 'workflow.adVideo.film.duration' : 'workflow.adVideo.specDurationShort')}
          </span>
          <span className="pv-spec-chip">{t('workflow.adVideo.specFormatShort')}</span>
        </div>
        {showRetryAction && workflowId && (
          <Link
            className="pv-secondary-btn"
            to={`/workflows/${workflowId}`}
            state={{
              productDraft: {
                productName: brief.productName,
                description: brief.description,
                ...(draftImages.length > 0 ? { images: draftImages } : {}),
                ...(brief.sceneTexts ? { sceneTexts: brief.sceneTexts } : {}),
              },
            }}
          >
            <ArrowCounterClockwise size={16} aria-hidden="true" />
            {t('workflow.adVideo.retryWithBrief')}
          </Link>
        )}
      </div>
    </section>
  );
}
