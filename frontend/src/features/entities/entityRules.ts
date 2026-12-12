import type {
  CreateEntityRequest,
  EntityPartAsset,
  EntityPartRequest,
  EntityResponse,
  EntityResponseKind,
  UpdateEntityRequest,
} from '@flow-cortex/api-client';
import {
  CATEGORY_MAX,
  FIELD_LIST_MAX,
  FIELD_TEXT_MAX,
  FIELDS_SERIALIZED_MAX,
  LABEL_MAX,
  NAME_MAX,
  PARTS_MAX,
  TAG_MAX,
  TAGS_MAX,
} from './entitiesApi';

export type EntityKind = EntityResponseKind;

export const ENTITY_KINDS: readonly EntityKind[] = ['brand', 'product', 'character', 'voice'];

export const KIND_FIELD_KEYS: Readonly<Record<EntityKind, readonly string[]>> = {
  brand: ['voice', 'companyBio', 'audience', 'colors', 'do', 'dont'],
  product: ['fullName', 'description', 'price', 'highlights', 'salesUrl'],
  character: ['description', 'voiceLabel'],
  voice: ['label'],
};

export const LIST_FIELD_KEYS: ReadonlySet<string> = new Set(['colors', 'do', 'dont']);

export const KIND_PART_ROLES: Readonly<Record<EntityKind, readonly string[]>> = {
  brand: ['logo'],
  product: ['product_photo', 'detail', 'back', 'worn'],
  character: ['portrait', 'style'],
  voice: ['voice_sample'],
};

export interface EntityDraftPart {
  assetId: string;
  role: string;
  label: string;
  asset?: EntityPartAsset;
}

export interface EntityDraft {
  kind: EntityKind;
  name: string;
  handle: string;
  categoryLabel: string;
  tags: string[];
  fields: Record<string, string | string[]>;
  parts: EntityDraftPart[];
}

export interface EntityValidationIssue {
  key: string;
  params?: Record<string, string | number>;
}

export type EntityValidationErrors = Record<string, EntityValidationIssue>;

const HANDLE_PATTERN = /^[a-z0-9-]{2,48}$/;
const HEX_COLOR_PATTERN = /^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/;
const SIGNED_URL_PATTERN = /x-amz-/i;
const LEADING_DATA_URI_PATTERN = /^[\s\p{Z}]*data:/iu;
const EMBEDDED_BASE64_DATA_URI_PATTERN =
  /data:[\w.+-]+\/[\w.+-]+(?:;[\w.+-]+=[\w.+-]+)*;base64,/i;
const UTF8_ENCODER = new TextEncoder();

function cleanText(raw: string): string {
  return raw.normalize('NFC').trim();
}

function codePointLength(text: string): number {
  return [...text].length;
}

function hasRefusedContent(text: string): boolean {
  return (
    text.includes('\u0000') ||
    SIGNED_URL_PATTERN.test(text) ||
    LEADING_DATA_URI_PATTERN.test(text) ||
    EMBEDDED_BASE64_DATA_URI_PATTERN.test(text)
  );
}

export function assetKindForRole(role: string): 'image' | 'audio' {
  return role === 'voice_sample' ? 'audio' : 'image';
}

export function emptyDraft(kind: EntityKind): EntityDraft {
  const fields: Record<string, string | string[]> = {};
  for (const key of KIND_FIELD_KEYS[kind]) {
    fields[key] = LIST_FIELD_KEYS.has(key) ? [] : '';
  }
  return {
    kind,
    name: '',
    handle: '',
    categoryLabel: '',
    tags: [],
    fields,
    parts: [],
  };
}

