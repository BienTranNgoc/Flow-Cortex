import { useTranslation } from 'react-i18next';
import { viewerName, type Verdict } from './audience';
import { Reason } from './Reason';

interface AudienceNotesProps {
  /** Names the notes for the line's box, without the button. */
  id: string;
  /** The viewers who leave at this line. */
  leaving: readonly Verdict[];
  outdated: boolean;
  onBack: () => void;
}

export function AudienceNotes({ id, leaving, outdated, onBack }: Readonly<AudienceNotesProps>) {
  const { t } = useTranslation();
  if (leaving.length === 0) return null;
  return (
    <div className="audience-notes">
      <div id={id}>
        {leaving.map(({ key, reason }) => (
          <p key={key}>
            {`${t('audience.leavesHere', { name: viewerName(key, t) })}${reason === null ? '. ' : ': '}`}
            <Reason reason={reason} />
            {outdated && ` ${t('audience.beforeEdits')}`}
          </p>
        ))}
      </div>
      <button type="button" className="cortex-btn cortex-btn--ghost" onClick={onBack}>
        {t('audience.back')}
      </button>
    </div>
  );
}
