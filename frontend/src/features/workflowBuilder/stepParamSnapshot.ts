import { readFileSync } from 'node:fs';
import { join } from 'node:path';

/**
 * `contracts/step-param-schemas.json`, read at test run time. It is read, not imported, so the
 * production build (whose Docker context has no `contracts/`) never has to resolve it.
 */
export const snapshot = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contracts/step-param-schemas.json'), 'utf8'),
) as { types: Record<string, unknown> };