export function draftFromEntity(entity: EntityResponse): EntityDraft {
  const fields: Record<string, string | string[]> = {};
  for (const key of KIND_FIELD_KEYS[entity.kind]) {
    const raw = entity.fields[key];
    if (LIST_FIELD_KEYS.has(key)) {
      fields[key] = Array.isArray(raw)
        ? raw.filter((entry): entry is string => typeof entry === 'string')
        : [];
    } else {
      fields[key] = typeof raw === 'string' ? raw : '';
    }
  }
  const parts = [...entity.parts]
    .sort((a, b) => a.sort - b.sort)
    .map<EntityDraftPart>((part) => ({
      assetId: part.asset.id,
      role: part.role,
      label: part.label ?? '',
      asset: part.asset,
    }));

  return {
    kind: entity.kind,
    name: entity.name,
    handle: entity.handle,
    categoryLabel: entity.categoryLabel ?? '',
    tags: [...entity.tags],
    fields,
    parts,
  };
}

export function normalizeTagKey(raw: string): string {
  return raw
    .normalize('NFC')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .normalize('NFD')
    .replace(/\p{M}+/gu, '')
    .trim()
    .replace(/\s+/g, ' ')
    .toLowerCase();
}

export function addTag(tags: readonly string[], raw: string): string[] {
  const tag = cleanText(raw);
  if (tag === '' || tags.length >= TAGS_MAX) return [...tags];
  const key = normalizeTagKey(tag);
  if (tags.some((existing) => normalizeTagKey(existing) === key)) return [...tags];
  return [...tags, tag];
}

export function hasKindSpecificData(draft: EntityDraft): boolean {
  if (draft.parts.length > 0) return true;
  for (const key of KIND_FIELD_KEYS[draft.kind]) {
    const raw = draft.fields[key];
    if (Array.isArray(raw)) {
      if (raw.some((entry) => cleanText(entry) !== '')) return true;
    } else if (typeof raw === 'string' && cleanText(raw) !== '') {
      return true;
    }
  }
  return false;
}

function normalizeFields(draft: EntityDraft): Record<string, string | string[]> {
  const out: Record<string, string | string[]> = {};
  for (const key of KIND_FIELD_KEYS[draft.kind]) {
    const raw = draft.fields[key];
    if (LIST_FIELD_KEYS.has(key)) {
      const items = Array.isArray(raw)
        ? raw.map(cleanText).filter((entry) => entry !== '')
        : [];
      if (items.length > 0) out[key] = items;
    } else if (typeof raw === 'string') {
      const text = cleanText(raw);
      if (text !== '') out[key] = text;
    }
  }
  return out;
}

function normalizeParts(parts: readonly EntityDraftPart[]): EntityPartRequest[] {
  return parts.map((part) => {
    const label = cleanText(part.label);
    return {
      assetId: part.assetId,
      role: part.role,
      ...(label !== '' ? { label } : {}),
    };
  });
}

function normalizeTags(tags: readonly string[]): string[] {
  return tags.map(cleanText).filter((tag) => tag !== '');
}

