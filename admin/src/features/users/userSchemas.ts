import {
  hasAllPasswordGroups,
  PASSWORD_MAX_UTF8_BYTES,
  PASSWORD_MIN_LENGTH,
  utf8ByteLength,
} from '@flow-cortex/ui-kit';
import { z } from 'zod';
import { ROLE_CODE_MAX_LENGTH } from './enumLabels';

/** Any role code the server may hold, system or custom; the server decides whether the code exists. */
export const roleCodeSchema = z
  .string()
  .min(1, 'users.detail.invalidRole')
  .max(ROLE_CODE_MAX_LENGTH, 'users.detail.invalidRole');

/** Mirrors `UsersController.CreateUserRequest`. Messages are i18n keys the form translates. */
export const createUserSchema = z.object({
  email: z.string().min(1, 'users.validation.emailRequired').email('users.validation.emailInvalid'),
  password: z
    .string()
    .min(PASSWORD_MIN_LENGTH, 'users.validation.passwordMin')
    .refine(
      (value) => utf8ByteLength(value) <= PASSWORD_MAX_UTF8_BYTES,
      'users.validation.passwordMax',
    )
    .refine(hasAllPasswordGroups, 'users.validation.passwordWeak'),
  name: z.string().min(1, 'users.validation.nameRequired'),
  role: roleCodeSchema,
});

export type CreateUserFormValues = z.infer<typeof createUserSchema>;

const emailAddressSchema = z.string().email();

/**
 * Mirrors `UsersController.UpdateUserRequest` — the backend accepts a partial update. The email
 * and name inputs start empty (the server only returns masked values), and an empty one means
 * unchanged; the row sends only the fields the admin changed.
 */
export const editUserSchema = z.object({
  email: z
    .string()
    .trim()
    .refine(
      (value) => value === '' || emailAddressSchema.safeParse(value).success,
      'users.validation.emailInvalid',
    ),
  name: z.string().trim(),
  role: roleCodeSchema,
  status: z.enum(['ACTIVE', 'SUSPENDED']),
});

export type EditUserFormValues = z.infer<typeof editUserSchema>;
