import { useTranslation } from 'react-i18next';
import type { Refusal, RefusalText } from './builderErrors';

const KEY = 'workflowBuilder.errors.';

interface RefusalLineProps {
  readonly refusal: RefusalText | Refusal | null | undefined;
  /** Lets a field point `aria-describedby` at the text. */
  readonly id?: string;
  /** Repeats the refused request; offered only for a network failure. */
  readonly onRetry?: (() => void) | undefined;
  /** Refetches the workflow; offered only for a change made at the same moment elsewhere. */
  readonly onReload?: (() => void) | undefined;
}

/**
 * The mapped sentence, then the server's own line when it has one. A refusal that names several
 * entries (a reorder that breaks two readers) lists each in the one alert.
 */
export function RefusalLine({ refusal, id, onRetry, onReload }: Readonly<RefusalLineProps>) {
  const { t } = useTranslation();
  if (!refusal) return null;
  const entries = 'fields' in refusal && refusal.fields.length > 1 ? refusal.fields : null;
  const retry = refusal.key === `${KEY}network` ? onRetry : undefined;
  const reload = refusal.key === `${KEY}concurrentUpdate` ? onReload : undefined;
  const text = (
    <p id={id} role="alert" className="wb-refusal">
      {entries ? (
        entries.map((entry) => (
          <span key={`${entry.field}-${entry.order}`} className="wb-refusal__entry">
            {t(entry.key, entry.params)}
          </span>
        ))
      ) : (
        <>
          {t(refusal.key, refusal.params)}
          {refusal.serverLine && <span className="wb-refusal__server">{refusal.serverLine}</span>}
        </>
      )}
    </p>
  );
  const action = retry ?? reload;
  if (!action) return text;
  return (
    <div className="wb-refusal-row">
      {text}
      <button type="button" onClick={action}>
        {t(retry ? 'workflowBuilder.recovery.retry' : 'workflowBuilder.recovery.reload')}
      </button>
    </div>
  );
}
