import type { EntityPartAsset } from '@flow-cortex/api-client';
import { ArrowDown, ArrowUp, Plus, Trash } from '@phosphor-icons/react';
import { useEffect, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LABEL_MAX, PARTS_MAX } from '../entitiesApi';
import { KIND_PART_ROLES, type EntityDraftPart, type EntityKind } from '../entityRules';
import { useEntityLabels } from '../hooks/useEntityQueries';
import { EntityAssetPickerDialog } from './EntityAssetPickerDialog';
import { EntityPartMedia } from './EntityPartMedia';

interface EntityPartsEditorProps {
  readonly kind: EntityKind;
  readonly parts: readonly EntityDraftPart[];
  readonly onChange: (parts: EntityDraftPart[]) => void;
  readonly errors?: Readonly<Record<string, string>> | undefined;
}

interface PartEditorRowProps {
  readonly part: EntityDraftPart;
  readonly index: number;
  readonly total: number;
  readonly allowedRoles: readonly string[];
  readonly roleError?: string | undefined;
  readonly assetError?: string | undefined;
  readonly labelError?: string | undefined;
  readonly onChangeRole: (role: string) => void;
  readonly onChangeLabel: (label: string) => void;
  readonly onReplaceAsset: () => void;
  readonly onMoveUp: () => void;
  readonly onMoveDown: () => void;
  readonly onRemove: () => void;
}

function PartEditorRow({
  part,
  index,
  total,
  allowedRoles,
  roleError,
  assetError,
  labelError,
  onChangeRole,
  onChangeLabel,
  onReplaceAsset,
  onMoveUp,
  onMoveDown,
  onRemove,
}: Readonly<PartEditorRowProps>) {
  const { t } = useTranslation();
  const roleId = useId();
  const labelId = useId();
  const labelsQuery = useEntityLabels(part.role, part.label);

  const normalized = part.label.trim().toLowerCase();
  const suggestions = (labelsQuery.data?.items ?? [])
    .map((item) => item.label)
    .filter((label) => label.trim().toLowerCase() !== normalized)
    .slice(0, 4);

  return (
    <li className="entities-part-row">
      <div>
        {part.asset ? (
          <EntityPartMedia asset={part.asset} compact />
        ) : (
          <div className="entities-media__fallback">
            <span>{part.assetId}</span>
          </div>
        )}
        {assetError && <p className="entities-field__error">{assetError}</p>}
      </div>

      <div className="entities-part-row__controls">
        <div className="entities-inline">
          <div className="entities-field">
            <label htmlFor={roleId} className="entities-field__label">
              {t('entities.form.partRoleLabel')}
            </label>
            <select
              id={roleId}
              className="entities-select"
              data-field-key={`parts.${index}.role`}
              value={part.role}
              aria-invalid={roleError ? true : undefined}
              onChange={(event) => onChangeRole(event.target.value)}
            >
              {allowedRoles.map((role) => (
                <option key={role} value={role}>
                  {t(`entities.roles.${role}`)}
                </option>
              ))}
            </select>
            {roleError && <p className="entities-field__error">{roleError}</p>}
          </div>

          <div className="entities-field">
            <label htmlFor={labelId} className="entities-field__label">
              {t('entities.form.partLabelLabel')}
            </label>
            <input
              id={labelId}
              type="text"
              className="entities-input"
              data-field-key={`parts.${index}.label`}
              value={part.label}
              maxLength={LABEL_MAX}
              placeholder={t('entities.form.partLabelPlaceholder')}
              aria-invalid={labelError ? true : undefined}
              onChange={(event) => onChangeLabel(event.target.value)}
            />
            {labelError && <p className="entities-field__error">{labelError}</p>}
          </div>
        </div>

        {suggestions.length > 0 && (
          <ul className="entities-suggestions" aria-label={t('entities.form.suggestionsLabel')}>
            {suggestions.map((suggestion) => (
              <li key={suggestion}>
                <button
                  type="button"
                  className="entities-suggestion"
                  onClick={() => onChangeLabel(suggestion)}
                >
                  {suggestion}
                </button>
              </li>
            ))}
          </ul>
        )}

        <div className="entities-part-row__actions">
          <button
            type="button"
            className="entities-button entities-button--sm"
            data-field-key={`parts.${index}.asset`}
            onClick={onReplaceAsset}
          >
            {t('entities.form.partChangeAsset')}
          </button>
          <button
            type="button"
            className="entities-button entities-button--sm"
            disabled={index === 0}
            aria-label={t('entities.form.partMoveUp')}
            onClick={onMoveUp}
          >
            <ArrowUp size={16} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="entities-button entities-button--sm"
            disabled={index === total - 1}
            aria-label={t('entities.form.partMoveDown')}
            onClick={onMoveDown}
          >
            <ArrowDown size={16} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="entities-button entities-button--danger entities-button--sm"
            onClick={onRemove}
          >
            <Trash size={16} aria-hidden="true" />
            {t('entities.form.partRemove')}
          </button>
        </div>
      </div>
    </li>
  );
}

