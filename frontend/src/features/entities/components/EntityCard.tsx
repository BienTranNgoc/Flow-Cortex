import type { EntityResponse } from '@flow-cortex/api-client';
import { PencilSimple, Trash } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../../lib/i18n';
import { formatWhen } from '../entitiesApi';

const VISIBLE_TAGS_MAX = 4;

interface EntityCardProps {
  readonly entity: EntityResponse;
  readonly fromSearch: string;
  readonly onTrash: (entity: EntityResponse) => void;
}

export function EntityCard({ entity, fromSearch, onTrash }: Readonly<EntityCardProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const visibleTags = entity.tags.slice(0, VISIBLE_TAGS_MAX);
  const extraTags = entity.tags.length - visibleTags.length;

  return (
    <li>
      <article className="entities-card">
        <div className="entities-card__head">
          <span className={`entities-badge entities-badge--${entity.kind}`}>
            {t(`entities.kind.${entity.kind}`)}
          </span>
          <span className="entities-badge entities-badge--neutral entities-num">
            {t('entities.list.versionBadge', { version: entity.version })}
          </span>
        </div>

        <Link
          to={`/entities/${entity.id}`}
          state={{ fromSearch }}
          className="entities-card__title"
        >
          {entity.name}
        </Link>

        <p className="entities-card__handle">
          {t('entities.common.handle', { handle: entity.handle })}
        </p>

        {entity.categoryLabel && (
          <div>
            <span className="entities-badge entities-badge--neutral">{entity.categoryLabel}</span>
          </div>
        )}

        {visibleTags.length > 0 && (
          <ul className="entities-chips">
            {visibleTags.map((tag) => (
              <li key={tag} className="entities-chip">
                {tag}
              </li>
            ))}
            {extraTags > 0 && (
              <li className="entities-chip entities-num">
                {t('entities.list.tagsMore', { count: extraTags })}
              </li>
            )}
          </ul>
        )}

        <p className="entities-card__meta entities-num">
          <span>{t('entities.list.partsCount', { count: entity.parts.length })}</span>
          <time dateTime={entity.updatedAt}>{formatWhen(entity.updatedAt, locale)}</time>
        </p>

        <div className="entities-card__actions">
          <Link
            to={`/entities/${entity.id}`}
            state={{ fromSearch }}
            aria-label={t('entities.list.openEntity', { name: entity.name })}
            className="entities-button entities-button--sm"
          >
            {t('entities.list.openAction')}
          </Link>
          <Link
            to={`/entities/${entity.id}/edit`}
            state={{ fromSearch }}
            className="entities-button entities-button--sm entities-button--ghost"
          >
            <PencilSimple size={15} aria-hidden="true" />
            {t('entities.detail.edit')}
          </Link>
          <button
            type="button"
            className="entities-button entities-button--sm entities-button--danger"
            onClick={() => onTrash(entity)}
          >
            <Trash size={15} aria-hidden="true" />
            {t('entities.detail.delete')}
          </button>
        </div>
      </article>
    </li>
  );
}
