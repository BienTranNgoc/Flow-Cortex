import type { FocusEvent, KeyboardEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { AudienceNotes } from '../audience/AudienceNotes';
import type { Audience } from '../audience/useAudience';
import { WordingLabels } from '../wording/WordingLabels';
import { formatClock, lineLength, lineLimit, type DubSegment } from './dubSegments';

interface SegmentRowProps {
  id: string;
  segment: DubSegment;
  position: number;
  line: string;
  edited: boolean;
  /** The video is at this line now. */
  current: boolean;
  refused: string | undefined;
  readOnly: boolean;
  audience: Audience;
  boxRef: (element: HTMLTextAreaElement | null) => void;
  onEdit: (line: string) => void;
  onUndo: () => void;
  /** Moves the video to this line; absent when there is no video. */
  onJump: (() => void) | undefined;
  onEnter: () => void;
  onLeave: () => void;
  onNext: () => void;
}

/** One timed line of a dub review: its Chinese text, and its Vietnamese text to edit. */
export function SegmentRow({
  id,
  segment,
  position,
  line,
  edited,
  current,
  refused,
  readOnly,
  audience,
  boxRef,
  onEdit,
  onUndo,
  onJump,
  onEnter,
  onLeave,
  onNext,
}: Readonly<SegmentRowProps>) {
  const { t } = useTranslation();
  const length = lineLength(line);
  const limit = lineLimit(segment);
  const overLimit = length > limit;
  const silent = line.trim() === '';
  const rules = segment.rules ?? [];
  const leaving = audience.verdicts.filter((verdict) => verdict.position === position);
  const described = [
    `${id}-time`,
    `${id}-length`,
    rules.length > 0 ? `${id}-wording` : null,
    leaving.length > 0 ? `${id}-viewers` : null,
    overLimit || silent ? `${id}-limit` : null,
    refused ? `${id}-error` : null,
  ]
    .filter(Boolean)
    .join(' ');
  const time = t('dub.review.lineTime', {
    number: position + 1,
    start: formatClock(segment.startMs),
    end: formatClock(segment.endMs),
  });

  const onBlur = (event: FocusEvent<HTMLLIElement>) => {
    // No new target (a click on the page, a button in Safari) keeps the row, so the click lands.
    const next = event.relatedTarget;
    if (next && !event.currentTarget.contains(next)) onLeave();
  };
  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    // While an input method composes a syllable, Enter belongs to it.
    if (event.key !== 'Enter' || event.nativeEvent.isComposing) return;
    event.preventDefault();
    if (event.ctrlKey || event.metaKey) onNext();
  };

  return (
    <li
      className="dub-segment"
      aria-current={current ? 'true' : undefined}
      onFocus={onEnter}
      onBlur={onBlur}
    >
      <div className="dub-segment-head">
        {onJump ? (
          <button type="button" id={`${id}-time`} className="dub-segment-time" onClick={onJump}>
            <span className="visually-hidden">{t('dub.review.jump')} </span>
            {time}
          </button>
        ) : (
          <p id={`${id}-time`} className="dub-segment-time">
            {time}
          </p>
        )}
        {edited && <span className="dub-segment-edited">{t('dub.review.edited')}</span>}
      </div>
      <span className="dub-segment-label">{t('dub.review.chinese')}</span>
      <p className="dub-segment-zh" lang="zh-Hans">
        {segment.zh}
      </p>
      <label htmlFor={id} className="dub-segment-label">
        {t('dub.review.vietnamese')}
        <span className="visually-hidden">
          {` ${t('dub.review.lineNumber', { number: position + 1 })}`}
        </span>
      </label>
      <textarea
        id={id}
        ref={boxRef}
        lang="vi"
        rows={2}
        value={line}
        readOnly={readOnly}
        onChange={(event) => onEdit(event.target.value.replace(/[\r\n]+/g, ' '))}
        onFocus={onJump}
        onKeyDown={onKeyDown}
        aria-invalid={refused ? true : undefined}
        aria-describedby={described}
      />
      <div className="dub-segment-foot">
        <p id={`${id}-length`} className="dub-segment-length" data-over={overLimit || undefined}>
          {t('dub.review.length', { used: length, limit })}
        </p>
        {edited && !readOnly && (
          <button type="button" className="cortex-btn cortex-btn--ghost" onClick={onUndo}>
            {t('dub.review.undo')}
            <span className="visually-hidden">
              {` ${t('dub.review.lineNumber', { number: position + 1 })}`}
            </span>
          </button>
        )}
      </div>
      {rules.length > 0 && (
        <div id={`${id}-wording`} aria-live="polite">
          <WordingLabels rules={rules} line={line} />
        </div>
      )}
      <AudienceNotes
        id={`${id}-viewers`}
        leaving={leaving}
        outdated={audience.outdated}
        onBack={() => audience.backToViewers(position)}
      />
      <div aria-live="polite">
        {(overLimit || silent) && (
          <p id={`${id}-limit`} className="field-hint">
            {t(silent ? 'dub.review.silent' : 'dub.review.overLimit')}
          </p>
        )}
      </div>
      {refused && (
        <div id={`${id}-error`} className="field-error" role="alert">
          <p className="form-error">{refused}</p>
        </div>
      )}
    </li>
  );
}
