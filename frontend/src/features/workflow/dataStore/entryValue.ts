import type { DataEntryResponse } from '@flow-cortex/api-client';

export const TEXT_TYPE = 'text';
export const ENTRY_TYPES = [TEXT_TYPE, 'json', 'template'] as const;

/** The server's own key rule, checked here so a typo is named before anything is sent. */
const KEY = /^(?!\.{1,2}$)[A-Za-z0-9._-]{1,100}$/;

export const isValidKey = (key: string): boolean => KEY.test(key);

/** What the form edits: `raw` text is the value itself, otherwise it is JSON. */
export interface EntryText {
  readonly text: string;
  readonly raw: boolean;
}

/** The stored value as editable text; JSON is only laid out when that changes none of its digits. */
export function toEntryText(entry: DataEntryResponse): EntryText {
  const parsed: unknown = JSON.parse(entry.valueText);
  if (entry.dataType === TEXT_TYPE && typeof parsed === 'string') {
    return { text: parsed, raw: true };
  }
  const safe = JSON.stringify(parsed) === entry.valueText;
  return { text: safe ? JSON.stringify(parsed, null, 2) : entry.valueText, raw: false };
}

/** The JSON to store, or null when the text is not JSON. */
export function toValueText({ text, raw }: EntryText): string | null {
  if (raw) return JSON.stringify(text);
  try {
    JSON.parse(text);
    return text;
  } catch {
    return null;
  }
}
