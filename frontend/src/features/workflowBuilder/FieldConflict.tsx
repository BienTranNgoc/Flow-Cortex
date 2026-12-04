import { useTranslation } from 'react-i18next';

interface FieldConflictProps {
  readonly id: string;
  /** The stored value another window set. */
  readonly theirs: string;
  readonly onKeepMine: () => void;
  readonly onUseTheirs: () => void;
}

/** A field whose stored value moved while it held unsaved text: the owner picks which one wins. */
export function FieldConflict({
  id,
  theirs,
  onKeepMine,
  onUseTheirs,
}: Readonly<FieldConflictProps>) {
  const { t } = useTranslation();
  return (
    <div id={id} role="alert" className="wb-conflict wb-refusal">
      {t('workflowBuilder.conflict.changed')}
      <span className="wb-conflict__value">{theirs || t('workflowBuilder.conflict.empty')}</span>
      <span className="wb-conflict__actions">
        <button type="button" onClick={onKeepMine}>
          {t('workflowBuilder.conflict.keepMine')}
        </button>
        <button type="button" onClick={onUseTheirs}>
          {t('workflowBuilder.conflict.useTheirs')}
        </button>
      </span>
    </div>
  );
}
