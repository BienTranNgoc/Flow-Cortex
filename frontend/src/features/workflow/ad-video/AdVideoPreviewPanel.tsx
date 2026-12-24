import { FilmSlate, ImageSquare } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { formatCredits } from '../../credits/formatCredits';
import { activeLocale } from '../../../lib/i18n';
import { templateName, type AdVideoTemplateId, type VoiceGender } from './adVideoPresets';

interface AdVideoPreviewPanelProps {
  productName: string;
  description: string;
  previewUrl: string | null;
  templateId?: AdVideoTemplateId;
  audioMode?: 'voice_bgm' | 'music_only';
  voiceGender?: VoiceGender;
  autoApprove?: boolean;
  mcLabel?: string | null;
  backgroundLabel?: string | null;
  imageCount?: number;
  estimatedCredits?: number | null | undefined;
  formId?: string;
  submitLabel?: string;
  submitDisabled?: boolean;
  submitBusy?: boolean;
  /** Why the start button is closed; shown above it and referenced by `aria-describedby`. */
  submitReason?: { id: string; text: string } | null;
  /** A heads-up beside the start button (not a refusal); also referenced by `aria-describedby`. */
  submitNote?: { id: string; text: string } | null;
}

/** Sticky live preview in the template's ratio, dynamic summary, and primary CTA footer. */
export function AdVideoPreviewPanel({
  productName,
  description,
  previewUrl,
  templateId = 'showroom-v1',
  audioMode = 'voice_bgm',
  voiceGender = 'male',
  autoApprove = false,
  mcLabel,
  backgroundLabel,
  imageCount = 0,
  estimatedCredits,
  formId,
  submitLabel,
  submitDisabled = false,
  submitBusy = false,
  submitReason = null,
  submitNote = null,
}: Readonly<AdVideoPreviewPanelProps>) {
  const { t } = useTranslation();
  const isMc = templateId === 'mc-v1';
  const isFilm = templateId === 'film-v1';
  const musicOnly = !isMc && audioMode === 'music_only';
  let audioLabel: string;
  if (musicOnly) {
    audioLabel = t('workflow.adVideo.audioMusicOnly');
  } else if (voiceGender === 'female') {
    audioLabel = t('workflow.adVideo.voiceFemale');
  } else {
    audioLabel = t('workflow.adVideo.voiceMale');
  }

  return (
    <aside className="pv-preview-panel">
      <section className="pv-studio-card" aria-label={t('workflow.adVideo.previewHeading')}>
        <div className="pv-panel-heading">
          <h2>{t('workflow.adVideo.previewHeading')}</h2>
          <span className="pv-pill pv-pill--accent">
            {t(isFilm ? 'workflow.adVideo.film.aspect' : 'workflow.adVideo.previewBadge')}
          </span>
        </div>

        <div className="pv-phone-stage">
          <div className={isFilm ? 'pv-phone-frame pv-phone-frame--wide' : 'pv-phone-frame'}>
            <div className="pv-phone-media">
              {previewUrl ? (
                <img
                  src={previewUrl}
                  alt={t('workflow.adVideo.imagePreviewAlt')}
                  className="pv-phone-product-img"
                />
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
                {description.trim() ||
                  t(
                    isFilm
                      ? 'workflow.adVideo.film.previewDesc'
                      : 'workflow.adVideo.previewPlaceholderDesc',
                  )}
              </p>
            </div>
          </div>
        </div>

        <dl className="pv-preview-summary">
          <div className="pv-preview-row">
            <dt>{t('workflow.adVideo.previewMetaTemplate')}</dt>
            <dd>
              {isFilm
                ? templateName(t, templateId)
                : isMc
                  ? t('workflow.adVideo.previewMetaTemplateMc')
                  : t('workflow.adVideo.previewMetaTemplateShowroom')}
            </dd>
          </div>
          <div className="pv-preview-row">
            <dt>{t('workflow.adVideo.previewMetaImages')}</dt>
            <dd>{t('workflow.adVideo.previewMetaImagesValue', { count: imageCount })}</dd>
          </div>
          {isMc && mcLabel && (
            <div className="pv-preview-row">
              <dt>{t('workflow.adVideo.previewMetaMc')}</dt>
              <dd>{mcLabel}</dd>
            </div>
          )}
          {isFilm ? (
            <>
              <div className="pv-preview-row">
                <dt>{t('workflow.adVideo.film.previewDuration')}</dt>
                <dd>{t('workflow.adVideo.film.duration')}</dd>
              </div>
              <div className="pv-preview-row">
                <dt>{t('workflow.adVideo.previewMetaAudio')}</dt>
                <dd>{t('workflow.adVideo.film.audio')}</dd>
              </div>
            </>
          ) : (
            <>
              <div className="pv-preview-row">
                <dt>{t('workflow.adVideo.previewMetaBg')}</dt>
                <dd>{backgroundLabel || t('workflow.adVideo.bgAuto')}</dd>
              </div>
              <div className="pv-preview-row">
                <dt>
                  {musicOnly
                    ? t('workflow.adVideo.previewMetaAudio')
                    : t('workflow.adVideo.previewMetaVoice')}
                </dt>
                <dd>{audioLabel}</dd>
              </div>
              <div className="pv-preview-row">
                <dt>{t('workflow.adVideo.previewMetaApproval')}</dt>
                <dd>
                  {autoApprove
                    ? t(isMc ? 'workflow.adVideo.approvalAutoMc' : 'workflow.adVideo.approvalAuto')
                    : t('workflow.adVideo.approvalManual')}
                </dd>
              </div>
            </>
          )}
        </dl>

        {formId && submitLabel && (
          <div className="pv-preview-footer">
            {typeof estimatedCredits === 'number' && (
              <div className="pv-preview-cost">
                <span className="pv-preview-cost-label">
                  {t('workflow.adVideo.wizard.estimatedCostLabel')}
                </span>
                <strong className="pv-preview-cost-value">
                  {t('workflow.adVideo.creditsBadge', {
                    amount: formatCredits(estimatedCredits, activeLocale()),
                  })}
                </strong>
              </div>
            )}
            {submitReason && (
              <p id={submitReason.id} className="pv-preview-note">
                {submitReason.text}
              </p>
            )}
            <button
              type="submit"
              form={formId}
              className="primary-button pv-preview-cta"
              aria-busy={submitBusy}
              aria-describedby={
                [submitReason?.id, submitNote?.id].filter(Boolean).join(' ') || undefined
              }
              disabled={submitDisabled}
            >
              <FilmSlate size={17} aria-hidden="true" />
              <span>{submitLabel}</span>
            </button>
            {submitNote && (
              <p id={submitNote.id} className="pv-preview-note">
                {submitNote.text}
              </p>
            )}
          </div>
        )}
      </section>
    </aside>
  );
}
