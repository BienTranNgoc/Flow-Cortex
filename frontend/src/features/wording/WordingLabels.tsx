import { useTranslation } from 'react-i18next';
import { containsWording } from './containsWording';
import { PairText } from './PairText';

export interface WordingRule {
  zh: string;
  vi: string;
}

/** The remembered wordings offered for a line, each said to be used only while it is in the text. */
export function WordingLabels({
  rules,
  line,
}: Readonly<{ rules: readonly WordingRule[]; line: string }>) {
  const { t } = useTranslation();
  return (
    <>
      {rules.map((rule) => {
        const used = containsWording(line, rule.vi);
        return (
          <p
            key={`${rule.zh} ${rule.vi}`}
            className={used ? 'dub-wording' : 'dub-wording dub-wording-unused'}
          >
            {used ? t('wording.review.used') : t('wording.review.unused')}{' '}
            <PairText zh={rule.zh} vi={rule.vi} />
          </p>
        );
      })}
    </>
  );
}

interface WordingCountProps {
  segments: readonly { rules?: readonly WordingRule[] | undefined }[];
  lines: readonly string[];
}

/** How many lines really use a remembered wording; nothing when none does. */
export function WordingCount({ segments, lines }: Readonly<WordingCountProps>) {
  const { t } = useTranslation();
  const count = segments.filter((segment, position) =>
    segment.rules?.some((rule) => containsWording(lines[position] ?? '', rule.vi)),
  ).length;
  if (count === 0) return null;
  return (
    <p>
      {t(count === 1 ? 'wording.review.countOne' : 'wording.review.countOther', { count })}{' '}
      {/* A new tab, because leaving this page would drop the unsaved edits. */}
      <a className="action-link" href="/wording-memory" target="_blank" rel="noreferrer">
        {t('wording.page.title')}
        <span className="visually-hidden">{` ${t('wording.review.newTab')}`}</span>
      </a>
    </p>
  );
}
