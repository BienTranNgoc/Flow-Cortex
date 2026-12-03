import { useId, type ReactNode, type Ref } from 'react';
import { useTranslation } from 'react-i18next';
import type { RefusalText } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import type { ConfigProblem } from './stepConfigText';

interface StepConfigJsonProps {
  readonly text: string;
  readonly onChange: (text: string) => void;
  readonly problem: ConfigProblem | null;
  /** The server's refusal of the saved config; the typed text stays. */
  readonly refusal?: RefusalText | undefined;
  /** Lets the panel move focus here when the server refuses the settings. */
  readonly fieldRef?: Ref<HTMLTextAreaElement>;
  readonly readOnly?: boolean;
  /** Id of a conflict notice rendered as `children`, so the field points at it too. */
  readonly conflictId?: string | undefined;
  readonly children?: ReactNode;
}

/** The raw settings of a step as JSON text; a wrong text is flagged and kept, never discarded. */
export function StepConfigJson({
  text,
  onChange,
  problem,
  refusal,
  fieldRef,
  readOnly,
  conflictId,
  children,
}: Readonly<StepConfigJsonProps>) {
  const { t } = useTranslation();
  const id = useId();
  const messageId = `${id}-message`;
  const invalid = problem !== null || Boolean(refusal);
  const describedBy = [invalid ? messageId : undefined, conflictId].filter(Boolean).join(' ');
  return (
    <div className="field wb-config">
      <label htmlFor={id}>{t('workflowBuilder.panel.config')}</label>
      <textarea
        id={id}
        ref={fieldRef}
        className="wb-config__text"
        value={text}
        rows={10}
        spellCheck={false}
        readOnly={readOnly}
        onChange={(event) => onChange(event.target.value)}
        aria-invalid={invalid || undefined}
        aria-describedby={describedBy || undefined}
      />
      {problem ? (
        <p id={messageId} role="alert" className="wb-refusal">
          {t(`workflowBuilder.panel.${problem}`)}
        </p>
      ) : (
        <RefusalLine refusal={refusal} id={messageId} />
      )}
      {children}
    </div>
  );
}
