/** An unsigned JWT carrying `sub`; the client only reads the payload. */
export function jwt(sub: string, issuedAt = 1): string {
  const part = (value: object) =>
    btoa(JSON.stringify(value)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${part({ alg: 'none' })}.${part({ sub, iat: issuedAt })}.sig`;
}
