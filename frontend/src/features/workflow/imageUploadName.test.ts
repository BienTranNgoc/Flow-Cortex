import { imageUploadName } from './imageUploadName';

const PNG = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 0x0d, 0x49];
const JPEG = [0xff, 0xd8, 0xff, 0xe0, 0, 0x10, 0x4a, 0x46, 0x49, 0x46, 0, 1, 1];
const WEBP = [0x52, 0x49, 0x46, 0x46, 0x24, 0, 0, 0, 0x57, 0x45, 0x42, 0x50, 0x56];

function file(name: string, bytes: number[]) {
  return new File([new Uint8Array(bytes)], name);
}

describe('imageUploadName', () => {
  it.each([
    ['WebP bytes named .png', 'cup.v2.png', WEBP, 'cup.v2.webp'],
    ['WebP bytes named .PNG', 'CUP.PNG', WEBP, 'CUP.webp'],
    ['PNG bytes named .jpeg', 'cup.jpeg', PNG, 'cup.png'],
    ['JPEG bytes named .webp', 'cup.webp', JPEG, 'cup.jpg'],
  ])('gives %s the real extension', async (_case, name, bytes, expected) => {
    expect(await imageUploadName(file(name, bytes))).toBe(expected);
  });

  it.each([
    ['a real PNG', 'cup.png', PNG],
    ['JPEG bytes named .jpeg', 'cup.jpeg', JPEG],
    ['unknown bytes', 'cup.png', [1, 2, 3]],
    ['a file that is not named as an image', 'clip.mp4', WEBP],
  ])('keeps the name of %s', async (_case, name, bytes) => {
    expect(await imageUploadName(file(name, bytes))).toBe(name);
  });

  it('keeps the name when the file cannot be read', async () => {
    const unreadable = file('cup.png', WEBP);
    vi.spyOn(unreadable, 'slice').mockImplementation(() => {
      throw new Error('gone');
    });

    expect(await imageUploadName(unreadable)).toBe('cup.png');
  });
});
