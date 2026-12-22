import { useTranslation } from 'react-i18next';
import { Link, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { useFeatures } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { parse } from './runHistoryRules';
import { usePendingApprovalCount } from './useRunHistory';
import './RunsHubHeader.css';

const tabs = [
  { id: 'runs', to: '/runs', label: 'runHistory.hub.all' },
  { id: 'approval', to: '/runs?status=waiting_approval', label: 'runHistory.hub.approval' },
  { id: 'batches', to: '/runs/batches', label: 'batches.page.link' },
  { id: 'schedules', to: '/runs/schedules', label: 'schedules.link.schedules' },
] as const;

interface RunsHubHeaderProps {
  readonly page: 'runs' | 'batches' | 'schedules';
}

export function RunsHubHeader({ page }: RunsHubHeaderProps) {
  const { t } = useTranslation();
  const [search] = useSearchParams();
  const active = page === 'runs' && parse(search).status === 'waiting_approval' ? 'approval' : page;
  const schedules = useFeatures().schedules;
  const approval = usePendingApprovalCount();

  return (
    <header className="runs-hub-header">
      <PageHeading
        title={t('runHistory.hub.title')}
        lede={t('runHistory.hub.lede')}
      />
      <nav className="page-tabs runs-hub-header__tabs" aria-label={t('runHistory.hub.navigation')}>
        {tabs
          .filter((tab) => schedules || tab.id !== 'schedules')
          .map((tab) => (
            <Link
              key={tab.id}
              to={tab.to}
              className="page-tabs__item"
              aria-current={active === tab.id ? 'page' : undefined}
            >
              {t(tab.label)}
              {tab.id === 'approval' && approval.data !== undefined && (
                <span className="runs-hub-header__badge">
                  {formatNumber(approval.data, activeLocale())}
                </span>
              )}
            </Link>
          ))}
      </nav>
    </header>
  );
}
