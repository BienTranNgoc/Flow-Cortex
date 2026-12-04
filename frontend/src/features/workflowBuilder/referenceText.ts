export interface ReferenceStep {
  readonly name?: string | null | undefined;
}

// These break the head of `{step:HEAD.path[0]}`, so a name holding one cannot be referenced by name.
const UNSAFE_NAME = /[{}.[\]]/;
// The server's StepReferences.parse reads a digits-only head as a step order, so a name "1" would point at step 1.
const DIGITS_ONLY = /^\d+$/;

// The server caps a step's inputRef at 255 characters, so a longer by-name text is not accepted.
const REFERENCE_MAX_LENGTH = 255;

/**
 * The one text every control writes to read `source`: its name when that is unambiguous, else its
 * order. `steps` is the whole sequence in order, so `source` is `steps[order - 1]`.
 */
export function referenceText(order: number, steps: readonly ReferenceStep[]): string {
  const name = steps[order - 1]?.name;
  // A padded name never matches the server's exact-name head, so it falls back to the order.
  if (
    !name ||
    name.trim() === '' ||
    name !== name.trim() ||
    UNSAFE_NAME.test(name) ||
    DIGITS_ONLY.test(name)
  ) {
    return `{step:${order}}`;
  }
  const shared = steps.some((other, index) => index !== order - 1 && other.name?.trim() === name);
  const byName = `{step:${name}}`;
  return shared || byName.length > REFERENCE_MAX_LENGTH ? `{step:${order}}` : byName;
}
