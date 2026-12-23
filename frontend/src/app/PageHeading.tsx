import { CaretRight } from '@phosphor-icons/react/dist/csr/CaretRight';
import { Fragment, forwardRef, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import './shellParts.css';

export interface BreadcrumbItem {
  readonly label: string;
  readonly to?: string;
}

interface PageHeadingProps {
  readonly title: string;
  readonly lede?: ReactNode;
  readonly actions?: ReactNode;
  readonly breadcrumbs?: readonly BreadcrumbItem[];
}

/** The first block of a signed-in page; its `h1` is where focus lands after a page change. */
export const PageHeading = forwardRef<HTMLHeadingElement, PageHeadingProps>(function PageHeading(
  { title, lede, actions, breadcrumbs },
  ref,
) {
  const { t } = useTranslation();
  return (
    <div className="page-heading">
      <div className="page-heading__text">
        {breadcrumbs && breadcrumbs.length > 0 && (
          <nav className="page-breadcrumbs" aria-label={t('common.nav.breadcrumbs')}>
            <ol className="page-breadcrumbs__list">
              {breadcrumbs.map((crumb, index) => {
                const isLast = index === breadcrumbs.length - 1;
                return (
                  <Fragment key={`${crumb.label}-${index}`}>
                    {index > 0 && (
                      <li className="page-breadcrumbs__sep" aria-hidden="true">
                        <CaretRight size={12} weight="bold" />
                      </li>
                    )}
                    <li className="page-breadcrumbs__item">
                      {crumb.to && !isLast ? (
                        <Link to={crumb.to} className="page-breadcrumbs__link">
                          {crumb.label}
                        </Link>
                      ) : (
                        <span
                          className="page-breadcrumbs__current"
                          aria-current={isLast ? 'page' : undefined}
                        >
                          {crumb.label}
                        </span>
                      )}
                    </li>
                  </Fragment>
                );
              })}
            </ol>
          </nav>
        )}
        <h1 ref={ref} className="page-heading__title" tabIndex={-1}>
          {title}
        </h1>
        {lede && <p className="page-heading__lede">{lede}</p>}
      </div>
      {actions && <div className="page-heading__actions">{actions}</div>}
    </div>
  );
});
