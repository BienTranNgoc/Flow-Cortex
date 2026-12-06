import { TAG_MAX, TITLE_MAX } from './assetsApi';

/** Why a title is refused, or null when it is fine (1-200 characters after trimming). */
export function titleProblem(raw: string): 'empty' | 'tooLong' | null {
  const title = raw.trim();
  if (title.length === 0) return 'empty';
  return title.length > TITLE_MAX ? 'tooLong' : null;
}

/** Why one tag is refused (1-40 characters after trimming), or null. */
export function tagProblem(raw: string): 'empty' | 'tooLong' | null {
  const tag = raw.trim();
  if (tag.length === 0) return 'empty';
  return tag.length > TAG_MAX ? 'tooLong' : null;
}

/** Adds a tag to a list: trimmed, and dropped when another tag has the same case-folded key. */
export function addTag(tags: readonly string[], raw: string): string[] {
  const tag = raw.trim();
  const key = tag.toLocaleLowerCase();
  if (tags.some((existing) => existing.toLocaleLowerCase() === key)) return [...tags];
  return [...tags, tag];
}

/** Removes duplicates by case-folded key, keeping the first spelling. */
export function dedupeTags(tags: readonly string[]): string[] {
  return tags.reduce<string[]>((kept, tag) => addTag(kept, tag), []);
}