export function validateEntityDraft(
  draft: EntityDraft,
  mode: 'create' | 'edit',
): EntityValidationErrors {
  const errors: EntityValidationErrors = {};

  const name = cleanText(draft.name);
  if (name === '') {
    errors.name = { key: 'entities.validation.nameRequired' };
  } else if (codePointLength(name) > NAME_MAX) {
    errors.name = { key: 'entities.validation.nameTooLong', params: { max: NAME_MAX } };
  } else if (hasRefusedContent(name)) {
    errors.name = { key: 'entities.validation.refusedContent' };
  }

  const handle = cleanText(draft.handle);
  if (handle === '') {
    if (mode === 'edit') {
      errors.handle = { key: 'entities.validation.handleRequired' };
    }
  } else if (hasRefusedContent(handle)) {
    errors.handle = { key: 'entities.validation.refusedContent' };
  } else if (!HANDLE_PATTERN.test(handle)) {
    errors.handle = { key: 'entities.validation.handleInvalid' };
  }

  const category = cleanText(draft.categoryLabel);
  if (category !== '') {
    if (codePointLength(category) > CATEGORY_MAX) {
      errors.categoryLabel = {
        key: 'entities.validation.categoryTooLong',
        params: { max: CATEGORY_MAX },
      };
    } else if (hasRefusedContent(category)) {
      errors.categoryLabel = { key: 'entities.validation.refusedContent' };
    }
  }

  if (draft.tags.length > TAGS_MAX) {
    errors.tags = { key: 'entities.validation.tagsTooMany', params: { max: TAGS_MAX } };
  } else {
    const seen = new Set<string>();
    for (const rawTag of draft.tags) {
      const tag = cleanText(rawTag);
      if (tag === '') {
        errors.tags = { key: 'entities.validation.tagEmpty' };
        break;
      }
      if (codePointLength(tag) > TAG_MAX) {
        errors.tags = { key: 'entities.validation.tagTooLong', params: { max: TAG_MAX } };
        break;
      }
      if (hasRefusedContent(tag)) {
        errors.tags = { key: 'entities.validation.refusedContent' };
        break;
      }
      const key = normalizeTagKey(tag);
      if (seen.has(key)) {
        errors.tags = { key: 'entities.validation.tagDuplicate' };
        break;
      }
      seen.add(key);
    }
  }

  for (const key of KIND_FIELD_KEYS[draft.kind]) {
    const raw = draft.fields[key];
    if (LIST_FIELD_KEYS.has(key)) {
      const items = Array.isArray(raw)
        ? raw.map(cleanText).filter((entry) => entry !== '')
        : [];
      if (items.length > FIELD_LIST_MAX) {
        errors[`fields.${key}`] = {
          key: 'entities.validation.fieldListTooMany',
          params: { max: FIELD_LIST_MAX },
        };
        continue;
      }
      for (const item of items) {
        if (codePointLength(item) > FIELD_TEXT_MAX) {
          errors[`fields.${key}`] = {
            key: 'entities.validation.fieldTooLong',
            params: { max: FIELD_TEXT_MAX },
          };
          break;
        }
        if (hasRefusedContent(item)) {
          errors[`fields.${key}`] = { key: 'entities.validation.refusedContent' };
          break;
        }
        if (key === 'colors' && !HEX_COLOR_PATTERN.test(item)) {
          errors[`fields.${key}`] = { key: 'entities.validation.colorInvalid' };
          break;
        }
      }
    } else if (typeof raw === 'string') {
      const value = cleanText(raw);
      if (codePointLength(value) > FIELD_TEXT_MAX) {
        errors[`fields.${key}`] = {
          key: 'entities.validation.fieldTooLong',
          params: { max: FIELD_TEXT_MAX },
        };
      } else if (hasRefusedContent(value)) {
        errors[`fields.${key}`] = { key: 'entities.validation.refusedContent' };
      }
    }
  }

  const normalizedFields = normalizeFields(draft);
  if (UTF8_ENCODER.encode(JSON.stringify(normalizedFields)).length > FIELDS_SERIALIZED_MAX) {
    errors.fields = {
      key: 'entities.validation.fieldsTooLarge',
      params: { max: FIELDS_SERIALIZED_MAX },
    };
  }

  if (draft.parts.length > PARTS_MAX) {
    errors.parts = { key: 'entities.validation.partsTooMany', params: { max: PARTS_MAX } };
  } else {
    const allowedRoles = KIND_PART_ROLES[draft.kind];
    draft.parts.forEach((part, index) => {
      if (!allowedRoles.includes(part.role)) {
        errors[`parts.${index}.role`] = { key: 'entities.validation.partRoleInvalid' };
      }
      if (part.asset && part.asset.kind !== assetKindForRole(part.role)) {
        errors[`parts.${index}.asset`] = { key: 'entities.validation.partAssetKindMismatch' };
      }
      const label = cleanText(part.label);
      if (label !== '') {
        if (codePointLength(label) > LABEL_MAX) {
          errors[`parts.${index}.label`] = {
            key: 'entities.validation.partLabelTooLong',
            params: { max: LABEL_MAX },
          };
        } else if (hasRefusedContent(label)) {
          errors[`parts.${index}.label`] = { key: 'entities.validation.refusedContent' };
        }
      }
    });
  }

  return errors;
}

