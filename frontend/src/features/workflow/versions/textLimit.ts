/** The server limit of a changelog, a hotfix note and a pin reason. */
export const TEXT_LIMIT = 200;

export function overLimit(value: string): boolean {
  return value.length > TEXT_LIMIT;
}
