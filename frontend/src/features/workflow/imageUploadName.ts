import { extensionOf, IMAGE } from './startRunSchema';

/** The first 12 bytes, one character each. */
function readHead(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () =>
      resolve(String.fromCharCode(...new Uint8Array(reader.result as ArrayBuffer)));
    reader.onerror = () => reject(reader.error ?? new Error('read failed'));
    reader.readAsArrayBuffer(file.slice(0, 12));
  });
}

function imageExtension(head: string): string | null {
  if (head.startsWith('\x89PNG\r\n\x1a\n')) return 'png';
  if (head.startsWith('\xff\xd8\xff')) return 'jpg';
  if (head.startsWith('RIFF') && head.slice(8) === 'WEBP') return 'webp';
  return null;
}

/**
 * The name to request an upload grant with. The server takes the stored type from the extension and
 * refuses a run whose image bytes differ, so an image saved under another type's extension gets its
 * real one. Any other file, or one that cannot be read, keeps its name and the server decides.
 */
export async function imageUploadName(file: File): Promise<string> {
  const named = extensionOf(file.name);
  if (!IMAGE.extensions.includes(named)) return file.name;
  const actual = await readHead(file).then(imageExtension, () => null);
  if (actual === null || actual === (named === 'jpeg' ? 'jpg' : named)) return file.name;
  return `${file.name.slice(0, -named.length)}${actual}`;
}
