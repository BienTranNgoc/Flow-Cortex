import { forwardRef, type ReactNode } from 'react';
import { cn } from '../lib/cn';
import './PageHeader.css';

export interface PageHeaderProps {
  readonly title: string;
  readonly lede?: ReactNode;
  /** A way back, before the title. */
  readonly leading?: ReactNode;
  /** Status, deadline and the like, beside the title. */
  readonly meta?: ReactNode;
  readonly actions?: ReactNode;
  /** `compact` heads a work screen; `hero` is the centred greeting on Home. */
  readonly size?: 'page' | 'compact' | 'hero' | undefined;
  readonly className?: string | undefined;
}

/** The first block of a page. The ref is its `h1`, where focus lands after a page change. */
export const PageHeader = forwardRef<HTMLHeadingElement, PageHeaderProps>(function PageHeader(
  { title, lede, leading, meta, actions, size = 'page', className },
  ref,
) {
  return (
    <div className={cn('fc-page-header', `fc-page-header--${size}`, className)}>
      {leading && <div className="fc-page-header__group">{leading}</div>}
      <div className="fc-page-header__text">
        <div className="fc-page-header__heading">
          <h1 ref={ref} className="fc-page-header__title" tabIndex={-1}>
            {title}
          </h1>
          {meta && <div className="fc-page-header__group">{meta}</div>}
        </div>
        {lede && <p className="fc-page-header__lede">{lede}</p>}
      </div>
      {actions && <div className="fc-page-header__group">{actions}</div>}
    </div>
  );
});
