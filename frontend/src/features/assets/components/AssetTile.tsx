import type { AssetItemResponse } from '@flow-cortex/api-client';
import {
  DownloadSimple,
  FileText,
  Image as ImageIcon,
  PencilSimple,
  SpeakerHigh,
  Star,
  Tag,
  Trash,
  VideoCamera,
} from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes, formatDay } from '../assetFormat';
import { ActionsMenu, type MenuAction } from './ActionsMenu';

export type TileAction = 'rename' | 'tags' | 'download' | 'trash';

const KIND_ICON = {
  video: VideoCamera,
  image: ImageIcon,
  audio: SpeakerHigh,
  document: FileText,
} as const;

/** The kind icon of an asset, used when it has no thumbnail or the thumbnail fails to load. */
export function KindIcon({ kind }: Readonly<{ kind: AssetItemResponse['kind'] }>) {
  const Icon = KIND_ICON[kind];
  return <Icon aria-hidden="true" className="assets-tile__icon" weight="duotone" />;
}

interface AssetTileProps {
  readonly asset: AssetItemResponse;
  readonly selected: boolean;
  /** `range` is true for a Shift-click. */
  readonly onToggleSelect: (id: string, range: boolean) => void;
  readonly onFavorite: (asset: AssetItemResponse) => void;
  readonly onAction: (action: TileAction, asset: AssetItemResponse) => void;
}

/** One asset in the grid: thumbnail, title (opens the detail), kind, size, date, favourite mark, checkbox and actions. */
export function AssetTile({
  asset,
  selected,
  onToggleSelect,
  onFavorite,
  onAction,
}: Readonly<AssetTileProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [thumbFailed, setThumbFailed] = useState(false);
  const showThumb = asset.thumbnailUrl !== undefined && !asset.missing && !thumbFailed;
  const to = `/assets/${asset.id}`;

  const actions: MenuAction[] = [
    {
      key: 'rename',
      label: t('assets.actions.rename'),
      icon: <PencilSimple aria-hidden="true" />,
      onSelect: () => onAction('rename', asset),
    },
    {
      key: 'tags',
      label: t('assets.actions.tags'),
      icon: <Tag aria-hidden="true" />,
      onSelect: () => onAction('tags', asset),
    },
    {
      key: 'download',
      label: t('assets.actions.download'),
      icon: <DownloadSimple aria-hidden="true" />,
      disabled: asset.missing,
      onSelect: () => onAction('download', asset),
    },
    {
      key: 'trash',
      label: t('assets.actions.trash'),
      icon: <Trash aria-hidden="true" />,
      danger: true,
      onSelect: () => onAction('trash', asset),
    },
  ];

  return (
    <li className={selected ? 'assets-tile assets-tile--selected' : 'assets-tile'}>
      <div className="assets-tile__media" data-kind={asset.kind}>
        <Link to={to} className="assets-tile__thumb" tabIndex={-1} aria-hidden="true">
          {showThumb ? (
            <img
              src={asset.thumbnailUrl}
              alt=""
              loading="lazy"
              onError={() => setThumbFailed(true)}
            />
          ) : (
            <KindIcon kind={asset.kind} />
          )}
        </Link>
        <input
          type="checkbox"
          className="assets-tile__check"
          checked={selected}
          aria-label={t('assets.tile.select', { title: asset.title })}
          onChange={() => undefined}
          onClick={(event) => onToggleSelect(asset.id, event.shiftKey)}
        />
        <button
          type="button"
          className={
            asset.favorite
              ? 'assets-icon-button assets-tile__favorite assets-tile__favorite--on'
              : 'assets-icon-button assets-tile__favorite'
          }
          aria-pressed={asset.favorite}
          aria-label={t(asset.favorite ? 'assets.tile.unfavorite' : 'assets.tile.favorite', {
            title: asset.title,
          })}
          onClick={() => onFavorite(asset)}
        >
          <Star aria-hidden="true" weight={asset.favorite ? 'fill' : 'regular'} />
        </button>
        <span className="assets-tile__badge">
          {t(asset.missing ? 'assets.tile.missing' : `assets.kind.${asset.kind}`)}
        </span>
      </div>
      <div className="assets-tile__body">
        <div className="assets-tile__heading">
          <Link to={to} className="assets-tile__title">
            {asset.title}
          </Link>
          <ActionsMenu label={t('assets.tile.actions', { title: asset.title })} actions={actions} />
        </div>
        <div className="assets-tile__footer">
          <p className="assets-tile__meta">
            <span className="assets-num">{formatBytes(asset.bytes, locale)}</span>
            {' · '}
            <time dateTime={asset.createdAt}>{formatDay(asset.createdAt, locale)}</time>
            {' · '}
            {t(`assets.detail.source.${asset.source}`)}
          </p>
          {asset.tags.length > 0 && (
            <ul className="assets-chips">
              {asset.tags.slice(0, 3).map((tag) => (
                <li key={tag} className="assets-chip">
                  #{tag}
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </li>
  );
}
