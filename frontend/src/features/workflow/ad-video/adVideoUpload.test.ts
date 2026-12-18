import { describe, expect, it } from 'vitest';
import { classifyPickedImages, MAX_IMAGES } from './adVideoUpload';

function makeFile(name: string, size = 1024, lastModified = 1000): File {
  const file = new File(['x'], name, { type: 'image/jpeg', lastModified });
  Object.defineProperty(file, 'size', { value: size });
  return file;
}

describe('classifyPickedImages', () => {
  it('keeps up to MAX_IMAGES valid unique images and reports each skipped file with reason', () => {
    const existing = [makeFile('shoe-1.jpg', 2048, 1)];
    const incoming = [
      makeFile('shoe-1.jpg', 2048, 1), // duplicate
      makeFile('bad.gif', 1024, 2), // invalid_type
      makeFile('empty.png', 0, 3), // empty_file
      makeFile('huge.webp', 11 * 1024 * 1024, 4), // too_large
      makeFile('shoe-2.png', 2048, 5), // accepted (2nd)
      makeFile('shoe-3.webp', 2048, 6), // accepted (3rd)
      makeFile('shoe-4.jpg', 2048, 7), // limit_exceeded
    ];

    const result = classifyPickedImages(existing, incoming, MAX_IMAGES);

    expect(result.accepted.map((f) => f.name)).toEqual(['shoe-1.jpg', 'shoe-2.png', 'shoe-3.webp']);
    expect(result.addedCount).toBe(2);
    expect(result.maxImages).toBe(3);
    expect(result.rejected).toEqual([
      { fileName: 'shoe-1.jpg', reason: 'duplicate' },
      { fileName: 'bad.gif', reason: 'invalid_type' },
      { fileName: 'empty.png', reason: 'empty_file' },
      { fileName: 'huge.webp', reason: 'too_large', maxMb: 10 },
      { fileName: 'shoe-4.jpg', reason: 'limit_exceeded' },
    ]);
  });

  it('supports single-image classification for AssetPickerField (maxImages = 1)', () => {
    const incoming = [
      makeFile('doc.pdf', 1024, 1),
      makeFile('mc-1.jpg', 2048, 2),
      makeFile('mc-2.png', 2048, 3),
    ];

    const result = classifyPickedImages([], incoming, 1);

    expect(result.accepted.map((f) => f.name)).toEqual(['mc-1.jpg']);
    expect(result.addedCount).toBe(1);
    expect(result.rejected).toEqual([
      { fileName: 'doc.pdf', reason: 'invalid_type' },
      { fileName: 'mc-2.png', reason: 'limit_exceeded' },
    ]);
  });
});
