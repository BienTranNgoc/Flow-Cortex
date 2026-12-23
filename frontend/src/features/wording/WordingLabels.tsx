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
  return (
    <>
      {rules.map((rule) => {
        const used = containsWording(line, rule.vi);
        return (
          <p
            key={`${rule.zh} ${rule.vi}`}
            className={used ? 'dub-wording' : 'dub-wording dub-wording-unused'}
          >
            {used ? 'From your memory: ' : 'Not used here: '}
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
  const count = segments.filter((segment, position) =>
    segment.rules?.some((rule) => containsWording(lines[position] ?? '', rule.vi)),
  ).length;
  if (count === 0) return null;
  return (
    <p>
      {count === 1 ? '1 line uses your wording.' : `${count} lines use your wording.`}{' '}
      {/* A new tab, because leaving this page would drop the unsaved edits. */}
      <a className="action-link" href="/wording-memory" target="_blank" rel="noreferrer">
        Wording memory<span className="visually-hidden"> in a new tab</span>
      </a>
    </p>
  );
}