function stringArraysEqual(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((value, index) => value === b[index]);
}

function fieldsEqual(
  a: Readonly<Record<string, string | string[]>>,
  b: Readonly<Record<string, string | string[]>>,
): boolean {
  const keysA = Object.keys(a);
  const keysB = Object.keys(b);
  if (keysA.length !== keysB.length) return false;
  return keysA.every((key) => {
    const valA = a[key];
    const valB = b[key];
    if (Array.isArray(valA) && Array.isArray(valB)) return stringArraysEqual(valA, valB);
    return valA === valB;
  });
}

function partsEqual(a: readonly EntityPartRequest[], b: readonly EntityPartRequest[]): boolean {
  if (a.length !== b.length) return false;
  return a.every((part, index) => {
    const other = b[index];
    return (
      other !== undefined &&
      part.assetId === other.assetId &&
      part.role === other.role &&
      part.label === other.label
    );
  });
}

export function isDraftDirty(original: EntityDraft, draft: EntityDraft): boolean {
  if (original.kind !== draft.kind) return true;
  if (cleanText(original.name) !== cleanText(draft.name)) return true;
  if (cleanText(original.handle) !== cleanText(draft.handle)) return true;
  if (cleanText(original.categoryLabel) !== cleanText(draft.categoryLabel)) return true;
  if (!stringArraysEqual(normalizeTags(original.tags), normalizeTags(draft.tags))) return true;
  if (!fieldsEqual(normalizeFields(original), normalizeFields(draft))) return true;
  return !partsEqual(normalizeParts(original.parts), normalizeParts(draft.parts));
}

export function buildCreateRequest(draft: EntityDraft): CreateEntityRequest {
  const handle = cleanText(draft.handle);
  const categoryLabel = cleanText(draft.categoryLabel);
  const fields = normalizeFields(draft);
  const parts = normalizeParts(draft.parts);
  const tags = normalizeTags(draft.tags);

  return {
    kind: draft.kind,
    name: cleanText(draft.name),
    ...(handle !== '' ? { handle } : {}),
    ...(Object.keys(fields).length > 0 ? { fields } : {}),
    ...(parts.length > 0 ? { parts } : {}),
    ...(tags.length > 0 ? { tags } : {}),
    ...(categoryLabel !== '' ? { categoryLabel } : {}),
  };
}

export function buildUpdateRequest(
  original: EntityResponse,
  draft: EntityDraft,
): UpdateEntityRequest | null {
  const origDraft = draftFromEntity(original);
  const patch: UpdateEntityRequest = { baseVersion: original.version };
  let changed = false;

  const nextName = cleanText(draft.name);
  if (nextName !== cleanText(origDraft.name)) {
    patch.name = nextName;
    changed = true;
  }

  const nextHandle = cleanText(draft.handle);
  if (nextHandle !== cleanText(origDraft.handle)) {
    patch.handle = nextHandle;
    changed = true;
  }

  const origCategory = cleanText(origDraft.categoryLabel);
  const nextCategory = cleanText(draft.categoryLabel);
  if (nextCategory !== origCategory) {
    patch.categoryLabel = nextCategory === '' ? null : nextCategory;
    changed = true;
  }

  const origFields = normalizeFields(origDraft);
  const nextFields = normalizeFields(draft);
  if (!fieldsEqual(origFields, nextFields)) {
    patch.fields = nextFields;
    changed = true;
  }

  const origParts = normalizeParts(origDraft.parts);
  const nextParts = normalizeParts(draft.parts);
  if (!partsEqual(origParts, nextParts)) {
    patch.parts = nextParts;
    changed = true;
  }

  const origTags = normalizeTags(origDraft.tags);
  const nextTags = normalizeTags(draft.tags);
  if (!stringArraysEqual(origTags, nextTags)) {
    patch.tags = nextTags;
    changed = true;
  }

  return changed ? patch : null;
}
