import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  authHeaders,
  dismissCommunityReports,
  hideCommunityContent,
  listCommunityReports,
  restoreCommunityContent,
  unwrap,
  type CommunityReportRow,
} from '@flow-cortex/api-client';
import { can, type Caller } from '../../app/permissions';

const PAGE_SIZE = 20;
const LIST_KEY = ['admin', 'community-reports'] as const;

export const REPORT_FILTERS = ['open', 'handled'] as const;
export type ReportFilter = (typeof REPORT_FILTERS)[number];
export type ReportAction = 'hide' | 'restore' | 'dismiss';

const ACTION_CALLS = {
  hide: hideCommunityContent,
  restore: restoreCommunityContent,
  dismiss: dismissCommunityReports,
};

/** What applies to the row and the caller's keys open; the API checks the same keys. */
export function rowActions(
  row: Pick<CommunityReportRow, 'hidden' | 'openReports'>,
  me: Caller | undefined,
): ReportAction[] {
  const mayClose = can(me, 'moderation.report.resolve');
  const mayHide = mayClose && can(me, 'moderation.content.hide');
  const actions: ReportAction[] = [];
  if (mayHide) actions.push(row.hidden ? 'restore' : 'hide');
  if (mayClose && row.openReports > 0) actions.push('dismiss');
  return actions;
}

/** One page of reported posts and replies, last reported first. */
export function useCommunityReports(status: ReportFilter, page: number) {
  return useQuery({
    queryKey: [...LIST_KEY, status, page],
    queryFn: () => unwrap(listCommunityReports({ page, size: PAGE_SIZE, status }, authHeaders())),
    placeholderData: keepPreviousData,
  });
}

export function useReportAction() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ row, action }: { row: CommunityReportRow; action: ReportAction }) => {
      await unwrap(ACTION_CALLS[action](row.kind, row.id, authHeaders()));
    },
    // Also after a failure: a 404 means the content is gone, and the list then shows that.
    onSettled: () => queryClient.invalidateQueries({ queryKey: LIST_KEY }),
  });
}
