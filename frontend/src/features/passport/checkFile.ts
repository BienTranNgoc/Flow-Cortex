/** Hashing needs the whole file in memory at once, which a phone cannot hold for a large video. */
export const MAX_HASH_BYTES = 200 * 1024 * 1024;

export type FileCheckResult =
  | { outcome: 'match' }
  | { outcome: 'no-match' }
  | { outcome: 'not-video' }
  | { outcome: 'not-checked'; reason: 'insecure' | 'too-large' | 'unreadable' };

export type CheckableFile = Pick<File, 'type' | 'size' | 'arrayBuffer'>;

/** Browsers offer SHA-256 only to pages opened over HTTPS or on this computer. */
export function canCheckFiles(): boolean {
  return window.isSecureContext && Boolean(globalThis.crypto?.subtle);
}

/** What browsers report for a file they cannot name, such as an export renamed without ".mp4". */
const UNKNOWN_TYPES = ['', 'application/octet-stream', 'binary/octet-stream'];

function mayBeVideo({ type }: CheckableFile): boolean {
  return type.startsWith('video/') || UNKNOWN_TYPES.includes(type);
}

/** Compares `file` with the original export on this device; nothing about it leaves the page. */
export async function checkFile(
  file: CheckableFile,
  original: { sha256: string; bytes: number },
): Promise<FileCheckResult> {
  if (!canCheckFiles()) return { outcome: 'not-checked', reason: 'insecure' };
  if (!mayBeVideo(file)) return { outcome: 'not-video' };
  if (file.size !== original.bytes) return { outcome: 'no-match' };
  if (file.size > MAX_HASH_BYTES) return { outcome: 'not-checked', reason: 'too-large' };
  try {
    const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
    const hex = Array.from(new Uint8Array(digest), (byte) =>
      byte.toString(16).padStart(2, '0'),
    ).join('');
    return { outcome: hex === original.sha256 ? 'match' : 'no-match' };
  } catch {
    return { outcome: 'not-checked', reason: 'unreadable' };
  }
}
