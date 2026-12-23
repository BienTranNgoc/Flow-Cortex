import type { ReactNode } from 'react';
import { cn } from '../lib/cn';
import type { LinkTarget } from './linkTarget';
import './Card.css';

export interface CardProps extends LinkTarget {
  /** With `href` or `to` the title is the card's one link, and the whole card opens it. */
  readonly title?: string | undefined;
  readonly titleAs?: 'h2' | 'h3' | undefined;
  readonly media?: ReactNode;
  readonly children?: ReactNode;
  /** Further actions, kept outside the link. */
  readonly footer?: ReactNode;
  readonly padding?: 'none' | 'sm' | 'md' | undefined;
  readonly selected?: boolean | undefined;
  readonly className?: string | undefined;
}

export function Card({
  title,
  titleAs: Heading = 'h3',
  media,
  children,
  footer,
  padding = 'md',
  selected = false,
  className,
  as: Component = 'a',
  href,
  to,
}: Readonly<CardProps>) {
  const linked = title !== undefined && (href !== undefined || to !== undefined);
  const current = selected || undefined;

  return (
    <div
      className={cn(
        'fc-card',
        `fc-card--pad-${padding}`,
        linked && 'fc-card--linked',
        selected && 'fc-card--selected',
        className,
      )}
      aria-current={linked ? undefined : current}
    >
      {media && <div className="fc-card__media">{media}</div>}
      <div className="fc-card__body">
        {title !== undefined && (
          <Heading className="fc-card__title">
            {linked ? (
              <Component href={href} to={to} className="fc-card__link" aria-current={current}>
                {title}
              </Component>
            ) : (
              title
            )}
          </Heading>
        )}
        {children}
      </div>
      {footer && <div className="fc-card__footer">{footer}</div>}
    </div>
  );
}
