import type { AssetItemResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { downloadErrorKey, useDownloadAsset, useUpdateAsset } from './useAssetMutations';

/** A message for the live region: an error is announced at once, a confirmation politely. */
export interface Notice {
  readonly tone: 'ok' | 'error';
  readonly text: string;
}

/** The one-click single-asset actions the tiles and the detail view share: favourite and download. */
export function useAssetActions(notify: (notice: Notice | null) => void) {
  const { t } = useTranslation();
  const update = useUpdateAsset();
  const download = useDownloadAsset();

  return {
    toggleFavorite(asset: AssetItemResponse) {
      notify(null);
      update.mutate(
        { id: asset.id, patch: { favorite: !asset.favorite } },
        {
          onSuccess: (item) =>
            notify({
              tone: 'ok',
              text: t(item.favorite ? 'assets.status.favorited' : 'assets.status.unfavorited', {
                title: item.title,
              }),
            }),
          onError: () => notify({ tone: 'error', text: t('assets.errors.favoriteFailed') }),
        },
      );
    },
    download(asset: AssetItemResponse) {
      notify(null);
      download.mutate(
        { id: asset.id, title: asset.title },
        {
          onSuccess: () => notify({ tone: 'ok', text: t('assets.status.downloadStarted') }),
          onError: (error) => notify({ tone: 'error', text: t(downloadErrorKey(error)) }),
        },
      );
    },
  };
}
