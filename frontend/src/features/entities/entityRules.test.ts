import { ApiError } from '@flow-cortex/api-client';
import enEntities from '../../locales/en/entities.json';
import viEntities from '../../locales/vi/entities.json';
import {
  CATEGORY_MAX,
  ENTITY_PAGE_SIZE,
  FIELD_LIST_MAX,
  FIELD_TEXT_MAX,
  FIELDS_SERIALIZED_MAX,
  LABEL_MAX,
  NAME_MAX,
  PARTS_MAX,
  TAG_MAX,
  TAGS_MAX,
  fieldErrorsOf,
  isConflict,
  isHandleConflict,
  isNotFound,
  listEntitiesParams,
  problemMessageOf,
} from './entitiesApi';
import {
  ENTITY_KINDS,
  KIND_FIELD_KEYS,
  KIND_PART_ROLES,
  LIST_FIELD_KEYS,
  addTag,
  assetKindForRole,
  buildCreateRequest,
  buildUpdateRequest,
  draftFromEntity,
  emptyDraft,
  hasKindSpecificData,
  isDraftDirty,
  normalizeTagKey,
  validateEntityDraft,
} from './entityRules';
import { entityItem, entityPart } from './entityFixtures';

function collectKeys(obj: Record<string, unknown>, prefix = ''): string[] {
  return Object.entries(obj)
    .flatMap(([key, value]) => {
      const fullKey = prefix ? `${prefix}.${key}` : key;
      if (value && typeof value === 'object' && !Array.isArray(value)) {
        return collectKeys(value as Record<string, unknown>, fullKey);
      }
      return [fullKey];
    })
    .sort();
}

describe('entity schemas and asset kind mapping', () => {
  it('defines all four kinds, their fields, list fields and part roles', () => {
    expect(ENTITY_KINDS).toEqual(['brand', 'product', 'character', 'voice']);
    expect(KIND_FIELD_KEYS.brand).toEqual([
      'voice',
      'companyBio',
      'audience',
      'colors',
      'do',
      'dont',
    ]);
    expect(KIND_FIELD_KEYS.product).toEqual([
      'fullName',
      'description',
      'price',
      'highlights',
      'salesUrl',
    ]);
    expect(KIND_FIELD_KEYS.character).toEqual(['description', 'voiceLabel']);
    expect(KIND_FIELD_KEYS.voice).toEqual(['label']);

    expect([...LIST_FIELD_KEYS].sort()).toEqual(['colors', 'do', 'dont']);

    expect(KIND_PART_ROLES.brand).toEqual(['logo']);
    expect(KIND_PART_ROLES.product).toEqual(['product_photo', 'detail', 'back', 'worn']);
    expect(KIND_PART_ROLES.character).toEqual(['portrait', 'style']);
    expect(KIND_PART_ROLES.voice).toEqual(['voice_sample']);
  });

  it('maps voice_sample to audio and every other role to image', () => {
    expect(assetKindForRole('voice_sample')).toBe('audio');
    for (const role of ['logo', 'product_photo', 'detail', 'back', 'worn', 'portrait', 'style']) {
      expect(assetKindForRole(role)).toBe('image');
    }
  });
});

describe('draft creation and mapping', () => {
  it('creates an empty draft with list fields as arrays and text fields as empty strings', () => {
    const brand = emptyDraft('brand');
    expect(brand.kind).toBe('brand');
    expect(brand.fields).toEqual({
      voice: '',
      companyBio: '',
      audience: '',
      colors: [],
      do: [],
      dont: [],
    });
    expect(brand.parts).toEqual([]);
    expect(brand.tags).toEqual([]);

    const voice = emptyDraft('voice');
    expect(voice.fields).toEqual({ label: '' });
  });

  it('builds a draft from EntityResponse with parts ordered by sort and null category normalized', () => {
    const entity = entityItem(1, {
      kind: 'product',
      categoryLabel: null,
      fields: { fullName: 'Cream SPF 50', price: '$25' },
      parts: [
        entityPart(2, { role: 'back', sort: 2, label: 'Back' }),
        entityPart(1, { role: 'product_photo', sort: 0 }),
      ],
    });
    const draft = draftFromEntity(entity);

    expect(draft.categoryLabel).toBe('');
    expect(draft.fields).toEqual({
      fullName: 'Cream SPF 50',
      description: '',
      price: '$25',
      highlights: '',
      salesUrl: '',
    });
    expect(draft.parts.map((part) => part.role)).toEqual(['product_photo', 'back']);
    expect(draft.parts[0]?.assetId).toBe('asset-1');
  });
});

