import {
  hasAllPasswordGroups,
  PASSWORD_MAX_UTF8_BYTES,
  PASSWORD_MIN_LENGTH,
  utf8ByteLength,
} from '@flow-cortex/ui-kit';
import { z } from 'zod';

const USERNAME = /^[a-z0-9_]{3,20}$/;

// Mirrors @Size(min = 8, max = 72), @MaxUtf8Bytes(72) and @StrongPassword on the server.
const password = z
  .string()
  .min(PASSWORD_MIN_LENGTH, 'auth.validation.passwordTooShort')
  .refine(
    (value) => utf8ByteLength(value) <= PASSWORD_MAX_UTF8_BYTES,
    'auth.validation.passwordTooLong',
  )
  .refine(hasAllPasswordGroups, 'auth.validation.passwordWeak');

const confirmPassword = z.string().min(1, 'auth.validation.confirmPasswordRequired');

const passwordsMatch = {
  path: ['confirmPassword'],
  message: 'auth.validation.passwordsMismatch',
};

const firstName = z
  .string()
  .trim()
  .min(1, 'auth.validation.firstNameRequired')
  .max(100, 'auth.validation.firstNameTooLong');
const lastName = z
  .string()
  .trim()
  .min(1, 'auth.validation.lastNameRequired')
  .max(100, 'auth.validation.lastNameTooLong');
// Empty means "no username"; the server refuses an empty string, so it is omitted on submit.
const username = z
  .string()
  .refine((value) => value === '' || USERNAME.test(value), 'auth.validation.usernameInvalid');

/** Mirrors the server's register constraints so a refusal shows at its field before any request. */
export const registerSchema = z
  .object({
    firstName,
    lastName,
    email: z.string().trim().email('auth.validation.emailInvalid'),
    username,
    password,
    confirmPassword,
  })
  .refine((values) => values.password === values.confirmPassword, passwordsMatch);

export type RegisterFormValues = z.infer<typeof registerSchema>;

/** The registration rules, for the password, names and username chosen once the email is proven. */
export const setPasswordSchema = z
  .object({ firstName, lastName, username, password, confirmPassword })
  .refine((values) => values.password === values.confirmPassword, passwordsMatch);

export type SetPasswordFormValues = z.infer<typeof setPasswordSchema>;

/** The registration password rules, for the new password chosen from an emailed reset link. */
export const resetPasswordSchema = z
  .object({ password, confirmPassword })
  .refine((values) => values.password === values.confirmPassword, passwordsMatch);

export type ResetPasswordFormValues = z.infer<typeof resetPasswordSchema>;

export const resendEmailSchema = z.string().trim().email('auth.validation.emailInvalid');
