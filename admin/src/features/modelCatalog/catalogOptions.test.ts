import i18n from '../../lib/i18n';
import {
  ADAPTER_STATUSES,
  RESOLUTION_STATUSES,
  adapterPill,
  resolutionPill,
} from './catalogOptions';

const TONES = ['success', 'warning', 'error', 'info', 'muted'];

describe('catalogOptions pills', () => {
  it.each(RESOLUTION_STATUSES)(
    'maps resolution %s to a tone and a label in both languages',
    (status) => {
      const pill = resolutionPill(status);

      expect(TONES).toContain(pill.tone);
      expect(pill.labelKey).toBe(`modelCatalog.resolution.${status}`);
      for (const lng of ['en', 'vi']) expect(i18n.exists(pill.labelKey ?? '', { lng })).toBe(true);
    },
  );

  it.each(ADAPTER_STATUSES)(
    'maps adapter status %s to a tone and a label in both languages',
    (status) => {
      const pill = adapterPill(status);

      expect(TONES).toContain(pill.tone);
      expect(pill.labelKey).toBe(`modelCatalog.adapter.${status}`);
      for (const lng of ['en', 'vi']) expect(i18n.exists(pill.labelKey ?? '', { lng })).toBe(true);
    },
  );

  it('lists every status the server sends', () => {
    expect([...RESOLUTION_STATUSES]).toEqual([
      'MODEL_LESS',
      'RESOLVED',
      'CATALOG_UNAVAILABLE',
      'UNKNOWN_CAPABILITY',
      'CAPABILITY_DISABLED',
      'NO_MODEL',
      'AMBIGUOUS',
    ]);
    expect([...ADAPTER_STATUSES]).toEqual([
      'READY',
      'PROVIDER_NOT_REGISTERED',
      'PROVIDER_NOT_CONFIGURED',
      'MODEL_NOT_ACCEPTED',
    ]);
  });

  it('shows a status this build does not know as a muted pill of its own code', () => {
    expect(resolutionPill('SOMETHING_NEW')).toEqual({ labelKey: null, tone: 'muted' });
    expect(adapterPill('SOMETHING_NEW')).toEqual({ labelKey: null, tone: 'muted' });
  });
});
