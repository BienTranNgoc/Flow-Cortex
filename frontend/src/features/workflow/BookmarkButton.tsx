import { BookmarkSimple } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { bookmarkProblem } from './bookmarkProblem';
import { useBookmarkToggle } from './useBookmark';
import './workflowActions.css';

interface BookmarkButtonProps {
  readonly workflowId: string;
  /** The workflow name, so the accessible name tells one row's toggle from the next. */
  readonly name: string;
  readonly bookmarked: boolean;
  readonly showLabel?: boolean;
}

/**
 * The save toggle of one workflow. It sits beside the link to the workflow, never inside it, and
 * shows the pressed state at once from the request it just sent, before the caches catch up.
 */
export function BookmarkButton({
  workflowId,
  name,
  bookmarked,
  showLabel = false,
}: Readonly<BookmarkButtonProps>) {
  const { t } = useTranslation();
  const { toggle, isPending, pendingValue, error } = useBookmarkToggle(workflowId);
  const pressed = isPending && pendingValue !== undefined ? pendingValue : bookmarked;
  const label = t(pressed ? 'workflowActions.bookmark.unsave' : 'workflowActions.bookmark.save', { name });

  return (
    <span className="wf-bookmark">
      <button
        type="button"
        className={
          showLabel
            ? 'cortex-btn cortex-btn--ghost wf-bookmark__btn wf-bookmark__btn--labeled'
            : 'wf-bookmark__btn'
        }
        aria-pressed={pressed}
        aria-busy={isPending}
        aria-label={label}
        title={label}
        onClick={() => toggle(pressed)}
      >
        <BookmarkSimple size={showLabel ? 14 : 18} weight={pressed ? 'fill' : 'regular'} aria-hidden="true" />
        {showLabel && (
          <span>
            {t(pressed ? 'workflowActions.bookmark.shortSaved' : 'workflowActions.bookmark.shortSave')}
          </span>
        )}
      </button>
      {error && (
        <span role="alert" className="wf-bookmark__alert">
          {bookmarkProblem(error, t)}
        </span>
      )}
    </span>
  );
}