describe('tag normalization and deduplication', () => {
  it('folds case, diacritics, Vietnamese đ/Đ and repeated whitespace in normalizeTagKey', () => {
    expect(normalizeTagKey('  Café   Latte ')).toBe('cafe latte');
    expect(normalizeTagKey('CAFE LATTE')).toBe('cafe latte');
    expect(normalizeTagKey('Áo   thun')).toBe('ao thun');
    expect(normalizeTagKey('đẹp')).toBe('dep');
    expect(normalizeTagKey('Đà Nẵng')).toBe('da nang');
    expect(addTag(['đẹp'], 'dep')).toEqual(['đẹp']);
  });

  it('deduplicates tags using normalized keys while keeping first spelling and enforcing cap', () => {
    let tags = addTag([], '  Café  ');
    tags = addTag(tags, 'CAFE');
    tags = addTag(tags, '   ');
    expect(tags).toEqual(['Café']);

    const full = Array.from({ length: TAGS_MAX }, (_, idx) => `tag-${idx}`);
    expect(addTag(full, 'extra')).toHaveLength(TAGS_MAX);
  });
});

describe('hasKindSpecificData', () => {
  it('returns false when only common metadata is set', () => {
    const draft = emptyDraft('brand');
    draft.name = 'Acme';
    draft.handle = 'acme';
    draft.categoryLabel = 'Retail';
    draft.tags = ['featured'];
    expect(hasKindSpecificData(draft)).toBe(false);
  });

  it('returns true when any kind field or part is populated', () => {
    const withText = emptyDraft('brand');
    withText.fields.voice = 'Playful';
    expect(hasKindSpecificData(withText)).toBe(true);

    const withList = emptyDraft('brand');
    withList.fields.colors = ['#fff'];
    expect(hasKindSpecificData(withList)).toBe(true);

    const withPart = emptyDraft('brand');
    withPart.parts = [{ assetId: 'a1', role: 'logo', label: '' }];
    expect(hasKindSpecificData(withPart)).toBe(true);
  });
});

