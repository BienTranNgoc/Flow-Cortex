import { Trans, useTranslation } from 'react-i18next';
import { Link, Navigate, NavLink, useSearchParams } from 'react-router-dom';
import { demoPagesEnabled } from '../../app/featureFlags';
import { ReaderContents } from '../../app/layout/reader/ReaderContents';
import { PageHeading } from '../../app/PageHeading';
import './DocsPage.css';

type Tab = 'overview' | 'api' | 'guides';

const AUTH_SNIPPET = `POST /api/v1/auth/login
Content-Type: application/json

{ "email": "you@example.com", "password": "••••••••" }

200 → { "accessToken": "eyJ…", "expiresIn": 3600 }`;

const ENDPOINTS = [
  { method: 'GET', path: '/api/v1/workflows', key: 'common.docs.api.listWorkflows' },
  { method: 'POST', path: '/api/v1/workflows/{id}/runs', key: 'common.docs.api.startRun' },
  { method: 'GET', path: '/api/v1/runs/{id}', key: 'common.docs.api.readRun' },
  { method: 'GET', path: '/api/v1/runs/{id}/review-tasks', key: 'common.docs.api.listReviewTasks' },
] as const;

const CODE = <code />;

export interface DocsPageProps {
  readonly initialTab?: 'api' | 'guides';
}

const LEGACY_TAB_PATH: Record<string, string> = { api: '/docs/api', guides: '/docs/guides' };
const DOCS_TABS = [
  { id: 'overview', to: '/docs' },
  { id: 'api', to: '/docs/api' },
  { id: 'guides', to: '/docs/guides' },
] as const;
const DOCS_HEADINGS = {
  overview: [{ id: 'where-to-start', key: 'common.docs.overview.whereToStart' }],
  api: [
    { id: 'authentication', key: 'common.docs.api.authentication' },
    { id: 'endpoints', key: 'common.docs.api.workflows' },
    { id: 'errors', key: 'common.docs.api.errors' },
  ],
  guides: [{ id: 'guides', key: 'common.docs.tabs.guides' }],
} as const;

export function DocsPage({ initialTab }: Readonly<DocsPageProps>) {
  const { t } = useTranslation();
  const [searchParams] = useSearchParams();
  const legacyPath = LEGACY_TAB_PATH[searchParams.get('tab') ?? ''];
  const active: Tab = initialTab ?? 'overview';
  const showDemoPages = demoPagesEnabled();

  if (legacyPath) {
    return <Navigate to={legacyPath} replace />;
  }

  return (
    <div className="docs-page">
      <PageHeading title={t('common.docs.title')} lede={t('common.docs.subtitle')} />
      <nav className="page-tabs page-tabs--pills" aria-label={t('common.docs.navigation')}>
        {DOCS_TABS.map(({ id, to }) => (
          <NavLink key={id} to={to} end className="page-tabs__item">
            {t(`common.docs.tabs.${id}`)}
          </NavLink>
        ))}
      </nav>

      <div className="reader-layout">
        <div className="reader-layout__grid">
          <ReaderContents
            headings={DOCS_HEADINGS[active].map(({ id, key }) => ({ id, label: t(key) }))}
            related={<Link to="/legal">{t('common.docs.legal')}</Link>}
          />
          <div className="reader-layout__body">
            {active === 'overview' && (
              <section className="docs-page__section">
                <h2>{t('common.docs.tabs.overview')}</h2>
                <p>{t('common.docs.overview.body')}</p>
                <h3 id="where-to-start">{t('common.docs.overview.whereToStart')}</h3>
                <ul>
                  <li>
                    <Link to="/docs/guides">{t('common.docs.overview.readGuide')}</Link>
                  </li>
                  <li>
                    <Link to="/docs/api">{t('common.docs.overview.browseApi')}</Link>
                  </li>
                  <li>
                    <Link to="/workflows">{t('common.docs.overview.openEditor')}</Link>
                  </li>
                </ul>
              </section>
            )}

            {active === 'api' && (
              <section className="docs-page__section">
                <h2>{t('common.docs.tabs.api')}</h2>
                <p>
                  <Trans i18nKey="common.docs.api.intro" components={{ code: CODE }} />
                </p>

                <h3 id="authentication">{t('common.docs.api.authentication')}</h3>
                <pre className="docs-page__snippet">
                  <code>{AUTH_SNIPPET}</code>
                </pre>

                <h3 id="endpoints">{t('common.docs.api.workflows')}</h3>
                <ul className="docs-page__endpoints">
                  {ENDPOINTS.map(({ method, path, key }) => (
                    <li key={path}>
                      <span className="docs-page__method" data-method={method}>
                        {method}
                      </span>{' '}
                      <code>{path}</code> {t(key)}
                    </li>
                  ))}
                </ul>

                <h3 id="errors">{t('common.docs.api.errors')}</h3>
                <p>
                  <Trans i18nKey="common.docs.api.errorsBody" components={{ code: CODE }} />
                </p>
                <p className="docs-page__hint">
                  <Trans i18nKey="common.docs.api.schemaHint" components={{ code: CODE }} />
                </p>
              </section>
            )}

            {active === 'guides' && (
              <section className="docs-page__section">
                <h2 id="guides">{t('common.docs.tabs.guides')}</h2>
                <ul>
                  <li>
                    <Trans
                      i18nKey="common.docs.guides.firstRun"
                      components={{ strong: <strong />, homeLink: <Link to="/" /> }}
                    />
                  </li>
                  <li>
                    <Trans
                      i18nKey={
                        showDemoPages
                          ? 'common.docs.guides.approveOnRuns'
                          : 'common.docs.guides.approveOnRun'
                      }
                      components={{ strong: <strong />, em: <em />, runsLink: <Link to="/runs" /> }}
                    />
                  </li>
                  {showDemoPages && (
                    <li>
                      <Trans
                        i18nKey="common.docs.guides.byoProvider"
                        components={{
                          strong: <strong />,
                          integrationsLink: <Link to="/integrations" />,
                        }}
                      />
                    </li>
                  )}
                </ul>
              </section>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
