import { useTranslation } from 'react-i18next';
import {
  templateName,
  templateSummary,
  type ProductVideoTemplateId,
  type ProductVideoTemplateSpec,
  type VoiceGender,
} from './productVideoPresets';

interface ProductVideoTemplateFieldProps {
  templates: ProductVideoTemplateSpec[];
  loading: boolean;
  failed: boolean;
  onRetry: () => void;
  templateId: ProductVideoTemplateId;
  disabled: boolean;
  onSelectTemplate: (next: ProductVideoTemplateId) => void;
}

export function ProductVideoTemplateField({
  templates,
  loading,
  failed,
  onRetry,
  templateId,
  disabled,
  onSelectTemplate,
}: Readonly<ProductVideoTemplateFieldProps>) {
  const { t } = useTranslation();

  return (
    <div className="pv-field">
      <div className="pv-field-header">
        <label id="pv-template-label">{t('workflow.productVideo.templateLabel')}</label>
      </div>
      {loading && (
        <p className="pv-template-status" role="status">
          {t('workflow.productVideo.templatesLoading')}
        </p>
      )}
      {failed && (
        <div className="field-error" role="alert">
          <p>{t('workflow.productVideo.templatesError')}</p>
          <button
            type="button"
            className="pv-secondary-btn"
            onClick={onRetry}
          >
            {t('workflow.productVideo.templatesRetry')}
          </button>
        </div>
      )}
      <div className="pv-template-grid" role="radiogroup" aria-labelledby="pv-template-label">
        {templates.map((tpl) => {
          const active = templateId === tpl.id;
          const unavailable = !tpl.available;
          return (
            <button
              key={tpl.id}
              type="button"
              role="radio"
              aria-checked={active}
              disabled={disabled || unavailable}
              className={active ? 'pv-template-card pv-template-card--active' : 'pv-template-card'}
              onClick={() => onSelectTemplate(tpl.id)}
            >
              <span className="pv-template-title">{templateName(t, tpl.id)}</span>
              <span className="pv-template-summary">{templateSummary(t, tpl.id)}</span>
              {(unavailable || tpl.estimatedCredits != null) && (
                <span className="pv-template-credits">
                  {unavailable
                    ? t('workflow.productVideo.templateComingSoon')
                    : t('workflow.productVideo.templateCredits', {
                        credits: tpl.estimatedCredits,
                      })}
                </span>
              )}
            </button>
          );
        })}
      </div>
    </div>
  );
}

interface ProductVideoAudioVoiceFieldsProps {
  templateId: ProductVideoTemplateId;
  audioMode: 'voice_bgm' | 'music_only';
  voiceGender: VoiceGender;
  disabled: boolean;
  onAudioModeChange: (next: 'voice_bgm' | 'music_only') => void;
  onVoiceGenderChange: (next: VoiceGender) => void;
}

export function ProductVideoAudioVoiceFields({
  templateId,
  audioMode,
  voiceGender,
  disabled,
  onAudioModeChange,
  onVoiceGenderChange,
}: Readonly<ProductVideoAudioVoiceFieldsProps>) {
  const { t } = useTranslation();

  return (
    <>
      {templateId === 'showroom-v1' && (
        <div className="pv-field">
          <div className="pv-field-header">
            <label id="pv-audio-mode-label">{t('workflow.productVideo.audioModeLabel')}</label>
          </div>
          <div
            className="pv-voice-toggle"
            role="radiogroup"
            aria-labelledby="pv-audio-mode-label"
          >
            <button
              type="button"
              role="radio"
              aria-checked={audioMode === 'voice_bgm'}
              disabled={disabled}
              className={audioMode === 'voice_bgm' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onAudioModeChange('voice_bgm')}
            >
              {t('workflow.productVideo.audioVoiceBgm')}
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={audioMode === 'music_only'}
              disabled={disabled}
              className={audioMode === 'music_only' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onAudioModeChange('music_only')}
            >
              {t('workflow.productVideo.audioMusicOnly')}
            </button>
          </div>
        </div>
      )}
      {(templateId !== 'showroom-v1' || audioMode !== 'music_only') && (
        <div className="pv-field">
          <div className="pv-field-header">
            <label id="pv-voice-label">{t('workflow.productVideo.voiceLabel')}</label>
          </div>
          <div className="pv-voice-toggle" role="radiogroup" aria-labelledby="pv-voice-label">
            <button
              type="button"
              role="radio"
              aria-checked={voiceGender === 'male'}
              disabled={disabled}
              className={voiceGender === 'male' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onVoiceGenderChange('male')}
            >
              {t('workflow.productVideo.voiceMale')}
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={voiceGender === 'female'}
              disabled={disabled}
              className={voiceGender === 'female' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onVoiceGenderChange('female')}
            >
              {t('workflow.productVideo.voiceFemale')}
            </button>
          </div>
        </div>
      )}
    </>
  );
}
