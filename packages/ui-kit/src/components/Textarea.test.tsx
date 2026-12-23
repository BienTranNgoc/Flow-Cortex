import { createRef } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Textarea } from './Textarea';

describe('Textarea', () => {
  it('is named by its label, also when the label is not shown', () => {
    const ref = createRef<HTMLTextAreaElement>();
    const onChange = vi.fn();
    render(<Textarea ref={ref} label="Line 5" labelHidden onChange={onChange} />);

    const field = screen.getByRole('textbox', { name: 'Line 5' });
    fireEvent.change(field, { target: { value: 'Xin chào' } });

    expect(field).toBe(ref.current);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(field).not.toHaveAttribute('aria-invalid');
    expect(field).not.toHaveAttribute('aria-describedby');
  });

  it('is described by its hint and its error, and marked invalid by the error', () => {
    render(<Textarea label="Line 5" hint="30/26 characters" error="At most 52 characters" />);

    const field = screen.getByRole('textbox', { name: 'Line 5' });
    expect(field).toBeInvalid();
    expect(field).toHaveAccessibleDescription('30/26 characters At most 52 characters');
  });

  it('passes the read-only and disabled states on', () => {
    render(
      <>
        <Textarea label="Sent" readOnly />
        <Textarea label="Locked" disabled />
      </>,
    );

    expect(screen.getByRole('textbox', { name: 'Sent' })).toHaveAttribute('readonly');
    expect(screen.getByRole('textbox', { name: 'Locked' })).toBeDisabled();
  });
});
