import type { ContentDocumentSummary } from '@flow-cortex/api-client';

export type DocumentSyncStatus = 'unpublished' | 'draftAhead' | 'synced';

export function documentStatus(
  document: Pick<ContentDocumentSummary, 'draftVersion' | 'publishedVersion'>,
): { key: DocumentSyncStatus; tone: 'muted' | 'warning' | 'success' } {
  if (document.publishedVersion === 0) return { key: 'unpublished', tone: 'muted' };
  if (document.draftVersion > document.publishedVersion) {
    return { key: 'draftAhead', tone: 'warning' };
  }
  return { key: 'synced', tone: 'success' };
}
