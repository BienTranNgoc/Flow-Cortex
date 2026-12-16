import { useTranslation } from 'react-i18next';

/** One step that holds text no write has carried, with why; `id` is the step's first id. */
export interface UnsavedLine {
  readonly id: string;
  readonly text: string;
}

/** Step text the server did not take; each line names the step and the reason (WB-611). */
export class UnsavedEditsError extends Error {
  readonly lines: readonly UnsavedLine[];

  constructor(lines: readonly UnsavedLine[]) {
    super('A step edit was not saved');
    this.lines = lines;
  }
}

/** The steps whose text was not saved, shared by every dialog that settles panel edits first. */
export function UnsavedEditsList({ lines }: Readonly<{ lines: readonly UnsavedLine[] }>) {
  const { t } = useTranslation();
  if (lines.length === 0) return null;
  return (
    <ul aria-label={t('workflowBuilder.publish.unsavedList')}>
      {lines.map((line) => (
        <li key={line.id}>{line.text}</li>
      ))}
    </ul>
  );
}
