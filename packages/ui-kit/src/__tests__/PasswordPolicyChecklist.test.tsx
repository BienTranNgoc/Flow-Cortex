import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { evaluatePasswordPolicy, hasAllPasswordGroups } from '../passwordPolicy';
import { PasswordPolicyChecklist } from '../PasswordPolicyChecklist';

const LABELS = {
  heading: 'Password requirements',
  minLength: 'At least 8 characters, max 72 UTF-8 bytes',
  uppercase: 'One uppercase letter (A–Z)',
  lowercase: 'One lowercase letter (a–z)',
  digit: 'One number (0–9)',
  special: 'One special character (!@#$…)',
  statusIdle: 'Not yet met',
  statusMet: 'Met',
  statusInvalid: 'Missing requirement',
};

describe('evaluatePasswordPolicy', () => {
  it('accepts strong passwords with Unicode punctuation/symbols and spaces', () => {
    for (const strong of [
      'Abcdef1!',
      'Abcdef1ế!',
      'Pass phrase 1!',
      'Abcdef1₫',
      'Abcdef1_',
      'VietNam2026#ế',
    ]) {
      expect(evaluatePasswordPolicy(strong).isValid).toBe(true);
    }
    expect(hasAllPasswordGroups('Ab1!')).toBe(true);
  });

  it('rejects missing groups, whitespace as special, and NFC/NFD Vietnamese letters as special', () => {
    expect(evaluatePasswordPolicy('abcd1234!').hasUppercase).toBe(false);
    expect(evaluatePasswordPolicy('ABCD1234!').hasLowercase).toBe(false);
    expect(evaluatePasswordPolicy('Abcdefgh!').hasDigit).toBe(false);
    expect(evaluatePasswordPolicy('Abcd1234').hasSpecial).toBe(false);
    expect(evaluatePasswordPolicy('Abcdef1 ').hasSpecial).toBe(false);
    expect(evaluatePasswordPolicy('Abcdef1ế').hasSpecial).toBe(false);
    expect(evaluatePasswordPolicy('Abcdef1ế'.normalize('NFD')).hasSpecial).toBe(false);
    expect(evaluatePasswordPolicy('12345678').isValid).toBe(false);
    expect(evaluatePasswordPolicy('password123').isValid).toBe(false);
  });

  it('enforces min 8 characters and max 72 UTF-8 bytes independently', () => {
    // 4 ASCII bytes + 22 * 3 UTF-8 bytes + 2 ASCII bytes = 72 bytes, 28 chars.
    expect(evaluatePasswordPolicy(`Ab1!${'ế'.repeat(22)}xy`).isValid).toBe(true);
    // 4 ASCII bytes + 23 * 3 UTF-8 bytes = 73 bytes, 27 chars.
    const over = evaluatePasswordPolicy(`Ab1!${'ế'.repeat(23)}`);
    expect(over.minLength).toBe(true);
    expect(over.maxBytes).toBe(false);
    expect(over.isValid).toBe(false);
    // 7 chars, 9 UTF-8 bytes: under 8 characters even though >= 8 bytes.
    const tooShort = evaluatePasswordPolicy('Ab1!xxế');
    expect(tooShort.minLength).toBe(false);
    expect(tooShort.maxBytes).toBe(true);
    expect(tooShort.isValid).toBe(false);
  });
});

describe('PasswordPolicyChecklist', () => {
  it('announces neutral, met, and invalid states to screen readers without live announcements', () => {
    const { rerender } = render(<PasswordPolicyChecklist password="" labels={LABELS} />);
    const list = screen.getByRole('list', { name: LABELS.heading });
    expect(list).not.toHaveAttribute('aria-live');
    const items = list.querySelectorAll('li');
    expect(items).toHaveLength(5);
    items.forEach((item) => {
      expect(item).toHaveAttribute('data-state', 'idle');
      expect(item).toHaveTextContent(LABELS.statusIdle);
    });

    rerender(<PasswordPolicyChecklist password="Abcdef12!" labels={LABELS} />);
    list.querySelectorAll('li').forEach((item) => {
      expect(item).toHaveAttribute('data-state', 'met');
      expect(item).toHaveTextContent(LABELS.statusMet);
    });
  });

  it('marks missing criteria invalid with screen-reader text when showErrors is true and flags overlong UTF-8 passwords', () => {
    const { rerender } = render(
      <PasswordPolicyChecklist password="Abcdef1ế" showErrors labels={LABELS} />,
    );
    const list = screen.getByRole('list', { name: LABELS.heading });
    expect(list.querySelector('[data-criterion="length"]')).toHaveAttribute('data-state', 'met');
    expect(list.querySelector('[data-criterion="special"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    expect(list.querySelector('[data-criterion="special"]')).toHaveTextContent(
      LABELS.statusInvalid,
    );

    rerender(<PasswordPolicyChecklist password={`Ab1!${'ế'.repeat(23)}`} labels={LABELS} />);
    expect(list.querySelector('[data-criterion="length"]')).toHaveAttribute(
      'data-state',
      'invalid',
    );
    expect(list.querySelector('[data-criterion="length"]')).toHaveTextContent(LABELS.statusInvalid);
  });
});
