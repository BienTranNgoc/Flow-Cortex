import type { DriveItemResponse } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes } from '../model/formatBytes';
import { formatWhen } from './formFields';
import '../shared/DriveShared.css';
import './DriveItems.css';

interface ItemCardProps {
  item: DriveItemResponse;
  onOpen: (item: DriveItemResponse) => void;
  onEdit: (item: DriveItemResponse) => void;
  onDelete: (item: DriveItemResponse) => void;
}

/** One saved item: what it is, where it came from, a preview and its Open, Edit and Delete actions. */
export function ItemCard({ item, onOpen, onEdit, onDelete }: Readonly<ItemCardProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    <li className="drive-card drive-item-row">
      <div className="drive-item-row__content">
        <h3 className="drive-card__title">{item.name}</h3>
        <p className="drive-card__meta">
          {t(`drive.roles.${item.semanticRole}`, { defaultValue: item.semanticRole })}
          {' · '}
          {t(`drive.sources.${item.source}`)}
          {' · '}
          {formatWhen(item.updatedAt, locale)}
          {item.sizeBytes !== undefined && ` · ${formatBytes(item.sizeBytes, locale)}`}
        </p>
      </div>
      <div className="drive-card__actions">
        <button
          type="button"
          className="drive-button"
          aria-label={t('driveItems.card.openLabel', { name: item.name })}
          onClick={() => onOpen(item)}
        >
          {t('driveItems.card.open')}
        </button>
        <button
          type="button"
          className="drive-button"
          aria-label={t('driveItems.card.editLabel', { name: item.name })}
          onClick={() => onEdit(item)}
        >
          {t('driveItems.card.edit')}
        </button>
        <button
          type="button"
          className="drive-button drive-button--danger"
          aria-label={t('driveItems.card.deleteLabel', { name: item.name })}
          onClick={() => onDelete(item)}
        >
          {t('driveItems.card.delete')}
        </button>
      </div>
    </li>
  );
}
