import type { ReactNode } from 'react';
import { cn } from '../lib/cn';
import './PageLayout.css';

export interface PageLayoutProps {
  readonly width?: 'prose' | 'form' | 'page' | 'full' | undefined;
  /**
   * `workspace` fills the height its container gives it from 1024px up and leaves scrolling to its
   * own panes. The app's shell finds it by `data-page-mode` to drop the footer and set that height.
   */
  readonly mode?: 'scroll' | 'workspace' | undefined;
  readonly children: ReactNode;
  readonly className?: string | undefined;
}

export function PageLayout({
  width = 'page',
  mode = 'scroll',
  children,
  className,
}: Readonly<PageLayoutProps>) {
  return (
    <div
      className={cn('fc-page', `fc-page--${width}`, `fc-page--${mode}`, className)}
      data-page-mode={mode}
    >
      {children}
    </div>
  );
}
