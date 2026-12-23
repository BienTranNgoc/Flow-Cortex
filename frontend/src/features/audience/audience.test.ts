import type { ViewerResponse } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import {
  headcountLabel,
  headcounts,
  sameLines,
  scriptLimit,
  summary,
  toVerdicts,
  viewerName,
  type Verdict,
} from './audience';

const en = i18n.getFixedT('en');
const KEYS = ['fast_scroller', 'story_follower', 'detail_seeker', 'ad_skipper', 'half_listener'];
// Indexes that differ from the positions, since the two must not be mixed up.
const SEGMENTS = [10, 11, 12, 13, 14].map((index) => ({ index }));

/** One entry a viewer, in the fixed order, each leaving at the given segment index. */
function answer(...leavesAt: (number | null)[]): ViewerResponse[] {
  return leavesAt.map((at, position) => ({
    viewer: KEYS[position] as ViewerResponse['viewer'],
    leavesAt: at,
    reason: null,
  }));
}

function verdicts(...leavesAt: (number | null)[]) {
  const read = toVerdicts(answer(...leavesAt), SEGMENTS);
  if (!read) throw new Error('The answer was refused');
  return read;
}

/** The points as they are shown. */
function shown(read: readonly Verdict[]) {
  return headcounts(read).map((point) => ({
    label: headcountLabel(point, en),
    count: point.count,
  }));
}

describe('toVerdicts', () => {
  it('puts the earliest first, those who stay last and ties in the fixed order', () => {
    const read = verdicts(null, 14, 11, null, 11);

    expect(read.map(({ key, position }) => [viewerName(key, en), position])).toEqual([
      ['Detail seeker', 1],
      ['Half listener', 1],
      ['Story follower', 4],
      ['Fast scroller', null],
      ['Ad skipper', null],
    ]);
  });

  it('refuses an answer with a viewer missing or a line that is not there', () => {
    expect(toVerdicts(answer(null, 11, 11, null), SEGMENTS)).toBeNull();
    expect(toVerdicts(answer(null, 11, 11, null, 31), SEGMENTS)).toBeNull();
  });
});

describe('headcounts', () => {
  it('counts down after each line where someone leaves', () => {
    expect(shown(verdicts(11, 14, 14, null, null))).toEqual([
      { label: 'Start', count: 5 },
      { label: 'After line 2', count: 4 },
      { label: 'After line 5', count: 2 },
      { label: 'End', count: 2 },
    ]);
  });

  it('has no end once nobody is left, and only start and end when all stay', () => {
    expect(shown(verdicts(10, 10, 10, 10, 10))).toEqual([
      { label: 'Start', count: 5 },
      { label: 'After line 1', count: 0 },
    ]);
    expect(shown(verdicts(null, null, null, null, null))).toEqual([
      { label: 'Start', count: 5 },
      { label: 'End', count: 5 },
    ]);
  });
});

describe('summary', () => {
  it.each<[(number | null)[], string]>([
    [[11, 14, 14, null, null], '2 of 5 watch to the end.'],
    [[10, 11, 12, 13, 14], '0 of 5 watch to the end.'],
    [[10, 10, 10, 10, 10], 'All five leave at line 1.'],
    [[null, null, null, null, null], 'All five watch to the end.'],
  ])('says for %j: %s', (leavesAt, said) => {
    expect(summary(verdicts(...leavesAt), en)).toBe(said);
  });
});

describe('sameLines', () => {
  it('is false as soon as one line differs', () => {
    expect(sameLines(['a', 'b'], ['a', 'b'])).toBe(true);
    expect(sameLines(['a', 'b'], ['a', 'b '])).toBe(false);
    expect(sameLines(['a', 'b'], ['a'])).toBe(false);
  });
});

describe('scriptLimit', () => {
  it('allows 300 lines and 20,000 characters, and needs some text', () => {
    expect(scriptLimit(Array<string>(300).fill('a'))).toBeNull();
    expect(scriptLimit(Array<string>(301).fill('a'))).toBe('too-long');
    expect(scriptLimit(['a'.repeat(20_000)])).toBeNull();
    expect(scriptLimit(['a'.repeat(20_000), 'b'])).toBe('too-long');
    expect(scriptLimit(['', '  '])).toBe('empty');
    expect(scriptLimit(['', 'a'])).toBeNull();
  });
});
