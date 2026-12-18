import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import i18n from '../lib/i18n';

/** Read, not imported: the production build has no `contracts/` (rule L-073). */
const ports = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../contracts/step-file-ports.json'), 'utf8'),
) as {
  types: Record<string, { inputs: { key: string }[] | null; outputs: { name: string }[] | null }>;
};

const slotKeys = [
  ...new Set(
    Object.values(ports.types)
      .flatMap((entry) => entry.inputs ?? [])
      .map((s) => s.key),
  ),
].sort();
const outputNames = [
  ...new Set(
    Object.values(ports.types)
      .flatMap((entry) => entry.outputs ?? [])
      .map((o) => o.name),
  ),
].sort();

const MISSING = '__missing__';
const labelIn = (lng: string, key: string) =>
  i18n.t(key, { lng, fallbackLng: false, defaultValue: MISSING }) as string;

describe('step port labels', () => {
  it('reads the published slots and outputs', () => {
    expect(slotKeys).toContain('video');
    expect(slotKeys).toContain('clip');
    expect(outputNames).toContain('video.mp4');
    expect(outputNames).toContain('video');
  });

  it.each(['en', 'vi'])('has a label in %s for every slot key', (lng) => {
    for (const key of slotKeys) {
      const label = labelIn(lng, `workflowBuilder.stepPorts.in.${key}`);
      expect(label, `stepPorts.in.${key}`).not.toBe(MISSING);
      expect(label.trim(), `stepPorts.in.${key}`).not.toBe('');
    }
  });

  it.each(['en', 'vi'])('has a label in %s for every output name', (lng) => {
    for (const name of outputNames) {
      const label = labelIn(lng, `workflowBuilder.stepPorts.out.${name}`);
      expect(label, `stepPorts.out.${name}`).not.toBe(MISSING);
      expect(label.trim(), `stepPorts.out.${name}`).not.toBe('');
    }
  });
});
