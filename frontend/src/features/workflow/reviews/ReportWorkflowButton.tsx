import { ReportWorkflowRequestReason } from '@flow-cortex/api-client';
import { Flag } from '@phosphor-icons/react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../../app/LazyDialog';
import { useMyWorkflowReport, useReportWorkflow } from './useReviews';
import './reviews.css';

const loadReportDialog = () =>
  import('./ReportDialog').then((module) => ({
    default: module.ReportDialog<ReportWorkflowRequestReason>,
  }));

const REASONS = Object.values(ReportWorkflowRequestReason);

interface ReportWorkflowButtonProps {
  readonly workflowId: string;
  /** The workflow name, so one card's button is told from the next. */
  readonly name: string;
}

/** Reports a workflow to the platform's staff; a member who already did sees that instead of the form. */
export function ReportWorkflowButton({ workflowId, name }: Readonly<ReportWorkflowButtonProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  // Asked when the dialog opens, not once per card of a list.
  const mine = useMyWorkflowReport(workflowId, open);
  const report = useReportWorkflow(workflowId);
  const label = t('reviews.report.workflow', { name });

  return (
    <>
      <button
        type="button"
        className="report-button"
        aria-label={label}
        title={label}
        onClick={() => {
          report.reset();
          setOpen(true);
        }}
      >
        <Flag size={18} aria-hidden="true" />
      </button>
      <LazyDialog open={open} load={loadReportDialog} onClose={() => setOpen(false)}>
        {(ReportDialog) => (
          <ReportDialog
            open={open}
            title={label}
            reasons={REASONS}
            pending={report.isPending}
            error={report.error}
            reported={mine.data?.reported ?? false}
            // A failed lookup still shows the form: a repeated report is harmless on the server.
            checking={mine.isLoading}
            onSubmit={(body) => report.mutate(body)}
            onClose={() => setOpen(false)}
          />
        )}
      </LazyDialog>
    </>
  );
}
