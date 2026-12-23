import { ArrowRight, Sparkle } from '@phosphor-icons/react';
import { useId, useState, type KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Skeleton } from '../Skeleton';

export interface ShowcaseCardItem {
  readonly key: string;
  readonly to: string;
  readonly title: string;
  readonly description: string;
  readonly badge: string;
  readonly coverSrc: string;
}

interface HomeShowcaseProps {
  readonly items: readonly ShowcaseCardItem[];
  readonly loading: boolean;
}

export function HomeShowcase({ items, loading }: HomeShowcaseProps) {
  const { t } = useTranslation();
  const titleId = useId();
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);

  if (!loading && items.length === 0) return null;

  const onTileKeyDown = (event: KeyboardEvent<HTMLAnchorElement>, key: string) => {
    if (event.key === 'Escape') {
      setDismissedKey(key);
    }
  };

  return (
    <section
      className="home-showcase"
      data-testid="home-section-showcase"
      aria-labelledby={titleId}
    >
      <header className="home-section-head">
        <h2 id={titleId} className="home-section-title">
          {t('common.home.showcase.title')}
        </h2>
      </header>

      <div
        className={
          items.length === 1 && !loading
            ? 'home-showcase__grid home-showcase__grid--single'
            : 'home-showcase__grid'
        }
        aria-busy={loading || undefined}
      >
        {loading ? (
          <Skeleton shape="card" count={2} />
        ) : (
          items.map((item) => (
            <Link
              key={item.key}
              to={item.to}
              className="home-showcase__tile"
              data-dismissed={dismissedKey === item.key ? 'true' : undefined}
              onMouseLeave={() => {
                if (dismissedKey === item.key) setDismissedKey(null);
              }}
              onBlur={() => {
                if (dismissedKey === item.key) setDismissedKey(null);
              }}
              onKeyDown={(e) => onTileKeyDown(e, item.key)}
            >
              <div className="home-showcase__media">
                <img src={item.coverSrc} alt="" className="home-showcase__img" loading="lazy" />
                <span className="home-showcase__badge">
                  <Sparkle size={13} aria-hidden="true" />
                  {item.badge}
                </span>

                <div className="home-showcase__overlay" aria-hidden="true">
                  <span className="home-showcase__ov-title">{item.title}</span>
                  <span className="home-showcase__ov-desc">{item.description}</span>
                  <span className="home-showcase__pill">
                    {t('common.home.showcase.cta')}
                    <ArrowRight size={14} weight="bold" />
                  </span>
                </div>
              </div>

              <div className="home-showcase__caption">
                <span className="home-showcase__caption-title">{item.title}</span>
                <span className="home-showcase__caption-cta" aria-hidden="true">
                  {t('common.home.showcase.cta')}
                  <ArrowRight size={14} weight="bold" />
                </span>
              </div>
            </Link>
          ))
        )}
      </div>
    </section>
  );
}
