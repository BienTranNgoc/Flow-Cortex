import { ArrowRight, FilmStrip, Pause, Play } from '@phosphor-icons/react';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import {
  templateName,
  templateSummary,
  type AdVideoTemplateId,
  type AdVideoTemplateSpec,
} from './adVideoPresets';
import { TemplateSampleVideo } from './TemplateSampleVideo';

interface TemplateChoiceStepProps {
  templates: AdVideoTemplateSpec[];
  loading: boolean;
  failed: boolean;
  onRetry: () => void;
  posterByTemplate: Partial<Record<AdVideoTemplateId, string | undefined>>;
  disabled?: boolean;
  onChoose: (templateId: AdVideoTemplateId) => void;
}

const FALLBACK_TEMPLATES: AdVideoTemplateSpec[] = [
  {
    id: 'showroom-v1',
    version: 1,
    maxProductImages: 3,
    requiredRoles: ['product'],
    optionalRoles: ['background'],
    available: true,
  },
  {
    id: 'mc-v1',
    version: 1,
    maxProductImages: 3,
    requiredRoles: ['product', 'mc'],
    optionalRoles: ['background'],
    available: false,
  },
  {
    id: 'film-v1',
    version: 1,
    maxProductImages: 3,
    requiredRoles: ['product'],
    optionalRoles: [],
    available: false,
  },
];

/** No sample film ships with the app; its card shows the spec in words instead. */
const hasSampleVideo = (id: AdVideoTemplateId) => id !== 'film-v1';

export function TemplateChoiceStep({
  templates,
  loading,
  failed,
  onRetry,
  posterByTemplate,
  disabled = false,
  onChoose,
}: Readonly<TemplateChoiceStepProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const [hoveredId, setHoveredId] = useState<AdVideoTemplateId | null>(null);
  const [previewedId, setPreviewedId] = useState<AdVideoTemplateId | null>(null);
  const list = templates.length > 0 ? templates : FALLBACK_TEMPLATES;

  return (
    <section className="pv-choice-step" aria-label={t('workflow.adVideo.wizard.chooseHeading')}>
      {loading && (
        <BusyRegion label={t('workflow.adVideo.templatesLoading')}>
          <div className="pv-choice-stage">
            <div className="pv-choice-grid">
              <Skeleton shape="card" count={3} />
            </div>
          </div>
        </BusyRegion>
      )}

      {failed && (
        <StatusBlock
          kind="error"
          message={t('workflow.adVideo.templatesError')}
          action={{ label: t('workflow.adVideo.templatesRetry'), onClick: onRetry }}
        />
      )}

      {!loading && !failed && (
        <div className="pv-choice-stage">
          <div className="pv-choice-grid">
            {list.map((tpl) => {
              const unavailable = !tpl.available;
              const title = templateName(t, tpl.id);
              const templateTitleId = `${titleId}-${tpl.id}`;
              const previewing = previewedId === tpl.id;
              return (
                <div key={tpl.id} className="pv-choice-card-shell">
                  <button
                    type="button"
                    className="pv-choice-card"
                    disabled={disabled || unavailable}
                    onMouseEnter={() => setHoveredId(tpl.id)}
                    onMouseLeave={() =>
                      setHoveredId((current) => (current === tpl.id ? null : current))
                    }
                    onFocus={() => setHoveredId(tpl.id)}
                    onBlur={() => setHoveredId((current) => (current === tpl.id ? null : current))}
                    onClick={() => onChoose(tpl.id)}
                  >
                    {hasSampleVideo(tpl.id) ? (
                      <TemplateSampleVideo
                        templateId={tpl.id}
                        posterUrl={posterByTemplate[tpl.id]}
                        alt={title}
                        active={!disabled && !unavailable && (previewedId ?? hoveredId) === tpl.id}
                        manualPlayback={previewing}
                      />
                    ) : (
                      <span className="pv-choice-fallback pv-choice-spec">
                        <FilmStrip size={40} aria-hidden="true" />
                        <span>{templateSummary(t, tpl.id)}</span>
                      </span>
                    )}
                    <span className="pv-choice-overlay">
                      <span id={templateTitleId} className="pv-choice-title">
                        {title}
                      </span>
                      {unavailable ? (
                        <span className="pv-choice-status" aria-hidden="true">
                          {t('workflow.adVideo.templateComingSoon')}
                        </span>
                      ) : (
                        <span className="pv-choice-action" aria-hidden="true">
                          <span>{t('workflow.adVideo.wizard.chooseAction')}</span>
                          <ArrowRight size={12} weight="bold" />
                        </span>
                      )}
                    </span>
                  </button>
                  {!unavailable && hasSampleVideo(tpl.id) && (
                    <button
                      type="button"
                      className="pv-choice-preview-toggle"
                      disabled={disabled}
                      aria-describedby={templateTitleId}
                      aria-pressed={previewing}
                      onClick={() =>
                        setPreviewedId((current) => (current === tpl.id ? null : tpl.id))
                      }
                    >
                      {previewing ? (
                        <Pause size={12} weight="fill" aria-hidden="true" />
                      ) : (
                        <Play size={12} weight="fill" aria-hidden="true" />
                      )}
                      {t('workflow.adVideo.wizard.previewSample')}
                    </button>
                  )}
                </div>
              );
            })}
          </div>
        </div>
      )}
    </section>
  );
}
