import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import './WorkflowBuilderPage.css';

interface UnsavedTextBlockProps {
  readonly text: string;
}

/** The text the owner typed before the server refused the write, read-only and copyable. */
export function UnsavedTextBlock({ text }: Readonly<UnsavedTextBlockProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const [copied, setCopied] = useState(false);
  if (!text) return null;
  return (
    <section className="wb-unsaved" aria-labelledby={titleId}>
      <h2 id={titleId} className="wb-list__title">
        {t('workflowBuilder.unsaved.title')}
      </h2>
      <textarea
        className="wb-unsaved__text"
        readOnly
        rows={8}
        value={text}
        aria-labelledby={titleId}
      />
      <button
        type="button"
        onClick={() => {
          void navigator.clipboard?.writeText(text).then(() => setCopied(true));
        }}
      >
        {t('workflowBuilder.unsaved.copy')}
      </button>
      <p role="status" className="visually-hidden">
        {copied ? t('workflowBuilder.unsaved.copied') : ''}
      </p>
    </section>
  );
}
