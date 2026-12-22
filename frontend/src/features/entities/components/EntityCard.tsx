import type { EntityResponse } from '@flow-cortex/api-client';
import { ArrowRight, PencilSimple, Trash } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate } from 'react-router-dom';
import { activeLocale } from '../../../lib/i18n';
import { ActionsMenu } from '../../assets/components/ActionsMenu';
import { formatWhen } from '../entitiesApi';

const VISIBLE_TAGS_MAX = 4;
const SUMMARY_FIELD = {
  brand: 'companyBio',
  product: 'description',
  character: 'description',
  voice: 'label',
} as const;

interface EntityCardProps {
  readonly entity: EntityResponse;
  readonly fromSearch: string;
  readonly onTrash: (entity: EntityResponse) => void;
}

export function EntityCard({ entity, fromSearch, onTrash }: Readonly<EntityCardProps>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const locale = activeLocale();
  const visibleTags = entity.tags.slice(0, VISIBLE_TAGS_MAX);
  const extraTags = entity.tags.length - visibleTags.length;
  const summary = entity.fields[SUMMARY_FIELD[entity.kind]];

  return (
    <li>
      <article className="entities-card">
        <div className="entities-card__head">
          <span className={`entities-badge entities-badge--${entity.kind}`}>
            {t(`entities.kind.${entity.kind}`)}
          </span>
          <ActionsMenu
            label={t('entities.list.cardActions', { name: entity.name })}
            actions={[
              {
                key: 'edit',
                label: t('entities.detail.edit'),
                icon: <PencilSimple aria-hidden="true" />,
                onSelect: () =>
                  void navigate(`/entities/${entity.id}/edit`, { state: { fromSearch } }),
              },
              {
                key: 'trash',
                label: t('entities.detail.delete'),
                icon: <Trash aria-hidden="true" />,
                danger: true,
                onSelect: () => onTrash(entity),
              },
            ]}
          />
        </div>

        <Link to={`/entities/${entity.id}`} state={{ fromSearch }} className="entities-card__title">
          {entity.name}
        </Link>

        <p className="entities-card__handle">
          {typeof summary === 'string' && summary.trim()
            ? summary
            : t('entities.common.handle', { handle: entity.handle })}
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

        <div className="entities-card__actions">
          <p className="entities-card__meta entities-num">
            <span>{t('entities.list.partsCount', { count: entity.parts.length })}</span>
            <time dateTime={entity.updatedAt}>{formatWhen(entity.updatedAt, locale)}</time>
          </p>
          <Link
            to={`/entities/${entity.id}`}
            state={{ fromSearch }}
            aria-label={t('entities.list.openEntity', { name: entity.name })}
            className="entities-button entities-button--sm entities-button--ghost"
          >
            {t('entities.list.openAction')}
            <ArrowRight size={14} aria-hidden="true" />
          </Link>
        </div>
      </article>
    </li>
  );
}
