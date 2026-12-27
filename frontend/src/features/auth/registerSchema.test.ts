import { registerSchema, resetPasswordSchema, setPasswordSchema } from './registerSchema';

function form(password: string) {
  return {
    firstName: 'New',
    lastName: 'Person',
    email: 'new@example.com',
    username: '',
    password,
    confirmPassword: password,
  };
}

describe('registerSchema', () => {
  it('accepts a strong password of exactly 72 UTF-8 bytes', () => {
    // 4 ASCII bytes + 22 * 3 UTF-8 bytes + 2 ASCII bytes = 72 bytes.
    expect(registerSchema.safeParse(form(`Ab1!${'ế'.repeat(22)}xy`)).success).toBe(true);
  });

  it('rejects a password over 72 UTF-8 bytes even when it is under 72 characters', () => {
    const result = registerSchema.safeParse(form(`Ab1!${'ế'.repeat(23)}`));

    expect(result.success).toBe(false);
    expect(result.error?.issues.map((issue) => issue.path.join('.'))).toContain('password');
    expect(result.error?.issues.map((issue) => issue.message)).toContain(
      'auth.validation.passwordTooLong',
    );
  });

  it('rejects a 7-character password even when its UTF-8 encoding is at least 8 bytes', () => {
    const result = registerSchema.safeParse(form('Ab1!xxế'));

    expect(result.success).toBe(false);
    expect(result.error?.issues.map((issue) => issue.message)).toContain(
      'auth.validation.passwordTooShort',
    );
  });

  it.each([
    'abcd1234!',
    'ABCD1234!',
    'Abcdefgh!',
    'Abcd1234',
    'Abcdef1 ',
    'Abcdef1ế',
    'Abcdef1ế'.normalize('NFD'),
    '12345678',
    'password123',
  ])('rejects weak password %s across register, set-password and reset-password schemas', (weak) => {
    const reg = registerSchema.safeParse(form(weak));
    const set = setPasswordSchema.safeParse({
      firstName: 'New',
      lastName: 'Person',
      username: '',
      password: weak,
      confirmPassword: weak,
    });
    const reset = resetPasswordSchema.safeParse({ password: weak, confirmPassword: weak });

    for (const result of [reg, set, reset]) {
      expect(result.success).toBe(false);
      expect(result.error?.issues.map((issue) => issue.message)).toContain(
        'auth.validation.passwordWeak',
      );
    }
  });

  it('accepts strong passwords with Vietnamese letters plus a symbol and passphrases with spaces', () => {
    expect(registerSchema.safeParse(form('Abcdef1ế!')).success).toBe(true);
    expect(registerSchema.safeParse(form('Pass phrase 1!')).success).toBe(true);
  });
});
