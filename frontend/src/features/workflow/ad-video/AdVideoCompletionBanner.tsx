import { ArrowRightIcon, CheckIcon } from '@phosphor-icons/react';
import type { RefObject } from 'react';
import { useTranslation } from 'react-i18next';

export const AD_VIDEO_COMPLETION_DELAY_MS = 1800;

interface AdVideoCompletionBannerProps {
  stepCount: number;
  onViewNow: () => void;
  bannerRef?: RefObject<HTMLElement>;
}

const nodiOutline = { stroke: 'var(--nodi-ink)', strokeLinecap: 'round', fill: 'none' } as const;
const nodiLimb = { stroke: 'var(--nodi-body)', strokeLinecap: 'round', fill: 'none' } as const;

function NodiHappyAvatar() {
  return (
    <svg className="pv-nodi-celebrate-svg" viewBox="0 0 120 120" aria-hidden="true">
      <path
        d="M20 84C20 44 38 22 60 22S100 44 100 84Q95 92 90 86Q85 92 80 86Q75 92 70 86Q65 92 60 86Q55 92 50 86Q45 92 40 86Q35 92 30 86Q25 92 20 84Z"
        fill="var(--nodi-body)"
        stroke="var(--nodi-ink)"
        strokeWidth="5"
        strokeLinejoin="round"
      />
      <path
        d="M30 54Q33 40 44 34"
        stroke="var(--nodi-eye)"
        strokeWidth="4"
        strokeLinecap="round"
        fill="none"
        opacity=".85"
      />
      <circle cx="33" cy="70" r="4.5" fill="var(--nodi-cheek)" />
      <circle cx="88" cy="70" r="4.5" fill="var(--nodi-blush)" opacity=".75" />
      <path d="M40 61Q48 50 56 61" strokeWidth="4.5" strokeLinejoin="round" {...nodiOutline} />
      <path d="M66 61Q74 50 82 61" strokeWidth="4.5" strokeLinejoin="round" {...nodiOutline} />
      <path
        d="M51 71Q61 85 71 71Z"
        fill="var(--nodi-ink)"
        stroke="var(--nodi-ink)"
        strokeWidth="3"
        strokeLinejoin="round"
      />
      <path d="M56 77Q61 81 66 77" fill="var(--nodi-blush)" />
      <path d="M44 88C44 98 40 104 40 112" strokeWidth="10" {...nodiOutline} />
      <path d="M44 88C44 98 40 104 40 112" strokeWidth="5" {...nodiLimb} />
      <path d="M76 88C76 98 80 104 80 112" strokeWidth="10" {...nodiOutline} />
      <path d="M76 88C76 98 80 104 80 112" strokeWidth="5" {...nodiLimb} />
    </svg>
  );
}

export function AdVideoCompletionBanner({
  stepCount,
  onViewNow,
  bannerRef,
}: Readonly<AdVideoCompletionBannerProps>) {
  const { t } = useTranslation();

  return (
    <section
      ref={bannerRef}
      className="pv-completion-banner"
      role="status"
      aria-live="polite"
      aria-label={t('workflow.adVideo.completionBanner.title')}
    >
      <div className="pv-completion-banner-row">
        <div className="pv-completion-banner-left">
          <div className="pv-completion-nodi-wrap">
            <NodiHappyAvatar />
            <span className="pv-completion-nodi-badge" aria-hidden="true">
              <CheckIcon size={12} weight="bold" />
            </span>
          </div>
          <div className="pv-completion-copy">
            <span className="pv-completion-kicker">
              {t('workflow.adVideo.completionBanner.kicker')}
            </span>
            <p className="pv-completion-title">
              {t('workflow.adVideo.completionBanner.title')}
            </p>
            <p className="pv-completion-sub">
              {t('workflow.adVideo.completionBanner.subtitle', { count: stepCount })}
            </p>
          </div>
        </div>
        <button type="button" className="primary-button pv-completion-cta" onClick={onViewNow}>
          <span>{t('workflow.adVideo.completionBanner.viewNow')}</span>
          <ArrowRightIcon size={16} aria-hidden="true" />
        </button>
      </div>
      <div className="pv-completion-countdown" aria-hidden="true">
        <div className="pv-completion-countdown-fill" />
      </div>
    </section>
  );
}
