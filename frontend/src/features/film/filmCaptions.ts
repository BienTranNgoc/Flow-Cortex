const MOST_WORDS = 8;

interface CaptionPart {
  readonly text: string;
  /** The share of the line's time after which this part has been said. */
  readonly end: number;
}

/** The written words of a line; a sign without a letter or digit stays with the word before it. */
function spokenWords(line: string): string[] {
  const words: string[] = [];
  let signs = '';
  for (const token of line.split(/[ \t\n\v\f\r]+/).filter(Boolean)) {
    if (/[\p{L}\p{Nd}]/u.test(token)) {
      words.push(signs + token);
      signs = '';
    } else if (words.length === 0) signs += `${token} `;
    else words.push(`${words.pop()} ${token}`);
  }
  return words.length === 0 && signs ? [signs.trim()] : words;
}

/**
 * As few parts as hold the line, of nearly equal length, every word with an equal share of the time:
 * the rule of `Captions.java`, which makes the captions of the finished film. Change both together.
 */
export function captionParts(line: string): CaptionPart[] {
  const words = spokenWords(line);
  const count = Math.ceil(words.length / MOST_WORDS);
  const parts: CaptionPart[] = [];
  let from = 0;
  for (let part = 0; part < count; part += 1) {
    const to = from + Math.floor(words.length / count) + (part < words.length % count ? 1 : 0);
    parts.push({ text: words.slice(from, to).join(' '), end: to / words.length });
    from = to;
  }
  return parts;
}

/** The part being said once `share` of the line's time has passed; the last one stays. */
export function captionAt(line: string, share: number): string {
  const parts = captionParts(line);
  return (parts.find((part) => share < part.end) ?? parts.at(-1))?.text ?? '';
}
