import { useTranslation } from 'react-i18next';
import type { ProblemKind } from '@flow-cortex/api-client';

interface ProblemLinesProps {
  readonly problems: readonly ProblemKind[];
  /** The stored reference: the graph does not carry it, so it is shown beside the problem. */
  readonly inputRef: string;
  readonly onFix: (kind: ProblemKind) => void;
}

/** What the graph read says is wrong with this step's reference, each with the control that fixes it. */
export function ProblemLines({ problems, inputRef, onFix }: Readonly<ProblemLinesProps>) {
  const { t } = useTranslation();
  const kinds = [...new Set(problems)];
  if (kinds.length === 0) return null;
  return (
    <section className="wb-problems" aria-label={t('workflowBuilder.problems.region')}>
      <ul className="wb-problems__list">
        {kinds.map((kind) => (
          <li key={kind} className="wb-problems__row">
            <span>
              {t(`workflowBuilder.problems.kinds.${kind}`)}
              {inputRef && (
                <span className="wb-problems__ref">
                  {t('workflowBuilder.problems.stored', { reference: inputRef })}
                </span>
              )}
            </span>
            <button type="button" onClick={() => onFix(kind)}>
              {t(`workflowBuilder.problems.actions.${kind}`)}
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
