import { authHeaders, getAssetViewUrl, unwrap, type EntityPartAsset } from '@flow-cortex/api-client';
import { WarningCircle } from '@phosphor-icons/react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';

interface EntityPartMediaProps {
  readonly asset: EntityPartAsset;
  readonly compact?: boolean | undefined;
}

export function EntityPartMedia({ asset, compact = false }: Readonly<EntityPartMediaProps>) {
  const { t } = useTranslation();
  const refreshed = useRef(false);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    refreshed.current = false;
    setFailed(false);
    setAttempt(0);
  }, [asset.id]);

  const link = useQuery({
    queryKey: ['assets', 'view-url', asset.id],
    queryFn: () => unwrap(getAssetViewUrl(asset.id, authHeaders())),
    enabled: asset.id !== '',
    gcTime: 0,
    staleTime: 0,
    refetchOnWindowFocus: false,
  });

  function handleMediaError() {
    if (!refreshed.current) {
      refreshed.current = true;
      void link.refetch().then((result) => {
        if (result.isError || !result.data?.url) {
          setFailed(true);
        } else {
          setAttempt((count) => count + 1);
        }
      });
    } else {
      setFailed(true);
    }
  }

  function handleLoaded() {
    refreshed.current = false;
    setFailed(false);
  }

  function handleRetry() {
    refreshed.current = false;
    setFailed(false);
    setAttempt((count) => count + 1);
    void link.refetch();
  }

  const wrapperClass = compact ? 'entities-media entities-media--compact' : 'entities-media';

  if (link.isPending) {
    return (
      <BusyRegion label={t('entities.media.loading')} className={wrapperClass}>
        <Skeleton shape="row" />
      </BusyRegion>
    );
  }

  if (failed || link.isError || !link.data?.url) {
    return (
      <div className={wrapperClass}>
        <div className="entities-media__fallback" role="status">
          <WarningCircle size={20} aria-hidden="true" />
          <p className="entities-media__fallback-title">{t('entities.media.missingTitle')}</p>
          {!compact && <p>{t('entities.media.missing')}</p>}
          <button
            type="button"
            className="entities-button entities-button--sm"
            onClick={handleRetry}
          >
            {t('entities.media.retry')}
          </button>
        </div>
      </div>
    );
  }

  const src = link.data.url;
  const mediaKey = `${attempt}|${src}`;

  return (
    <div className={wrapperClass}>
      {asset.kind === 'audio' ? (
        <audio
          key={mediaKey}
          className="entities-media__audio"
          src={src}
          aria-label={asset.title}
          controls
          preload="metadata"
          onLoadedMetadata={handleLoaded}
          onError={handleMediaError}
        />
      ) : (
        <img
          key={mediaKey}
          className="entities-media__img"
          src={src}
          alt={asset.title}
          onLoad={handleLoaded}
          onError={handleMediaError}
        />
      )}
    </div>
  );
}
