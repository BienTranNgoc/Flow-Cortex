const MB = 1024 * 1024;
const IMAGE = { kind: 'image', max: 10 * MB } as const;
const VIDEO = { kind: 'video', max: 500 * MB } as const;
const AUDIO = { kind: 'audio', max: 100 * MB } as const;
const DOCUMENT = { kind: 'document', max: 20 * MB } as const;

/** What the server takes into the library, by extension. Keep in step with `UploadPurposePolicy`. */
export const UPLOAD_LIMITS = {
  jpg: IMAGE,
  jpeg: IMAGE,
  png: IMAGE,
  webp: IMAGE,
  mp4: VIDEO,
  mov: VIDEO,
  mp3: AUDIO,
  wav: AUDIO,
  m4a: AUDIO,
  pdf: DOCUMENT,
  docx: DOCUMENT,
  pptx: DOCUMENT,
} as const;

export type UploadKind = (typeof UPLOAD_LIMITS)[keyof typeof UPLOAD_LIMITS]['kind'];

export type FileProblem =
  | { reason: 'type' }
  | { reason: 'empty' }
  | { reason: 'size'; kind: UploadKind; max: number }
  | { reason: 'space'; left: number };

function limitOf(name: string) {
  const extension = name.slice(name.lastIndexOf('.') + 1).toLowerCase();
  if (!name.includes('.') || !Object.hasOwn(UPLOAD_LIMITS, extension)) return undefined;
  return UPLOAD_LIMITS[extension as keyof typeof UPLOAD_LIMITS];
}

function problemOf(
  file: { name: string; size: number },
  room: number | undefined,
): FileProblem | null {
  const limit = limitOf(file.name);
  if (!limit) return { reason: 'type' };
  if (file.size === 0) return { reason: 'empty' };
  if (file.size > limit.max) return { reason: 'size', kind: limit.kind, max: limit.max };
  if (room !== undefined && file.size > room) return { reason: 'space', left: Math.max(0, room) };
  return null;
}

/**
 * Why each chosen file cannot be sent, in order: an accepted file takes its size from `room`, the
 * upload storage still free. `room` is undefined while the usage is unknown.
 */
export function reviewSelection<T extends { name: string; size: number }>(
  files: readonly T[],
  room: number | undefined,
): Array<{ file: T; problem: FileProblem | null }> {
  let left = room;
  return files.map((file) => {
    const problem = problemOf(file, left);
    if (!problem && left !== undefined) left -= file.size;
    return { file, problem };
  });
}
