import { createHash, webcrypto } from 'node:crypto';
import { checkFile, MAX_HASH_BYTES, type CheckableFile } from './checkFile';

const CONTENT = new TextEncoder().encode('the original export');
const ORIGINAL = {
  sha256: createHash('sha256').update(CONTENT).digest('hex'),
  bytes: CONTENT.byteLength,
};

function video(content: Uint8Array, overrides: Partial<CheckableFile> = {}) {
  const arrayBuffer = vi.fn(async () => content.slice().buffer as ArrayBuffer);
  return {
    name: 'dubbed.mp4',
    type: 'video/mp4',
    size: content.byteLength,
    arrayBuffer,
    ...overrides,
  };
}

describe('checkFile', () => {
  beforeEach(() => {
    vi.stubGlobal('isSecureContext', true);
    vi.stubGlobal('crypto', webcrypto);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('matches the original export under any file name', async () => {
    expect(await checkFile(video(CONTENT, { name: 'ban-cuoi.mp4' }), ORIGINAL)).toEqual({
      outcome: 'match',
    });
  });

  it('accepts an .mp4 the device gives no type for', async () => {
    expect(await checkFile(video(CONTENT, { type: '' }), ORIGINAL)).toEqual({ outcome: 'match' });
  });

  it('answers a different size without reading the file, however large it is', async () => {
    const file = video(CONTENT, { size: MAX_HASH_BYTES + 1 });

    expect(await checkFile(file, ORIGINAL)).toEqual({ outcome: 'no-match' });
    expect(file.arrayBuffer).not.toHaveBeenCalled();
  });

  it('does not match the same size with other content', async () => {
    const other = CONTENT.slice();
    other[0] = 0;

    expect(await checkFile(video(other), ORIGINAL)).toEqual({ outcome: 'no-match' });
  });

  it.each([
    ['is not secure', () => vi.stubGlobal('isSecureContext', false)],
    ['offers no hashing', () => vi.stubGlobal('crypto', {})],
  ])('gives no result, not even for another size, on a page that %s', async (_, arrange) => {
    arrange();
    const file = video(CONTENT, { size: 1 });

    expect(await checkFile(file, ORIGINAL)).toEqual({ outcome: 'not-checked', reason: 'insecure' });
    expect(file.arrayBuffer).not.toHaveBeenCalled();
  });

  it('does not read a file over 200 MB, and reads one of exactly 200 MB', async () => {
    const over = video(CONTENT, { size: MAX_HASH_BYTES + 1 });
    const exact = video(CONTENT, { size: MAX_HASH_BYTES });

    expect(await checkFile(over, { ...ORIGINAL, bytes: over.size })).toEqual({
      outcome: 'not-checked',
      reason: 'too-large',
    });
    expect(over.arrayBuffer).not.toHaveBeenCalled();
    expect(await checkFile(exact, { ...ORIGINAL, bytes: exact.size })).toEqual({
      outcome: 'match',
    });
  });

  it('says a file that cannot be read was not checked', async () => {
    const arrayBuffer = vi.fn().mockRejectedValue(new DOMException('gone', 'NotReadableError'));

    expect(await checkFile(video(CONTENT, { arrayBuffer }), ORIGINAL)).toEqual({
      outcome: 'not-checked',
      reason: 'unreadable',
    });
  });

  it('asks for a video when a picture is chosen', async () => {
    const file = video(CONTENT, { name: 'IMG_2031.jpg', type: 'image/jpeg' });

    expect(await checkFile(file, ORIGINAL)).toEqual({ outcome: 'not-video' });
    expect(file.arrayBuffer).not.toHaveBeenCalled();
  });
});