describe('validateEntityDraft', () => {
  it('accepts a valid create draft with optional handle omitted', () => {
    const draft = emptyDraft('brand');
    draft.name = 'Aurora Labs';
    draft.fields.colors = ['#abc', '#112233', '#112233cc'];
    expect(validateEntityDraft(draft, 'create')).toEqual({});
  });

  it('validates name required, Unicode code point length and refused content', () => {
    const blank = emptyDraft('brand');
    blank.name = '   ';
    expect(validateEntityDraft(blank, 'create').name?.key).toBe('entities.validation.nameRequired');

    // 200 emoji = 200 code points (400 UTF-16 code units) -> valid; 201 -> too long
    const exactMax = emptyDraft('brand');
    exactMax.name = '🔥'.repeat(NAME_MAX);
    expect(validateEntityDraft(exactMax, 'create').name).toBeUndefined();

    const tooLong = emptyDraft('brand');
    tooLong.name = '🔥'.repeat(NAME_MAX + 1);
    expect(validateEntityDraft(tooLong, 'create').name).toEqual({
      key: 'entities.validation.nameTooLong',
      params: { max: NAME_MAX },
    });

    for (const bad of [
      'foo\u0000bar',
      'foo X-AMZ-signature',
      'https://s3?X-Amz-Signature=1',
      '  data:text/html,x',
      'prefix data:image/png;base64,AAAA',
      'data:image/png;base64,aaa',
    ]) {
      const refused = emptyDraft('brand');
      refused.name = bad;
      expect(validateEntityDraft(refused, 'create').name?.key).toBe(
        'entities.validation.refusedContent',
      );
    }

    for (const allowed of ['Key data: 98% growth', 'Metadata: spring']) {
      const draft = emptyDraft('brand');
      draft.name = allowed;
      draft.fields.voice = allowed;
      expect(validateEntityDraft(draft, 'create')).toEqual({});
    }
  });

  it('validates handle optional on create, required on edit, and regex format', () => {
    const createEmptyHandle = emptyDraft('brand');
    createEmptyHandle.name = 'Acme';
    expect(validateEntityDraft(createEmptyHandle, 'create').handle).toBeUndefined();
    expect(validateEntityDraft(createEmptyHandle, 'edit').handle?.key).toBe(
      'entities.validation.handleRequired',
    );

    for (const bad of ['a', 'My_Brand', 'has space', 'a'.repeat(49)]) {
      const draft = emptyDraft('brand');
      draft.name = 'Acme';
      draft.handle = bad;
      expect(validateEntityDraft(draft, 'create').handle?.key).toBe(
        'entities.validation.handleInvalid',
      );
    }

    const refusedHandle = emptyDraft('brand');
    refusedHandle.name = 'Acme';
    refusedHandle.handle = 'x-amz-test';
    expect(validateEntityDraft(refusedHandle, 'create').handle?.key).toBe(
      'entities.validation.refusedContent',
    );
  });

  it('validates category, tags, colors, text/list/serialized field limits and parts', () => {
    const draft = emptyDraft('brand');
    draft.name = 'Acme';
    draft.categoryLabel = 'a'.repeat(CATEGORY_MAX + 1);
    draft.tags = ['a'.repeat(TAG_MAX + 1)];
    draft.fields.voice = 'v'.repeat(FIELD_TEXT_MAX + 1);
    draft.fields.colors = ['#12345'];
    draft.fields.do = Array.from({ length: FIELD_LIST_MAX + 1 }, (_, i) => `rule ${i}`);
    draft.parts = [
      {
        assetId: 'a1',
        role: 'voice_sample',
        label: 'l'.repeat(LABEL_MAX + 1),
        asset: { id: 'a1', kind: 'image', title: 'img.png', mimeType: 'image/png' },
      },
    ];

    const errors = validateEntityDraft(draft, 'create');
    expect(errors.categoryLabel?.key).toBe('entities.validation.categoryTooLong');
    expect(errors.tags?.key).toBe('entities.validation.tagTooLong');
    expect(errors['fields.voice']?.key).toBe('entities.validation.fieldTooLong');
    expect(errors['fields.colors']?.key).toBe('entities.validation.colorInvalid');
    expect(errors['fields.do']?.key).toBe('entities.validation.fieldListTooMany');
    expect(errors['parts.0.role']?.key).toBe('entities.validation.partRoleInvalid');
    expect(errors['parts.0.asset']?.key).toBe('entities.validation.partAssetKindMismatch');
    expect(errors['parts.0.label']?.key).toBe('entities.validation.partLabelTooLong');
  });

  it('validates serialized fields max byte size and parts count cap', () => {
    const big = emptyDraft('brand');
    big.name = 'Big';
    // 10 items * 3500 ASCII chars > 32768 bytes while each item <= 4000
    big.fields.do = Array.from({ length: 10 }, () => 'x'.repeat(3500));
    expect(validateEntityDraft(big, 'create').fields).toEqual({
      key: 'entities.validation.fieldsTooLarge',
      params: { max: FIELDS_SERIALIZED_MAX },
    });

    const tooManyParts = emptyDraft('brand');
    tooManyParts.name = 'Many Parts';
    tooManyParts.parts = Array.from({ length: PARTS_MAX + 1 }, (_, i) => ({
      assetId: `a${i}`,
      role: 'logo',
      label: '',
    }));
    expect(validateEntityDraft(tooManyParts, 'create').parts).toEqual({
      key: 'entities.validation.partsTooMany',
      params: { max: PARTS_MAX },
    });
  });
});

