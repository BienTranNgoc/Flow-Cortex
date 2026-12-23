import { containsWording } from './containsWording';

describe('containsWording', () => {
  it.each([
    ['Cả nhà ơi, xem này', 'cả nhà ơi', 'another letter case'],
    ['xem này, CẢ NHÀ ƠI!', 'cả nhà ơi', 'upper case next to punctuation'],
    ['cả nhà ơi', 'cả nhà ơi', 'the whole line'],
    ['Cả nhà ơi'.normalize('NFD'), 'cả nhà ơi', 'a decomposed line'],
    ['Cả nhà ơi', 'cả nhà ơi'.normalize('NFD'), 'a decomposed wording'],
    ['cả  nhà\nơi', 'cả nhà ơi', 'other spacing'],
    ['bán an toàn', 'an', 'a whole word after one that only contains it'],
    ['thật (nhé) nha', '(nhé)', 'characters that mean something in a pattern'],
  ])('finds in %j the wording %j: %s', (line, wording) => {
    expect(containsWording(line, wording)).toBe(true);
  });

  it.each([
    ['tôi bán hàng', 'an', 'inside a word'],
    ['đi ăn', 'đ', 'before a letter'],
    ['cả nhà ơi', 'ca nha oi', 'other tone marks'],
    ['cả nhà mình ơi', 'cả nhà ơi', 'a word in between'],
    ['', 'cả nhà ơi', 'an emptied line'],
    ['cả nhà ơi', ' ', 'an empty wording'],
  ])('does not find in %j the wording %j: %s', (line, wording) => {
    expect(containsWording(line, wording)).toBe(false);
  });
});
