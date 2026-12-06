import type { AssetItemResponse } from '@flow-cortex/api-client';
import { AssetTile, type TileAction } from './AssetTile';

interface AssetGridProps {
  readonly items: readonly AssetItemResponse[];
  readonly selected: ReadonlySet<string>;
  readonly label: string;
  readonly onToggleSelect: (id: string, range: boolean) => void;
  readonly onFavorite: (asset: AssetItemResponse) => void;
  readonly onAction: (action: TileAction, asset: AssetItemResponse) => void;
}

/** A responsive grid of tiles; the column count follows the width through CSS only. */
export function AssetGrid({
  items,
  selected,
  label,
  onToggleSelect,
  onFavorite,
  onAction,
}: Readonly<AssetGridProps>) {
  return (
    <ul className="assets-grid" aria-label={label}>
      {items.map((asset) => (
        <AssetTile
          key={asset.id}
          asset={asset}
          selected={selected.has(asset.id)}
          onToggleSelect={onToggleSelect}
          onFavorite={onFavorite}
          onAction={onAction}
        />
      ))}
    </ul>
  );
}