describe('isDraftDirty and request builders', () => {
  it('detects dirty state accurately and ignores surrounding whitespace', () => {
    const entity = entityItem(1);
    const original = draftFromEntity(entity);
    const same = draftFromEntity(entity);
    same.name = `  ${same.name}  `;
    expect(isDraftDirty(original, same)).toBe(false);

    const changed = draftFromEntity(entity);
    changed.fields.colors = ['#112233', '#ffffff'];
    expect(isDraftDirty(original, changed)).toBe(true);
  });

  it('builds a clean CreateEntityRequest omitting empty optional properties', () => {
    const draft = emptyDraft('voice');
    draft.name = '  Studio Narrator  ';
    draft.fields.label = '  Crisp mid-range  ';
    expect(buildCreateRequest(draft)).toEqual({
      kind: 'voice',
      name: 'Studio Narrator',
      fields: { label: 'Crisp mid-range' },
    });
  });

  it('returns null from buildUpdateRequest when unchanged, omits kind, and sends categoryLabel: null when cleared', () => {
    const entity = entityItem(1, { version: 4, categoryLabel: 'Cosmetics' });
    const unchanged = draftFromEntity(entity);
    expect(buildUpdateRequest(entity, unchanged)).toBeNull();

    const clearedCategory = draftFromEntity(entity);
    clearedCategory.categoryLabel = '   ';
    const patchClear = buildUpdateRequest(entity, clearedCategory);
    expect(patchClear).toEqual({ baseVersion: 4, categoryLabel: null });
    expect('kind' in (patchClear ?? {})).toBe(false);

    const renamedOnly = draftFromEntity(entity);
    renamedOnly.name = 'Brand One Renamed';
    const patchRename = buildUpdateRequest(entity, renamedOnly);
    expect(patchRename).toEqual({ baseVersion: 4, name: 'Brand One Renamed' });
    expect('categoryLabel' in (patchRename ?? {})).toBe(false);
    expect('kind' in (patchRename ?? {})).toBe(false);
  });
});

describe('entitiesApi helpers', () => {
  it('builds listEntitiesParams omitting default filters', () => {
    expect(
      listEntitiesParams({ kind: 'all', q: '', tag: '', category: '', page: 0 }),
    ).toEqual({ page: 0, size: ENTITY_PAGE_SIZE });

    expect(
      listEntitiesParams({
        kind: 'product',
        q: 'serum',
        tag: 'summer',
        category: 'Skincare',
        page: 2,
      }),
    ).toEqual({
      page: 2,
      size: ENTITY_PAGE_SIZE,
      kind: 'product',
      q: 'serum',
      tag: 'summer',
      category: 'Skincare',
    });
  });

  it('classifies ApiError 404/409 and extracts field errors and problem messages', () => {
    const notFound = new ApiError(404, { status: 404, detail: 'Not found' });
    const conflict = new ApiError(409, { status: 409, detail: 'Version conflict' });
    const badRequest = new ApiError(400, {
      status: 400,
      title: 'Bad Request',
      detail: 'Validation failed',
      errors: { name: 'Name is required', handle: 'Invalid handle' },
    });

    expect(isNotFound(notFound)).toBe(true);
    expect(isNotFound(conflict)).toBe(false);
    expect(isConflict(conflict)).toBe(true);
    expect(isConflict(notFound)).toBe(false);
    expect(fieldErrorsOf(badRequest)).toEqual({
      name: 'Name is required',
      handle: 'Invalid handle',
    });
    expect(fieldErrorsOf(new Error('boom'))).toEqual({});
    expect(problemMessageOf(conflict)).toBe('Version conflict');
    expect(problemMessageOf(new Error('boom'))).toBeNull();

    const viHandleConflict = new ApiError(409, {
      status: 409,
      detail: 'Mã định danh này đã được thực thể khác dùng.',
    });
    const enHandleConflict = new ApiError(409, {
      status: 409,
      detail: 'Handle is already taken.',
    });
    expect(isHandleConflict(viHandleConflict)).toBe(true);
    expect(isHandleConflict(enHandleConflict)).toBe(true);
    expect(isHandleConflict(conflict)).toBe(false);
    expect(isHandleConflict(conflict, { handle: 'Already used' })).toBe(true);
    expect(isHandleConflict(notFound)).toBe(false);
  });
});

describe('entities locale parity', () => {
  it('has identical keys in en and vi locale files', () => {
    expect(collectKeys(enEntities)).toEqual(collectKeys(viEntities));
  });
});
