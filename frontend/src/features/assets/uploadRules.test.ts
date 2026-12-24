import { reviewSelection, UPLOAD_LIMITS } from './uploadRules';

const MB = 1024 * 1024;
const file = (name: string, size: number) => ({ name, size });
const problemOf = (name: string, size: number, room?: number) =>
  reviewSelection([file(name, size)], room)[0]?.problem;

describe('reviewSelection', () => {
  it.each([
    ['a.jpg', 10],
    ['a.JPEG', 10],
    ['a.png', 10],
    ['a.webp', 10],
    ['a.mp4', 500],
    ['a.mov', 500],
    ['a.mp3', 100],
    ['a.wav', 100],
    ['a.m4a', 100],
    ['a.pdf', 20],
    ['a.docx', 20],
    ['a.pptx', 20],
  ])('accepts %s up to %i MB and refuses one byte more', (name, megabytes) => {
    expect(problemOf(name, megabytes * MB)).toBeNull();
    expect(problemOf(name, megabytes * MB + 1)).toMatchObject({
      reason: 'size',
      max: megabytes * MB,
    });
  });

  it('refuses another type, a name without extension and an empty file', () => {
    for (const name of ['trang.html', 'bang-gia.xlsx', 'clip.webm', 'pdf']) {
      expect(problemOf(name, 10)).toEqual({ reason: 'type' });
    }
    expect(problemOf('a.pdf', 0)).toEqual({ reason: 'empty' });
    expect(Object.keys(UPLOAD_LIMITS)).toHaveLength(12);
  });

  it('counts the earlier accepted files of the same selection against the room left', () => {
    const rows = reviewSelection(
      [file('a.mp4', 60 * MB), file('b.html', 50 * MB), file('c.mp4', 60 * MB), file('d.jpg', MB)],
      100 * MB,
    );

    expect(rows.map((row) => row.problem)).toEqual([
      null,
      { reason: 'type' },
      { reason: 'space', left: 40 * MB },
      null,
    ]);
  });

  it('leaves the storage check to the server while the usage is unknown', () => {
    expect(problemOf('a.mp4', 400 * MB, undefined)).toBeNull();
    expect(problemOf('a.mp4', 400 * MB, -5)).toEqual({ reason: 'space', left: 0 });
  });
});