type PickerTarget = { mode: 'add'; role: string } | { mode: 'replace'; index: number; role: string };

export function EntityPartsEditor({
  kind,
  parts,
  onChange,
  errors,
}: Readonly<EntityPartsEditorProps>) {
  const { t } = useTranslation();
  const roleSelectId = useId();
  const allowedRoles = KIND_PART_ROLES[kind];
  const defaultRole = allowedRoles[0] ?? 'logo';
  const [newRole, setNewRole] = useState(defaultRole);
  const [picker, setPicker] = useState<PickerTarget | null>(null);

  useEffect(() => {
    setNewRole(KIND_PART_ROLES[kind][0] ?? 'logo');
  }, [kind]);

  const atCap = parts.length >= PARTS_MAX;

  function handleSelectAsset(asset: EntityPartAsset) {
    if (!picker) return;
    if (picker.mode === 'add') {
      if (parts.length >= PARTS_MAX) return;
      onChange([...parts, { assetId: asset.id, role: picker.role, label: '', asset }]);
    } else {
      onChange(
        parts.map((part, idx) =>
          idx === picker.index ? { ...part, assetId: asset.id, asset } : part,
        ),
      );
    }
  }

  function updatePart(index: number, patch: Partial<EntityDraftPart>) {
    onChange(parts.map((part, idx) => (idx === index ? { ...part, ...patch } : part)));
  }

  function movePart(from: number, to: number) {
    if (to < 0 || to >= parts.length) return;
    const next = [...parts];
    const [moved] = next.splice(from, 1);
    if (!moved) return;
    next.splice(to, 0, moved);
    onChange(next);
  }

  function removePart(index: number) {
    onChange(parts.filter((_, idx) => idx !== index));
  }

  const selectedAssetId =
    picker?.mode === 'replace' ? parts[picker.index]?.assetId : undefined;

  return (
    <div className="entities-section">
      <div className="entities-section__head">
        <h2 className="entities-section__title">{t('entities.form.partsSection')}</h2>
        <span className="entities-badge entities-badge--neutral entities-num">
          {t('entities.form.partsCount', { count: parts.length, max: PARTS_MAX })}
        </span>
      </div>

      {errors?.parts && (
        <p role="alert" className="entities-field__error">
          {errors.parts}
        </p>
      )}

      <div className="entities-inline">
        <label htmlFor={roleSelectId} className="visually-hidden">
          {t('entities.form.partRoleLabel')}
        </label>
        <select
          id={roleSelectId}
          className="entities-select"
          value={newRole}
          disabled={atCap}
          onChange={(event) => setNewRole(event.target.value)}
        >
          {allowedRoles.map((role) => (
            <option key={role} value={role}>
              {t(`entities.roles.${role}`)}
            </option>
          ))}
        </select>
        <button
          type="button"
          className="entities-button"
          data-field-key="parts"
          disabled={atCap}
          onClick={() => setPicker({ mode: 'add', role: newRole })}
        >
          <Plus size={16} aria-hidden="true" />
          {t('entities.form.partsAdd')}
        </button>
      </div>

      {atCap && (
        <p className="entities-field__hint">
          {t('entities.form.partsLimit', { max: PARTS_MAX })}
        </p>
      )}

      {parts.length === 0 ? (
        <p className="entities-field__hint">{t('entities.form.partsEmpty')}</p>
      ) : (
        <ul className="entities-parts-list">
          {parts.map((part, index) => (
            <PartEditorRow
              key={`${part.assetId}-${index}`}
              part={part}
              index={index}
              total={parts.length}
              allowedRoles={allowedRoles}
              roleError={errors?.[`parts.${index}.role`]}
              assetError={errors?.[`parts.${index}.asset`]}
              labelError={errors?.[`parts.${index}.label`]}
              onChangeRole={(role) => updatePart(index, { role })}
              onChangeLabel={(label) => updatePart(index, { label })}
              onReplaceAsset={() => setPicker({ mode: 'replace', index, role: part.role })}
              onMoveUp={() => movePart(index, index - 1)}
              onMoveDown={() => movePart(index, index + 1)}
              onRemove={() => removePart(index)}
            />
          ))}
        </ul>
      )}

      <EntityAssetPickerDialog
        open={picker !== null}
        role={picker?.role ?? defaultRole}
        selectedAssetId={selectedAssetId}
        onSelect={handleSelectAsset}
        onClose={() => setPicker(null)}
      />
    </div>
  );
}
