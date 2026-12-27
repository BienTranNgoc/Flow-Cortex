export const PASSWORD_MIN_LENGTH = 8;
export const PASSWORD_MAX_UTF8_BYTES = 72;

const HAS_UPPERCASE = /[A-Z]/;
const HAS_LOWERCASE = /[a-z]/;
const HAS_DIGIT = /[0-9]/;
const HAS_SPECIAL = /[\p{P}\p{S}]/u;

const utf8Encoder = new TextEncoder();

export interface PasswordPolicyEvaluation {
  readonly minLength: boolean;
  readonly maxBytes: boolean;
  readonly hasUppercase: boolean;
  readonly hasLowercase: boolean;
  readonly hasDigit: boolean;
  readonly hasSpecial: boolean;
  readonly isValid: boolean;
}

export function utf8ByteLength(value: string): number {
  return utf8Encoder.encode(value).length;
}

export function hasAllPasswordGroups(value: string): boolean {
  return (
    HAS_UPPERCASE.test(value) &&
    HAS_LOWERCASE.test(value) &&
    HAS_DIGIT.test(value) &&
    HAS_SPECIAL.test(value)
  );
}

export function evaluatePasswordPolicy(value: string): PasswordPolicyEvaluation {
  const minLength = value.length >= PASSWORD_MIN_LENGTH;
  const maxBytes = utf8ByteLength(value) <= PASSWORD_MAX_UTF8_BYTES;
  const hasUppercase = HAS_UPPERCASE.test(value);
  const hasLowercase = HAS_LOWERCASE.test(value);
  const hasDigit = HAS_DIGIT.test(value);
  const hasSpecial = HAS_SPECIAL.test(value);
  return {
    minLength,
    maxBytes,
    hasUppercase,
    hasLowercase,
    hasDigit,
    hasSpecial,
    isValid: minLength && maxBytes && hasUppercase && hasLowercase && hasDigit && hasSpecial,
  };
}
