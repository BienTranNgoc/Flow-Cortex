/**
 * A run's input is shown to its member only when it is plain text such as a file name. Older runs
 * hold a JSON reference, and product-video runs hold the whole JSON form, so neither is shown.
 */
export function looksLikeJson(value: string): boolean {
  try {
    const parsed: unknown = JSON.parse(value);
    return typeof parsed === 'object' && parsed !== null;
  } catch {
    return false;
  }
}

/** The input to show for a run, or `undefined` when there is nothing readable to show. */
export function displayInput(input: string | null | undefined): string | undefined {
  return input && !looksLikeJson(input) ? input : undefined;
}
