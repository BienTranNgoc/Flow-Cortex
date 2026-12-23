import type { Verdict } from './audience';
import { Reason } from './AudiencePanel';

interface AudienceNotesProps {
  /** Names the notes for the line's box, without the button. */
  id: string;
  /** The viewers who leave at this line. */
  leaving: readonly Verdict[];
  outdated: boolean;
  onBack: () => void;
}

export function AudienceNotes({ id, leaving, outdated, onBack }: Readonly<AudienceNotesProps>) {
  if (leaving.length === 0) return null;
  return (
    <div className="audience-notes">
      <div id={id}>
        {leaving.map(({ key, name, reason }) => (
          <p key={key}>
            {name} leaves here{reason === null ? '. ' : ': '}
            <Reason reason={reason} />
            {outdated && ' (before your edits)'}
          </p>
        ))}
      </div>
      <button type="button" onClick={onBack}>
        Back to viewers
      </button>
    </div>
  );
}
