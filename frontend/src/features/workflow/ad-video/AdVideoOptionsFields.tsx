import { useTranslation } from 'react-i18next';
import {
  templateName,
  templateSummary,
  type AdVideoTemplateId,
  type AdVideoTemplateSpec,
  type VoiceGender,
} from './adVideoPresets';

interface AdVideoTemplateFieldProps {
  templates: AdVideoTemplateSpec[];
  loading: boolean;
  failed: boolean;
  onRetry: () => void;
  templateId: AdVideoTemplateId;
  disabled: boolean;
  onSelectTemplate: (next: AdVideoTemplateId) => void;
}

export function AdVideoTemplateField({
  templates,
  loading,
  failed,
  onRetry,
  templateId,
  disabled,
  onSelectTemplate,
}: Readonly<AdVideoTemplateFieldProps>) {
  const { t } = useTranslation();

  return (
    <div className="pv-field">
      <div className="pv-field-header">
        <label id="pv-template-label">{t('workflow.adVideo.templateLabel')}</label>
      </div>
      {loading && (
        <p className="pv-template-status" role="status">
          {t('workflow.adVideo.templatesLoading')}
        </p>
      )}
      {failed && (
        <div className="field-error" role="alert">
          <p>{t('workflow.adVideo.templatesError')}</p>
          <button
            type="button"
            className="pv-secondary-btn"
            onClick={onRetry}
          >
            {t('workflow.adVideo.templatesRetry')}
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
                    ? t('workflow.adVideo.templateComingSoon')
                    : t('workflow.adVideo.templateCredits', {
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

interface AdVideoAudioVoiceFieldsProps {
  templateId: AdVideoTemplateId;
  audioMode: 'voice_bgm' | 'music_only';
  voiceGender: VoiceGender;
  disabled: boolean;
  onAudioModeChange: (next: 'voice_bgm' | 'music_only') => void;
  onVoiceGenderChange: (next: VoiceGender) => void;
}

export function AdVideoAudioVoiceFields({
  templateId,
  audioMode,
  voiceGender,
  disabled,
  onAudioModeChange,
  onVoiceGenderChange,
}: Readonly<AdVideoAudioVoiceFieldsProps>) {
  const { t } = useTranslation();

  return (
    <>
      {templateId === 'showroom-v1' && (
        <div className="pv-field">
          <div className="pv-field-header">
            <label id="pv-audio-mode-label">{t('workflow.adVideo.audioModeLabel')}</label>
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
              {t('workflow.adVideo.audioVoiceBgm')}
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={audioMode === 'music_only'}
              disabled={disabled}
              className={audioMode === 'music_only' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onAudioModeChange('music_only')}
            >
              {t('workflow.adVideo.audioMusicOnly')}
            </button>
          </div>
        </div>
      )}
      {(templateId !== 'showroom-v1' || audioMode !== 'music_only') && (
        <div className="pv-field">
          <div className="pv-field-header">
            <label id="pv-voice-label">{t('workflow.adVideo.voiceLabel')}</label>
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
              {t('workflow.adVideo.voiceMale')}
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={voiceGender === 'female'}
              disabled={disabled}
              className={voiceGender === 'female' ? 'pv-tab pv-tab--active' : 'pv-tab'}
              onClick={() => onVoiceGenderChange('female')}
            >
              {t('workflow.adVideo.voiceFemale')}
            </button>
          </div>
        </div>
      )}
    </>
  );
}
