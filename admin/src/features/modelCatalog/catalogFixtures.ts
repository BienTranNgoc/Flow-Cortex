import type { CatalogCapability, CatalogModel } from '@flow-cortex/api-client';

/** A catalogued capability as the list and detail routes answer it; override what a case needs. */
export function capabilityRow(overrides: Partial<CatalogCapability> = {}): CatalogCapability {
  return {
    capability: 'echo',
    category: 'control',
    uiGroup: 'control',
    enabled: true,
    registered: true,
    modelRouted: false,
    modelCount: 0,
    enabledModelCount: 0,
    resolution: { status: 'MODEL_LESS', runnableModelKeys: [] },
    createdAt: '2026-11-20T00:00:00Z',
    updatedAt: '2026-11-20T00:00:00Z',
    ...overrides,
  };
}

/** A model row as the models route answers it. */
export function modelRow(overrides: Partial<CatalogModel> = {}): CatalogModel {
  return {
    capability: 'generate_video',
    modelKey: 'seedance-1',
    providerKey: 'byteplus',
    mode: 'video',
    enabled: true,
    notImplemented: false,
    adapterStatus: 'READY',
    createdAt: '2026-11-20T00:00:00Z',
    updatedAt: '2026-11-20T00:00:00Z',
    ...overrides,
  };
}
