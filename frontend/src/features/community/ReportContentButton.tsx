import { CommunityReportRequestReason } from '@flow-cortex/api-client';
import { Flag } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../app/LazyDialog';
import { useReportContent } from './usePosts';

const loadReportDialog = () =>
  import('../workflow/reviews/ReportDialog').then((module) => ({
    default: module.ReportDialog<CommunityReportRequestReason>,
  }));

const REASONS = Object.values(CommunityReportRequestReason);

interface ReportContentButtonProps {
  readonly postId: string;
  /** Set when a reply under the post is reported instead of the post. */
  readonly replyId?: string;
  /** Who wrote it, so one item's button is told from the next. */
  readonly authorName: string;
}

/** Reports somebody else's post or reply to the platform's staff. */
export function ReportContentButton({ postId, replyId, authorName }: ReportContentButtonProps) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const report = useReportContent(postId, replyId);
  const label = t(replyId ? 'community.report.reply' : 'community.report.post', {
    name: authorName,
  });

  return (
    <>
      <button
        type="button"
        className="cortex-btn cortex-btn--ghost"
        aria-label={label}
        onClick={() => {
          if (!report.isSuccess) report.reset();
          setOpen(true);
        }}
      >
        <Flag size={20} aria-hidden="true" />
        {t('community.report.action')}
      </button>
      <LazyDialog open={open} load={loadReportDialog} onClose={() => setOpen(false)}>
        {(ReportDialog) => (
          <ReportDialog
            open={open}
            title={label}
            reasons={REASONS}
            pending={report.isPending}
            error={report.error}
            reported={report.isSuccess}
            onSubmit={({ reason, details }) =>
              report.mutate({ reason, ...(details !== null && { details }) })
            }
            onClose={() => setOpen(false)}
          />
        )}
      </LazyDialog>
    </>
  );
}
