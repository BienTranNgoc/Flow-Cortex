import type { AssetItemResponse } from '@flow-cortex/api-client';
import { ArrowLeft, DownloadSimple, PencilSimple, Star, Tag, Trash } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { activeLocale } from '../../lib/i18n';
import { formatBytes, formatWhen } from './assetFormat';
import { isNotFound } from './assetsApi';
import { AssetDialogs, type DialogRequest } from './components/AssetDialogs';
import { AssetViewer } from './components/AssetViewer';
import { useAssetActions, type Notice } from './hooks/useAssetActions';
import { useAsset } from './hooks/useAssetQueries';
import './assets.css';

function Details({ asset, onTags }: Readonly<{ asset: AssetItemResponse; onTags: () => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    <section className="assets-details">
      <h2>{t('assets.detail.info')}</h2>
      <dl className="assets-details__list">
        <div>
          <dt>{t('assets.detail.fields.title')}</dt>
          <dd>{asset.title}</dd>
        </div>
        <div>
          <dt>{t('assets.detail.fields.kind')}</dt>
          <dd>{t(`assets.kind.${asset.kind}`)}</dd>
        </div>
        <div>
          <dt>{t('assets.detail.fields.mime')}</dt>
          <dd>{asset.mimeType}</dd>
        </div>
        <div>
          <dt>{t('assets.detail.fields.size')}</dt>
          <dd className="assets-num">{formatBytes(asset.bytes, locale)}</dd>
        </div>
        <div>
          <dt>{t('assets.detail.fields.created')}</dt>
          <dd className="assets-num">
            <time dateTime={asset.createdAt}>{formatWhen(asset.createdAt, locale)}</time>
          </dd>
        </div>
        <div>
          <dt>{t('assets.detail.fields.source')}</dt>
          <dd>{t(`assets.detail.source.${asset.source}`)}</dd>
        </div>
        <div className="assets-details__tags">
          <dt>{t('assets.detail.fields.tags')}</dt>
          <dd>
            {asset.tags.length === 0 ? (
              t('assets.detail.noTags')
            ) : (
              <ul className="assets-chips">
                {asset.tags.map((tag) => (
                  <li key={tag} className="assets-chip">
                    {tag}
                  </li>
                ))}
              </ul>
            )}
            <button type="button" className="assets-link-button" onClick={onTags}>
              {t('assets.actions.tags')}
            </button>
          </dd>
        </div>
        {(asset.runId || asset.workflowId) && (
          <div className="assets-details__origin">
            <dt>{t('assets.detail.fields.origin')}</dt>
            <dd className="assets-details__links">
              {asset.runId && (
                <Link
                  className="action-link"
                  to={
                    asset.workflowId
                      ? `/workflows/${asset.workflowId}/runs/${asset.runId}`
                      : `/runs/${asset.runId}`
                  }
                >
                  {t('assets.detail.openRun')}
                </Link>
              )}
              {asset.workflowId && (
                <Link className="action-link" to={`/workflows/${asset.workflowId}`}>
                  {asset.workflowName
                    ? t('assets.detail.openWorkflow', { name: asset.workflowName })
                    : t('assets.detail.openWorkflowPlain')}
                </Link>
              )}
            </dd>
          </div>
        )}
      </dl>
    </section>
  );
}

/** `/assets/:assetId`: one asset with its viewer, details and the same actions as a tile. */
export function AssetDetailPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { assetId = '' } = useParams();
  const query = useAsset(assetId);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [dialog, setDialog] = useState<DialogRequest | null>(null);
  const actions = useAssetActions(setNotice);
  const asset = query.data;

  const back = (
    <Link to="/assets" className="action-link assets-back">
      <ArrowLeft aria-hidden="true" />
      {t('assets.detail.back')}
    </Link>
  );

  if (query.isPending) {
    return (
      <div className="assets-page assets-detail">
        {back}
        <BusyRegion label={t('assets.detail.loading')}>
          <Skeleton shape="card" />
        </BusyRegion>
      </div>
    );
  }
  if (!asset) {
    return (
      <div className="assets-page assets-detail">
        {back}
        {isNotFound(query.error) ? (
          <>
            <PageHeading title={t('assets.detail.notFoundTitle')} />
            <StatusBlock
              kind="error"
              message={t('assets.detail.notFound')}
              action={{ label: t('assets.detail.notFoundAction'), to: '/assets' }}
            />
          </>
        ) : (
          <StatusBlock
            kind="error"
            message={t('assets.detail.failed')}
            action={{ label: t('assets.detail.retry'), onClick: () => void query.refetch() }}
          />
        )}
      </div>
    );
  }

  return (
    <div className="assets-page assets-detail">
      {back}
      <PageHeading
        breadcrumbs={[
          { label: t('common.nav.assets'), to: '/assets' },
          { label: asset.title },
        ]}
        title={asset.title}
        actions={
          <div className="assets-detail__actions">
            <button
              type="button"
              className={`assets-button${asset.favorite ? ' assets-button--favorite' : ''}`}
              aria-pressed={asset.favorite}
              onClick={() => actions.toggleFavorite(asset)}
            >
              <Star aria-hidden="true" weight={asset.favorite ? 'fill' : 'regular'} />
              {t(asset.favorite ? 'assets.actions.unfavorite' : 'assets.actions.favorite')}
            </button>
            <button
              type="button"
              className="assets-button"
              onClick={() => setDialog({ kind: 'rename', asset })}
            >
              <PencilSimple aria-hidden="true" />
              {t('assets.actions.rename')}
            </button>
            <button
              type="button"
              className="assets-button"
              onClick={() => setDialog({ kind: 'tags', asset })}
            >
              <Tag aria-hidden="true" />
              {t('assets.actions.tags')}
            </button>
            <button
              type="button"
              className="assets-button assets-button--primary"
              disabled={asset.missing}
              aria-describedby={asset.missing ? 'assets-download-reason' : undefined}
              onClick={() => actions.download(asset)}
            >
              <DownloadSimple aria-hidden="true" />
              {t('assets.actions.download')}
            </button>
            <button
              type="button"
              className="assets-button assets-button--danger"
              onClick={() => setDialog({ kind: 'trash', asset })}
            >
              <Trash aria-hidden="true" />
              {t('assets.actions.trash')}
            </button>
          </div>
        }
      />
      {asset.missing && (
        <p id="assets-download-reason" className="assets-notice">
          {t('assets.detail.downloadMissing')}
        </p>
      )}
      <div className="assets-notices">
        <output className="assets-notice">
          {notice?.tone === 'ok' ? notice.text : ''}
        </output>
        {notice?.tone === 'error' && (
          <p role="alert" className="assets-notice assets-notice--error">
            {notice.text}
          </p>
        )}
      </div>
      <div className="assets-detail__layout">
        <AssetViewer asset={asset} />
        <Details asset={asset} onTags={() => setDialog({ kind: 'tags', asset })} />
      </div>
      <AssetDialogs
        request={dialog}
        onClose={() => setDialog(null)}
        onNotice={setNotice}
        onTrashed={() => void navigate('/assets')}
      />
    </div>
  );
}
