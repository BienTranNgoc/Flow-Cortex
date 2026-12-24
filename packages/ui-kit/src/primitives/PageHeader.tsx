import * as React from 'react';
import { cn } from '../lib/cn';

export interface PageHeaderBreadcrumb {
  label: React.ReactNode;
  href?: string | undefined;
  render?: React.ReactNode;
}

export interface PageHeaderProps extends Omit<React.HTMLAttributes<HTMLElement>, 'title'> {
  title: React.ReactNode;
  description?: React.ReactNode;
  breadcrumbs?: readonly PageHeaderBreadcrumb[] | undefined;
  breadcrumbsLabel?: string | undefined;
  chips?: React.ReactNode;
  actions?: React.ReactNode;
}

function hasContent(node: React.ReactNode): boolean {
  return node !== undefined && node !== null && node !== false && node !== '';
}

export function PageHeader({
  title,
  description,
  breadcrumbs,
  breadcrumbsLabel,
  chips,
  actions,
  className,
  ...rest
}: PageHeaderProps): React.ReactElement {
  const showBreadcrumbs = breadcrumbs !== undefined && breadcrumbs.length > 0;

  return (
    <header className={cn('flex flex-col gap-3', className)} {...rest}>
      {showBreadcrumbs ? (
        <nav {...(breadcrumbsLabel !== undefined ? { 'aria-label': breadcrumbsLabel } : {})}>
          <ol className="flex flex-wrap items-center gap-1.5 text-[length:var(--fs-sm)] text-ink-4">
            {breadcrumbs.map((crumb, index) => {
              const isLast = index === breadcrumbs.length - 1;
              return (
                <li key={index} className="inline-flex items-center gap-1.5">
                  {index > 0 ? (
                    <span aria-hidden="true" className="text-ink-5">
                      /
                    </span>
                  ) : null}
                  {crumb.render !== undefined && crumb.render !== null ? (
                    <span className="transition-colors duration-[var(--dur-quick)] hover:text-ink">
                      {crumb.render}
                    </span>
                  ) : crumb.href !== undefined && !isLast ? (
                    <a
                      href={crumb.href}
                      className="rounded-[var(--radius-sm)] transition-colors duration-[var(--dur-quick)] hover:text-ink focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
                    >
                      {crumb.label}
                    </a>
                  ) : (
                    <span
                      {...(isLast ? { 'aria-current': 'page' as const } : {})}
                      className={cn(isLast ? 'font-medium text-ink-2' : undefined)}
                    >
                      {crumb.label}
                    </span>
                  )}
                </li>
              );
            })}
          </ol>
        </nav>
      ) : null}

      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0 flex-1 space-y-1.5">
          <h1 className="text-[length:var(--fs-2xl)] font-semibold leading-tight tracking-tight text-ink">
            {title}
          </h1>
          {hasContent(description) ? (
            <p className="max-w-[60ch] text-[length:var(--fs-sm)] leading-relaxed text-ink-4">
              {description}
            </p>
          ) : null}
          {hasContent(chips) ? (
            <div className="flex flex-wrap items-center gap-2 pt-1">{chips}</div>
          ) : null}
        </div>
        {hasContent(actions) ? (
          <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>
        ) : null}
      </div>
    </header>
  );
}
