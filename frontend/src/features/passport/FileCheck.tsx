import { useId, useRef, useState, type ChangeEvent } from 'react';
import { canCheckFiles, checkFile, type FileCheckResult } from './checkFile';
import { COPY, formatExportedAt } from './passportCopy';
import { PassportIcon } from './PassportIcon';

interface FileCheckProps {
  original: { sha256: string; bytes: number };
  exportedAt: string;
  /** What a visitor can still compare by eye, e.g. the length alone when the lines are hidden. */
  compare: string;
}

function resultText(result: FileCheckResult, exportedAt: string, compare: string) {
  switch (result.outcome) {
    case 'match':
      return [COPY.match, COPY.matchNext(formatExportedAt(exportedAt))];
    case 'no-match':
      return [COPY.noMatch, COPY.noMatchNext(compare)];
    case 'not-video':
      return [COPY.notVideo, COPY.notVideoNext];
    case 'not-checked':
      return [COPY.notChecked, COPY.notCheckedNext[result.reason]];
  }
}

export function FileCheck({ original, exportedAt, compare }: Readonly<FileCheckProps>) {
  const titleId = useId();
  const hintId = useId();
  const [fileName, setFileName] = useState('');
  const [result, setResult] = useState<FileCheckResult | 'checking'>();
  // A second file may be chosen while the first is still being read; only the last one answers.
  const latest = useRef(0);

  const onPick = async (event: ChangeEvent<HTMLInputElement>) => {
    const input = event.currentTarget;
    const file = input.files?.[0];
    if (!file) return;
    // Otherwise choosing the same file again would not fire a change.
    input.value = '';
    const current = ++latest.current;
    setFileName(file.name);
    setResult('checking');
    const outcome = await checkFile(file, original);
    if (latest.current === current) setResult(outcome);
  };

  const shown = result && result !== 'checking' ? result : undefined;
  const [headline, detail] = shown ? resultText(shown, exportedAt, compare) : [];

  return (
    <section className="passport-section" aria-labelledby={titleId}>
      <h2 id={titleId}>{COPY.fileTitle}</h2>
      {canCheckFiles() ? (
        <>
          <div id={hintId}>
            <p>{COPY.filePrivate}</p>
            <p className="passport-muted">{COPY.fileIphone}</p>
          </div>
          <label className="passport-pick">
            {/* No `accept`: it would hide an export that was renamed without its extension. */}
            <input
              type="file"
              className="visually-hidden"
              aria-describedby={hintId}
              onChange={(event) => void onPick(event)}
            />
            {COPY.pick}
          </label>
        </>
      ) : (
        <p className="passport-note">
          <PassportIcon name="info" />
          <span>{COPY.insecurePage}</span>
        </p>
      )}
      <div role="status">
        {result === 'checking' && <p className="passport-checking">{COPY.checking}</p>}
        {shown && (
          <div className="passport-result" data-outcome={shown.outcome}>
            <PassportIcon name={shown.outcome === 'match' ? 'match' : 'info'} />
            <div>
              <p className="passport-result-headline">{headline}</p>
              <p>{detail}</p>
              <p className="passport-file-name">{fileName}</p>
            </div>
          </div>
        )}
      </div>
    </section>
  );
}
