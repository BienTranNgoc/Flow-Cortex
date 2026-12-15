import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import {
  templateName,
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
    available: true,
  },
];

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
  const [hoveredId, setHoveredId] = useState<AdVideoTemplateId | null>(null);
  const list = templates.length > 0 ? templates : FALLBACK_TEMPLATES;

  return (
    <section className="pv-choice-step" aria-label={t('workflow.adVideo.wizard.chooseHeading')}>
      {loading && (
        <BusyRegion label={t('workflow.adVideo.templatesLoading')}>
          <div className="pv-choice-stage">
            <div className="pv-choice-grid">
              <Skeleton shape="card" count={2} />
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
              return (
                <button
                  key={tpl.id}
                  type="button"
                  className="pv-choice-card"
                  disabled={disabled || unavailable}
                  onMouseEnter={() => setHoveredId(tpl.id)}
                  onMouseLeave={() => setHoveredId((current) => (current === tpl.id ? null : current))}
                  onFocus={() => setHoveredId(tpl.id)}
                  onBlur={() => setHoveredId((current) => (current === tpl.id ? null : current))}
                  onClick={() => onChoose(tpl.id)}
                >
                  <TemplateSampleVideo
                    templateId={tpl.id}
                    posterUrl={posterByTemplate[tpl.id]}
                    alt={title}
                    active={!disabled && !unavailable && hoveredId === tpl.id}
                  />
                  <span className="pv-choice-overlay">
                    <span className="pv-choice-title">{title}</span>
                    <span className="pv-choice-cta" aria-hidden="true">
                      {unavailable
                        ? t('workflow.adVideo.templateComingSoon')
                        : t('workflow.adVideo.wizard.chooseAction')}
                    </span>
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      )}
    </section>
  );
}
