/**
 * Pictures of the photos attached on a card since the page loaded; there is no preview endpoint.
 * shortcut: the object URLs live until the page is closed, replace with a preview endpoint.
 */
const previews = new Map<string, string>();

export function rememberPreview(uploadId: string, file: Blob): void {
  if (typeof URL.createObjectURL === 'function') previews.set(uploadId, URL.createObjectURL(file));
}

export const previewOf = (uploadId: string): string | undefined => previews.get(uploadId);
