/** The account id (JWT `sub`) a token belongs to; null without a token or when it cannot be read. */
export function accountIdOf(token: string | null): string | null {
  if (token === null) return null;
  try {
    const payload = token.split('.')[1] ?? '';
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
    const sub: unknown = (JSON.parse(json) as { sub?: unknown }).sub;
    return typeof sub === 'string' ? sub : null;
  } catch {
    return null;
  }
}
