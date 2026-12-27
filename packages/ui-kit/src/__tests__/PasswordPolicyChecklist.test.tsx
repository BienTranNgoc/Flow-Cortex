import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { evaluatePasswordPolicy, hasAllPasswordGroups } from '../passwordPolicy';
import {
  PasswordPolicyChecklist,
  shouldShowPasswordChecklist,
} from '../PasswordPolicyChecklist';

const LABELS = {
  heading: 'Password requirements',
  minLength: '8+ chars',
  maxBytesExceeded: '≤ 72 UTF-8 bytes',
  uppercase: 'Uppercase (A–Z)',
  lowercase: 'Lowercase (a–z)',
  digit: 'Number (0–9)',
  special: 'Special char',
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

describe('shouldShowPasswordChecklist', () => {
  it('hides when untouched or when valid and blurred, and shows on focus, partial input, or error', () => {
    expect(shouldShowPasswordChecklist({ focused: false, password: '', showErrors: false })).toBe(
      false,
    );
    expect(shouldShowPasswordChecklist({ focused: true, password: '', showErrors: false })).toBe(
      true,
    );
    expect(
      shouldShowPasswordChecklist({ focused: false, password: 'weak', showErrors: false }),
    ).toBe(true);
    expect(
      shouldShowPasswordChecklist({ focused: true, password: 'Abcdef1!', showErrors: false }),
    ).toBe(true);
    expect(
      shouldShowPasswordChecklist({ focused: false, password: 'Abcdef1!', showErrors: false }),
    ).toBe(false);
    expect(shouldShowPasswordChecklist({ focused: false, password: '', showErrors: true })).toBe(
      true,
    );
  });
});

describe('PasswordPolicyChecklist', () => {
  it('renders nothing when visible is false', () => {
    const { container } = render(
      <PasswordPolicyChecklist password="" visible={false} labels={LABELS} />,
    );
    expect(container).toBeEmptyDOMElement();
  });

  it('announces neutral, met, and invalid states to screen readers with a 5-step progress counter', () => {
    const { rerender } = render(<PasswordPolicyChecklist password="" labels={LABELS} />);
    const list = screen.getByRole('list', { name: LABELS.heading });
    expect(list).not.toHaveAttribute('aria-live');
    expect(screen.getByText('0/5')).toBeInTheDocument();
    const items = list.querySelectorAll('li');
    expect(items).toHaveLength(5);
    items.forEach((item) => {
      expect(item).toHaveAttribute('data-state', 'idle');
      expect(item).toHaveTextContent(LABELS.statusIdle);
    });

    rerender(<PasswordPolicyChecklist password="Abcdef12!" labels={LABELS} />);
    expect(screen.getByText('5/5')).toBeInTheDocument();
    list.querySelectorAll('li').forEach((item) => {
      expect(item).toHaveAttribute('data-state', 'met');
      expect(item).toHaveTextContent(LABELS.statusMet);
    });
  });

  it('marks missing criteria invalid with screen-reader text when showErrors is true and swaps length pill on >72 UTF-8 bytes', () => {
    const { rerender } = render(
      <PasswordPolicyChecklist password="Abcdef1ế" showErrors labels={LABELS} />,
    );
    const list = screen.getByRole('list', { name: LABELS.heading });
    expect(screen.getByText('4/5')).toBeInTheDocument();
    expect(list.querySelector('[data-criterion="length"]')).toHaveAttribute('data-state', 'met');
    expect(list.querySelector('[data-criterion="length"]')).toHaveTextContent(LABELS.minLength);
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
    expect(list.querySelector('[data-criterion="length"]')).toHaveTextContent(
      LABELS.maxBytesExceeded,
    );
    expect(list.querySelector('[data-criterion="length"]')).toHaveTextContent(LABELS.statusInvalid);
  });
});
