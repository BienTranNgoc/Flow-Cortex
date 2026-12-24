import type { AssetItemResponse } from '@flow-cortex/api-client';
import { FileText } from '@phosphor-icons/react';
import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { downloadErrorKey } from '../hooks/useAssetMutations';
import { useAssetViewUrl } from '../hooks/useAssetQueries';
import './library.css';

/** The message of a failed view link: gone (410) and storage down (503) read as for a download. */
function linkErrorKey(error: unknown): string {
  const key = downloadErrorKey(error);
  return key === 'assets.errors.downloadFailed' ? 'assets.detail.viewerFailed' : key;
}

/**
 * The asset shown inline, by kind, from its signed view link. A link can expire while the page is
 * open, so the first media error asks for a fresh link once; a second error shows the failure
 * with Retry. A missing file and a document get no media element at all.
 */
export function AssetViewer({ asset }: Readonly<{ asset: AssetItemResponse }>) {
  const { t } = useTranslation();
  const link = useAssetViewUrl(asset.id, !asset.missing && asset.kind !== 'document');
  const refreshed = useRef(false);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  if (asset.missing) {
    return (
      <div className="assets-viewer assets-viewer--missing" role="status">
        <p className="assets-viewer__title">{t('assets.detail.missingTitle')}</p>
        <p>{t('assets.detail.missing')}</p>
      </div>
    );
  }
  if (asset.kind === 'document') {
    return (
      <div className="assets-viewer assets-viewer--missing">
        <FileText aria-hidden="true" className="library-empty__icon" weight="duotone" />
        <p className="assets-viewer__title">{t('assets.detail.noPreviewTitle')}</p>
        <p>{t('assets.detail.noPreview')}</p>
      </div>
    );
  }
  if (link.isPending) {
    return (
      <BusyRegion label={t('assets.detail.viewerLoading')} className="assets-viewer">
        <Skeleton shape="card" />
      </BusyRegion>
    );
  }
  if (link.isError && !link.data) {
    return (
      <StatusBlock
        kind="error"
        message={t(linkErrorKey(link.error))}
        action={{ label: t('assets.detail.viewerRetry'), onClick: () => void link.refetch() }}
      />
    );
  }

  function onError() {
    if (!refreshed.current) {
      refreshed.current = true;
      void link.refetch();
    } else {
      setFailed(true);
    }
  }

  function onLoaded() {
    refreshed.current = false;
    setFailed(false);
  }

  if (failed) {
    return (
      <StatusBlock
        kind="error"
        message={t('assets.detail.viewerFailed')}
        action={{
          label: t('assets.detail.viewerRetry'),
          onClick: () => {
            refreshed.current = false;
            setFailed(false);
            setAttempt((count) => count + 1);
            void link.refetch();
          },
        }}
      />
    );
  }

  const src = link.data?.url;
  const key = `${attempt}|${src}`;
  const label = asset.title;
  return (
    <div className="assets-viewer" aria-label={t('assets.detail.viewerLabel')}>
      {asset.kind === 'image' && (
        <img
          key={key}
          className="assets-viewer__media"
          src={src}
          alt={label}
          onLoad={onLoaded}
          onError={onError}
        />
      )}
      {asset.kind === 'video' && (
        <video
          key={key}
          className="assets-viewer__media"
          src={src}
          aria-label={label}
          controls
          preload="metadata"
          onLoadedMetadata={onLoaded}
          onError={onError}
        />
      )}
      {asset.kind === 'audio' && (
        <audio
          key={key}
          className="assets-viewer__audio"
          src={src}
          aria-label={label}
          controls
          preload="metadata"
          onLoadedMetadata={onLoaded}
          onError={onError}
        />
      )}
    </div>
  );
}
