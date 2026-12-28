import type { ReactNode } from 'react';

interface PageHeadingProps {
  readonly title: string;
  readonly description?: string | undefined;
  readonly actions?: ReactNode;
}

/** Shared page header for every admin screen: h1, optional lede and wrapping actions. */
export function PageHeading({ title, description, actions }: Readonly<PageHeadingProps>) {
  return (
    <header className="cortex-admin-page-heading">
      <div>
        <h1>{title}</h1>
        {description && <p className="cortex-admin-page-description">{description}</p>}
      </div>
      {actions && <div className="cortex-admin-page-heading__actions">{actions}</div>}
    </header>
  );
}
