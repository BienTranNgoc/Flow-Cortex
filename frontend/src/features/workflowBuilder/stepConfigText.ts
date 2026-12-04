import type { StepConfig } from './builderApi';

/** Longest settings object the server accepts, counted on its serialized form. */
export const CONFIG_MAX_LENGTH = 50_000;

export type ConfigProblem = 'notJson' | 'notObject' | 'tooLong';

export type ConfigParse =
  | { readonly ok: true; readonly value: StepConfig }
  | { readonly ok: false; readonly problem: ConfigProblem };

/** An emptied field means no settings, so it parses to `{}`. */
export function parseConfigText(text: string): ConfigParse {
  if (!text.trim()) return { ok: true, value: {} };
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return { ok: false, problem: 'notJson' };
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return { ok: false, problem: 'notObject' };
  }
  if (JSON.stringify(parsed).length > CONFIG_MAX_LENGTH) return { ok: false, problem: 'tooLong' };
  return { ok: true, value: parsed as StepConfig };
}

/** The text the editor starts from. */
export function configText(config: StepConfig | null): string {
  return config && Object.keys(config).length > 0 ? JSON.stringify(config, null, 2) : '';
}
