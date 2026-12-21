import { useTranslation } from 'react-i18next';
import type { ReactNode } from 'react';
import './reader.css';

export interface ReaderHeading {
  readonly id: string;
  readonly label: string;
}

export function ReaderContents({
  headings,
  related,
}: Readonly<{
  headings: readonly ReaderHeading[];
  related?: ReactNode;
}>) {
  const { t } = useTranslation();
  if (headings.length === 0 && !related) return null;

  return (
    <nav className="reader-contents page-card" aria-label={t('common.docs.contents')}>
      <p className="reader-contents__title">{t('common.docs.contents')}</p>
      <ul>
        {headings.map(({ id, label }) => (
          <li key={id}>
            <a href={`#${id}`}>{label}</a>
          </li>
        ))}
        {related && <li>{related}</li>}
      </ul>
    </nav>
  );
}
