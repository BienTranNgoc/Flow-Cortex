/** Whether the wording stands in the line as whole words, in any letter case. */
export function containsWording(line: string, wording: string): boolean {
  const words = wording.normalize('NFC').split(/\s+/).filter(Boolean);
  if (words.length === 0) return false;
  const pattern = words.map((word) => word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('\\s+');
  // `\b` knows only ASCII letters, so it would see a boundary inside "bán".
  const edge = '[^\\p{L}\\p{M}\\p{N}]';
  return new RegExp(`(?:^|${edge})${pattern}(?:$|${edge})`, 'iu').test(line.normalize('NFC'));
}
