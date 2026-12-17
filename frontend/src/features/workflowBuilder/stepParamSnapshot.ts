import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { StepFiles } from '@flow-cortex/api-client';

/**
 * `contracts/step-param-schemas.json`, read at test run time. It is read, not imported, so the
 * production build (whose Docker context has no `contracts/`) never has to resolve it.
 */
export const snapshot = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contracts/step-param-schemas.json'), 'utf8'),
) as { types: Record<string, unknown> };

/** `contracts/step-file-ports.json`: the `files` object each type publishes, read the same way. */
export const portsSnapshot = JSON.parse(
  readFileSync(join(import.meta.dirname, '../../../../contracts/step-file-ports.json'), 'utf8'),
) as { types: Record<string, StepFiles> };
