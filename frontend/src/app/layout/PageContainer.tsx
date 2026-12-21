import type { ReactNode } from 'react';
import './pageTemplates.css';

export type PageTemplateVariant = 'launchpad' | 'directory' | 'detail' | 'settings' | 'full';

export interface PageContainerProps {
  readonly variant: PageTemplateVariant;
  readonly className?: string;
  readonly as?: 'div' | 'section';
  readonly children: ReactNode;
}

/** Standard width and rhythm wrapper for the 4 page layout templates (T1-T4) plus full-bleed canvases. */
export function PageContainer({
  variant,
  className,
  as: Tag = 'div',
  children,
}: PageContainerProps) {
  const classes = ['page-container', `page-container--${variant}`, className]
    .filter(Boolean)
    .join(' ');
  return (
    <Tag className={classes} data-template={variant}>
      {children}
    </Tag>
  );
}
