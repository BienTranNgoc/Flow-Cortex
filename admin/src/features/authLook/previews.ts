import type { LookId } from './schedule';

export type PreviewLook = 'default' | LookId;
export type PreviewSize = 'desktop' | 'phone';

export const PREVIEW_SIZES: Record<PreviewSize, { width: number; height: number }> = {
  desktop: { width: 1366, height: 768 },
  phone: { width: 375, height: 812 },
};

// Captured from the member app by previews/capture.mjs; capture them again when the art changes.
const files = import.meta.glob<string>('./previews/*.webp', {
  eager: true,
  query: '?url',
  import: 'default',
});

export function previewImage(look: PreviewLook, size: PreviewSize): string | undefined {
  return files[`./previews/${look}-${size}.webp`];
}
