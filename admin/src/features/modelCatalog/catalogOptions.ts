import type { CatalogModel, ModelDescriptor } from '@flow-cortex/api-client';

/** The values the database CHECK constraints accept; the server is the arbiter, these only fill the selects. */
export const CATEGORIES = [
  'ingest',
  'analyze',
  'generate',
  'transform',
  'present',
  'review',
  'deliver',
  'control',
] as const;

export const UI_GROUPS = [
  'input',
  'generate',
  'edit',
  'replace',
  'analyze',
  'deliver',
  'control',
] as const;

export const MODES = [
  'text',
  'image',
  'video',
  'audio',
  'transform',
  'deliver',
  'ingest',
  'control',
] as const;

/** The tiers a model row may carry; the server's CHECK constraint is the arbiter. */
export const TIERS = ['cheap', 'standard', 'premium', 'vn_native'] as const;

export const ICON_PATTERN = /^[a-z0-9-]{1,64}$/;
export const MODEL_KEY_PATTERN = /^[A-Za-z0-9._:-]+(\/[A-Za-z0-9._:-]+)*$/;
export const PROVIDER_KEY_PATTERN = /^[a-z0-9._-]{1,64}$/;
export const MAX_MODEL_KEY = 128;
export const MAX_LABEL = 128;

export type DescriptorTone = 'success' | 'warning' | 'error';

/** Status pill tone of a descriptor: stable is fine, preview is a caution, deprecated is refused by the server. */
export function descriptorTone(status: ModelDescriptor['status']): DescriptorTone {
  if (status === 'stable') return 'success';
  if (status === 'preview') return 'warning';
  return 'error';
}

/** What the server's `resolution.status` can read; the server sends a plain string, so unknown codes are shown as they are. */
export const RESOLUTION_STATUSES = [
  'MODEL_LESS',
  'RESOLVED',
  'CATALOG_UNAVAILABLE',
  'UNKNOWN_CAPABILITY',
  'CAPABILITY_DISABLED',
  'NO_MODEL',
  'AMBIGUOUS',
] as const;

export const ADAPTER_STATUSES = [
  'READY',
  'PROVIDER_NOT_REGISTERED',
  'PROVIDER_NOT_CONFIGURED',
  'MODEL_NOT_ACCEPTED',
] as const;

export type PillTone = 'success' | 'warning' | 'error' | 'info' | 'muted';

/** `labelKey` is null for a status this build does not know: show the code itself. */
export interface StatusPillSpec {
  readonly labelKey: string | null;
  readonly tone: PillTone;
}

const RESOLUTION_TONES: Record<(typeof RESOLUTION_STATUSES)[number], PillTone> = {
  MODEL_LESS: 'info',
  RESOLVED: 'success',
  CATALOG_UNAVAILABLE: 'warning',
  UNKNOWN_CAPABILITY: 'warning',
  CAPABILITY_DISABLED: 'muted',
  NO_MODEL: 'error',
  AMBIGUOUS: 'warning',
};

const ADAPTER_TONES: Record<(typeof ADAPTER_STATUSES)[number], PillTone> = {
  READY: 'success',
  PROVIDER_NOT_REGISTERED: 'error',
  PROVIDER_NOT_CONFIGURED: 'warning',
  MODEL_NOT_ACCEPTED: 'error',
};

function pillOf(
  status: string,
  tones: Readonly<Record<string, PillTone>>,
  group: 'resolution' | 'adapter',
): StatusPillSpec {
  const tone = Object.hasOwn(tones, status) ? tones[status] : undefined;
  return tone
    ? { labelKey: `modelCatalog.${group}.${status}`, tone }
    : { labelKey: null, tone: 'muted' };
}

/** Label key and tone of a capability's resolution status. */
export function resolutionPill(status: string): StatusPillSpec {
  return pillOf(status, RESOLUTION_TONES, 'resolution');
}

/** Label key and tone of a model row's adapter status. */
export function adapterPill(status: string): StatusPillSpec {
  return pillOf(status, ADAPTER_TONES, 'adapter');
}

/** A row's label for the vendor and maker columns: both when they differ, one when only one is set. */
export function labelPair(row: Pick<CatalogModel, 'vendorLabel' | 'makerLabel'>): string {
  const parts = [row.vendorLabel, row.makerLabel].filter((part): part is string => !!part);
  return parts.filter((part, index) => parts.indexOf(part) === index).join(' / ');
}
