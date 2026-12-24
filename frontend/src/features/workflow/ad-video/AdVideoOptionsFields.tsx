import { useTranslation } from 'react-i18next';
import type { AdVideoTemplateId, VoiceGender } from './adVideoPresets';

interface AdVideoAudioVoiceFieldsProps {
  templateId: AdVideoTemplateId;
  audioMode: 'voice_bgm' | 'music_only';
  voiceGender: VoiceGender;
  autoApprove: boolean;
  disabled: boolean;
  onAudioModeChange: (next: 'voice_bgm' | 'music_only') => void;
  onVoiceGenderChange: (next: VoiceGender) => void;
  onAutoApproveChange: (next: boolean) => void;
}

export function AdVideoAudioVoiceFields({
  templateId,
  audioMode,
  voiceGender,
  autoApprove,
  disabled,
  onAudioModeChange,
  onVoiceGenderChange,
  onAutoApproveChange,
}: Readonly<AdVideoAudioVoiceFieldsProps>) {
  const { t } = useTranslation();

  return (
    <div className="pv-audio-group">
      {templateId === 'showroom-v1' && (
        <div className="pv-inline-row">
          <span id="pv-audio-mode-label" className="pv-inline-label">
            {t('workflow.adVideo.audioModeLabel')}
          </span>
          <div
            className="pv-segmented"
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
        <div className="pv-inline-row">
          <span id="pv-voice-label" className="pv-inline-label">
            {t('workflow.adVideo.voiceLabel')}
          </span>
          <div className="pv-segmented" role="radiogroup" aria-labelledby="pv-voice-label">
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
      <div className="pv-inline-row">
        <span id="pv-approval-mode-label" className="pv-inline-label">
          {t('workflow.adVideo.approvalModeLabel')}
        </span>
        <div
          className="pv-segmented"
          role="radiogroup"
          aria-labelledby="pv-approval-mode-label"
        >
          <button
            type="button"
            role="radio"
            aria-checked={!autoApprove}
            disabled={disabled}
            className={!autoApprove ? 'pv-tab pv-tab--active' : 'pv-tab'}
            onClick={() => onAutoApproveChange(false)}
          >
            {t('workflow.adVideo.approvalManual')}
          </button>
          <button
            type="button"
            role="radio"
            aria-checked={autoApprove}
            disabled={disabled}
            className={autoApprove ? 'pv-tab pv-tab--active' : 'pv-tab'}
            onClick={() => onAutoApproveChange(true)}
          >
            {t('workflow.adVideo.approvalAuto')}
          </button>
        </div>
      </div>
      {autoApprove && (
        <p className="field-hint">
          {templateId === 'mc-v1'
            ? t('workflow.adVideo.approvalAutoHintMc')
            : t('workflow.adVideo.approvalAutoHint')}
        </p>
      )}
    </div>
  );
}
