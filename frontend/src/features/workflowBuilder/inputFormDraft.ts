import { ApiError, type WorkflowInputField } from '@flow-cortex/api-client';

export type FieldType = WorkflowInputField['type'];

export const FIELD_TYPES: readonly FieldType[] = [
  'short_text',
  'long_text',
  'number',
  'yes_no',
  'choice',
  'date',
  'link',
  'file',
];

/** The most fields the server takes. */
export const MAX_FIELDS = 30;

/** One field as it is being edited: every value is the text in its control. */
export interface FieldDraft {
  /** Tells rows apart while their keys are being typed; never sent. */
  readonly row: number;
  readonly key: string;
  /** False while the key still follows the name. */
  readonly keyTyped: boolean;
  readonly label: string;
  readonly help: string;
  readonly type: FieldType;
  readonly required: boolean;
  readonly defaultValue: string;
  readonly maxLength: string;
  readonly min: string;
  readonly max: string;
  /** One option per line. */
  readonly options: string;
}

const numberText = (value: number | null | undefined) =>
  value === null || value === undefined ? '' : String(value);

export function draftsOf(fields: readonly WorkflowInputField[]): FieldDraft[] {
  return fields.map((field, row) => ({
    row,
    key: field.key,
    keyTyped: true,
    label: field.label,
    help: field.help ?? '',
    type: field.type,
    required: field.required,
    defaultValue: field.defaultValue ?? '',
    maxLength: numberText(field.maxLength),
    min: numberText(field.min),
    max: numberText(field.max),
    options: (field.options ?? []).join('\n'),
  }));
}

export function newDraft(row: number): FieldDraft {
  return {
    row,
    key: '',
    keyTyped: false,
    label: '',
    help: '',
    type: 'short_text',
    required: false,
    defaultValue: '',
    maxLength: '',
    min: '',
    max: '',
    options: '',
  };
}

/** The key a field gets from its name: `Chủ đề bài viết` becomes `chu_de_bai_viet`, numbered when taken. */
export function keyFromLabel(label: string, taken: readonly string[]): string {
  const plain = label
    .toLowerCase()
    .replace(/đ/g, 'd')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^[_0-9]+|_+$/g, '')
    .slice(0, 36)
    .replace(/_+$/, '');
  if (plain === '' || !taken.includes(plain)) return plain;
  let number = 2;
  while (taken.includes(`${plain}_${number}`)) number += 1;
  return `${plain}_${number}`;
}

export const optionsOf = (draft: FieldDraft): string[] =>
  draft.options
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line !== '');

/** `undefined` for an empty control; a text that is no number stays out and is reported by {@link numberFaults}. */
function numberOf(text: string): number | undefined {
  const value = Number(text.trim());
  return text.trim() === '' || !Number.isFinite(value) ? undefined : value;
}

/** The limits whose text is not a number, as the paths the server would name. */
export function numberFaults(drafts: readonly FieldDraft[]): string[] {
  const wrong = (text: string) => text.trim() !== '' && !Number.isFinite(Number(text.trim()));
  return drafts.flatMap((draft, index) => [
    ...(usesLength(draft.type) && draft.maxLength.trim() !== '' && !/^\d+$/.test(draft.maxLength.trim())
      ? [`fields[${index}].maxLength`]
      : []),
    ...(draft.type === 'number' && (wrong(draft.min) || wrong(draft.max))
      ? [`fields[${index}].max`]
      : []),
  ]);
}

export const usesLength = (type: FieldType) => type === 'short_text' || type === 'long_text';

/** What the save sends: only what the field's type uses. */
export function fieldsOf(drafts: readonly FieldDraft[]): WorkflowInputField[] {
  return drafts.map((draft) => {
    const maxLength = usesLength(draft.type) ? numberOf(draft.maxLength) : undefined;
    const min = draft.type === 'number' ? numberOf(draft.min) : undefined;
    const max = draft.type === 'number' ? numberOf(draft.max) : undefined;
    const defaultValue = draft.type === 'file' ? '' : draft.defaultValue.trim();
    return {
      key: draft.key.trim(),
      label: draft.label.trim(),
      type: draft.type,
      required: draft.required,
      ...(draft.help.trim() ? { help: draft.help.trim() } : {}),
      ...(defaultValue ? { defaultValue } : {}),
      ...(maxLength === undefined ? {} : { maxLength }),
      ...(min === undefined ? {} : { min }),
      ...(max === undefined ? {} : { max }),
      ...(draft.type === 'choice' ? { options: optionsOf(draft) } : {}),
    };
  });
}

/** The server's reasons by path (`fields[1].key`, or `fields` for the whole list). */
export function formErrors(error: unknown): Record<string, string> {
  const errors = error instanceof ApiError ? (error.problem?.errors ?? {}) : {};
  return Object.fromEntries(Object.entries(errors).filter(([path]) => /^fields(\[|$)/.test(path)));
}
