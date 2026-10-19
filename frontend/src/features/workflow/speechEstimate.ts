/**
 * How long the Vietnamese voice-over of a script will run, estimated before any audio exists.
 * The constants are a least-squares fit over scripts measured with Edge vi-VN-NamMinhNeural at
 * +0%; another voice or speaking rate reads differently.
 */
const SECONDS_PER_SYLLABLE = 0.218;
const SECONDS_PER_BREAK = 0.712;
const BASE_SECONDS = 0.256;

/** Up to this long the speech fits the video as is; longer speech slows the video down. */
const FITS_SECONDS = 10;
/** Speech longer than this fails the run. */
const LIMIT_SECONDS = 15;
/** The worst measured under-estimate, so a script near the limit is warned about early. */
const UNDER_ESTIMATE_MARGIN_SECONDS = 1.2;

const VOWELS = new Set('aăâeêioôơuưy');
const SUFFIX_SYLLABLES: Readonly<Record<string, number>> = {
  đ: 1,
  '₫': 1,
  vnd: 1,
  vnđ: 1,
  k: 1,
  tr: 1,
  '%': 2,
};
const NUMBER = /(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d+))?(đ|₫|vnđ|vnd|k|tr|%)?/iu;
const BREAK = /[.!?,;:](?=\s|$)/gu;

function isVowel(ch: string): boolean {
  const base = ch.normalize('NFD').charAt(0).toLowerCase().replace('đ', 'd');
  return VOWELS.has(base);
}

function vowelGroups(text: string): number {
  let count = 0;
  let previous = false;
  for (const ch of text) {
    const vowel = isVowel(ch);
    if (vowel && !previous) count += 1;
    previous = vowel;
  }
  return count;
}

/** Syllables of one three-digit group read out: "trăm", "mươi"/"mười", "linh". */
function threeDigits(hundreds: number, tens: number, units: number, leading: boolean): number {
  const readsHundreds = hundreds > 0 || !leading;
  let count = readsHundreds ? 2 : 0;
  if (tens === 0) {
    if (units && readsHundreds) count += 2;
    else if (units) count += 1;
  } else if (tens === 1) {
    count += 1 + (units ? 1 : 0);
  } else {
    count += 2 + (units ? 1 : 0);
  }
  return count;
}

/** Syllables of a whole number read out in Vietnamese, with "nghìn", "triệu", "tỷ" between groups. */
function integerSyllables(digits: string): number {
  const significant = digits.replace(/^0+/, '');
  if (significant === '') return 1;
  const groups: string[] = [];
  for (let end = significant.length; end > 0; end -= 3) {
    groups.unshift(significant.slice(Math.max(0, end - 3), end));
  }
  let count = 0;
  groups.forEach((group, index) => {
    if (Number(group) === 0) return;
    const [hundreds, tens, units] = group.padStart(3, '0').split('').map(Number);
    count += threeDigits(hundreds ?? 0, tens ?? 0, units ?? 0, index === 0);
    if (index < groups.length - 1) count += 1;
  });
  return count;
}

/** Syllables the voice speaks, with numbers, prices and percentages read out in full. */
export function spokenSyllables(text: string): number {
  let total = 0;
  for (const token of text.split(/\s+/u).filter(Boolean)) {
    let rest = token;
    let match = NUMBER.exec(rest);
    while (match) {
      const [whole, integerDigits = '', decimals, suffix] = match;
      total += vowelGroups(rest.slice(0, match.index));
      total += integerSyllables(integerDigits.replaceAll('.', ''));
      if (decimals) total += 1 + decimals.length;
      if (suffix) total += SUFFIX_SYLLABLES[suffix.toLowerCase()] ?? 0;
      rest = rest.slice(match.index + whole.length);
      match = NUMBER.exec(rest);
    }
    total += vowelGroups(rest);
  }
  return total;
}

/** Pauses the voice takes: a punctuation mark followed by a space or the end of the text. */
export function breaks(text: string): number {
  return text.match(BREAK)?.length ?? 0;
}

export function estimateSeconds(text: string): number {
  return (
    SECONDS_PER_SYLLABLE * spokenSyllables(text) + SECONDS_PER_BREAK * breaks(text) + BASE_SECONDS
  );
}

export type ReadingKind = 'fits' | 'slower' | 'tooLong';

export interface ReadingVerdict {
  seconds: number;
  kind: ReadingKind;
}

/**
 * What the reviewer is told about a script: it fits the video, slows the video down, or may
 * pass the limit and fail the run. Nothing for an empty script.
 */
export function readingVerdict(text: string): ReadingVerdict | undefined {
  if (text.trim() === '') return undefined;
  const seconds = estimateSeconds(text);
  if (seconds + UNDER_ESTIMATE_MARGIN_SECONDS > LIMIT_SECONDS) return { seconds, kind: 'tooLong' };
  if (seconds > FITS_SECONDS) return { seconds, kind: 'slower' };
  return { seconds, kind: 'fits' };
}
