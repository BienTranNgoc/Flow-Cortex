import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  ApiError,
  authHeaders,
  downloadFile,
  getExportAdminWorkflowUrl,
  getReviewAdminWorkflowImportUrl,
  importAdminWorkflow,
  sessionFetch,
  unwrap,
  type ImportReviewResponse,
  type ImportWorkflowRequest,
  type ProblemDetail,
} from '@flow-cortex/api-client';

/** The largest file the import review reads. */
export const IMPORT_MAX_BYTES = 2 * 1024 * 1024;

/** The server's own sentence for a refusal, when it sent one. */
export const problemDetailOf = (error: unknown) =>
  error instanceof ApiError ? error.problem?.detail : undefined;

/** Saves one workflow's definition as a file. */
export async function downloadWorkflow(id: string): Promise<void> {
  const result = await downloadFile(getExportAdminWorkflowUrl(id), authHeaders());
  if (!result.blob) throw new ApiError(result.status, result.problem);
  const href = URL.createObjectURL(result.blob);
  const link = document.createElement('a');
  link.href = href;
  link.download = result.fileName ?? 'workflow.json';
  document.body.append(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(href);
}

async function jsonOf(response: Response): Promise<unknown> {
  try {
    return await response.json();
  } catch {
    return undefined;
  }
}

/**
 * Sends the file as it is. The generated call would parse it and write it again, which changes large
 * numbers in a step's settings without a word.
 */
async function reviewFile(text: string): Promise<ImportReviewResponse> {
  const headers = new Headers(authHeaders().headers);
  headers.set('Content-Type', 'application/json');
  const response = await sessionFetch(getReviewAdminWorkflowImportUrl(), {
    method: 'POST',
    headers,
    body: text,
  });
  const body = await jsonOf(response);
  if (!response.ok) throw new ApiError(response.status, body as ProblemDetail | undefined);
  return body as ImportReviewResponse;
}

export function useReviewImport() {
  return useMutation({ mutationFn: reviewFile });
}

/** Creates the reviewed file's workflow as a draft of the admin. */
export function useImportWorkflow() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: ImportWorkflowRequest) => unwrap(importAdminWorkflow(body, authHeaders())),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['admin', 'workflows'] }),
  });
}
