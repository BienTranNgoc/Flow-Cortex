import { captionAt, captionParts } from './filmCaptions';

const numbered = (count: number) => Array.from({ length: count }, (_, i) => `w${i + 1}`).join(' ');

describe('the captions of the storyboard', () => {
  // The same lines and parts as `aStoryboardOfEightWordsACaption` in CaptionsTest.java.
  it.each([
    [numbered(8), [numbered(8)]],
    [numbered(9), ['w1 w2 w3 w4 w5', 'w6 w7 w8 w9']],
    [
      numbered(20),
      ['w1 w2 w3 w4 w5 w6 w7', 'w8 w9 w10 w11 w12 w13 w14', 'w15 w16 w17 w18 w19 w20'],
    ],
    ['– a b ... c d ! e f g h i', ['– a b ... c d ! e', 'f g h i']],
    ['...', ['...']],
  ])('splits «%s» as the finished film does', (line, parts) => {
    expect(captionParts(line).map((part) => part.text)).toEqual(parts);
  });

  it('shows the part being said, each word for an equal share of the line', () => {
    const line = numbered(9);

    expect(captionAt(line, 0)).toBe('w1 w2 w3 w4 w5');
    expect(captionAt(line, 0.55)).toBe('w1 w2 w3 w4 w5');
    expect(captionAt(line, 0.56)).toBe('w6 w7 w8 w9');
    expect(captionAt(line, 1.4)).toBe('w6 w7 w8 w9');
    expect(captionAt('', 0)).toBe('');
  });
});
