import { ImageSquare } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { AdVideoTemplateId, VoiceGender } from './adVideoPresets';

interface AdVideoPreviewPanelProps {
  productName: string;
  description: string;
  previewUrl: string | null;
  templateId?: AdVideoTemplateId;
  voiceGender?: VoiceGender;
  mcLabel?: string | null;
  mcPreviewUrl?: string | null;
  backgroundLabel?: string | null;
  backgroundPreviewUrl?: string | null;
  imageCount?: number;
}

/** Live 9:16 layout preview shown alongside the start form. */
export function AdVideoPreviewPanel({
  productName,
  description,
  previewUrl,
  templateId = 'showroom-v1',
  voiceGender = 'male',
  mcLabel,
  mcPreviewUrl,
  backgroundLabel,
  backgroundPreviewUrl,
  imageCount = 0,
}: Readonly<AdVideoPreviewPanelProps>) {
  const { t } = useTranslation();
  const isMc = templateId === 'mc-v1';

  return (
    <aside className="pv-preview-panel">
      <section className="pv-studio-card" aria-label={t('workflow.adVideo.previewHeading')}>
        <div className="pv-panel-heading">
          <h2>{t('workflow.adVideo.previewHeading')}</h2>
          <span className="pv-pill pv-pill--accent">{t('workflow.adVideo.previewBadge')}</span>
        </div>

        <div className="pv-phone-stage">
          <div className="pv-phone-frame">
            {backgroundPreviewUrl && (
              <>
                <img
                  src={backgroundPreviewUrl}
                  alt=""
                  aria-hidden="true"
                  className="pv-phone-bg"
                />
                <div className="pv-phone-bg-scrim" aria-hidden="true" />
              </>
            )}
            <div className="pv-phone-media">
              {isMc && mcPreviewUrl && (
                <img
                  src={mcPreviewUrl}
                  alt={mcLabel ?? t('workflow.adVideo.mcLabel')}
                  className="pv-phone-mc-badge"
                />
              )}
              {previewUrl ? (
                <img src={previewUrl} alt={t('workflow.adVideo.imagePreviewAlt')} />
              ) : (
                <div className="pv-phone-empty">
                  <ImageSquare size={32} aria-hidden="true" />
                  <span>{t('workflow.adVideo.previewEmptyImage')}</span>
                </div>
              )}
            </div>
            <div className="pv-phone-caption">
              <p className="pv-phone-title">
                {productName.trim() || t('workflow.adVideo.previewPlaceholderTitle')}
              </p>
              <p className="pv-phone-desc">
                {description.trim() || t('workflow.adVideo.previewPlaceholderDesc')}
              </p>
            </div>
          </div>
        </div>

        <ul className="pv-preview-meta">
          <li>
            <strong>{t('workflow.adVideo.previewMetaTemplate')}</strong>{' '}
            {isMc
              ? t('workflow.adVideo.previewMetaTemplateMc')
              : t('workflow.adVideo.previewMetaTemplateShowroom')}
          </li>
          {imageCount > 0 && (
            <li>
              <strong>{t('workflow.adVideo.previewMetaImages')}</strong>{' '}
              {t('workflow.adVideo.previewMetaImagesValue', { count: imageCount })}
            </li>
          )}
          {isMc && mcLabel && (
            <li>
              <strong>{t('workflow.adVideo.previewMetaMc')}</strong> {mcLabel}
            </li>
          )}
          {backgroundLabel && (
            <li>
              <strong>{t('workflow.adVideo.previewMetaBg')}</strong> {backgroundLabel}
            </li>
          )}
          <li>
            <strong>{t('workflow.adVideo.previewMetaVoice')}</strong>{' '}
            {voiceGender === 'female'
              ? t('workflow.adVideo.voiceFemale')
              : t('workflow.adVideo.voiceMale')}
          </li>
        </ul>
      </section>
    </aside>
  );
}
