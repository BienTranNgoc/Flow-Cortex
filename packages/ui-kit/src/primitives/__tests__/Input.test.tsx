import * as React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Input, Textarea } from '../Input';

describe('Input', () => {
  it('links label, hint, and mobile-safe input font size token', () => {
    render(<Input label="Email" hint="Work address only" placeholder="you@example.com" />);

    const input = screen.getByLabelText('Email');
    const hint = screen.getByText('Work address only');

    expect(input).toHaveClass('text-[length:var(--fs-input)]');
    expect(input).toHaveAttribute('aria-describedby', hint.id);
    expect(input).not.toHaveAttribute('aria-invalid', 'true');
  });

  it('sets aria-invalid, role="alert", aria-describedby, and red-strong border on error', () => {
    render(<Input id="project-name" label="Project" error="Name is required" />);

    const input = screen.getByLabelText('Project');
    const alert = screen.getByRole('alert');

    expect(alert).toHaveTextContent('Name is required');
    expect(input).toHaveAttribute('id', 'project-name');
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAttribute('aria-describedby', alert.id);
    expect(input.parentElement).toHaveClass('border-red-strong');
  });

  it('preserves caller aria-describedby alongside hint and error', () => {
    render(
      <>
        <span id="extra-desc">Extra</span>
        <Input label="Code" hint="6 digits" error="Invalid code" aria-describedby="extra-desc" />
      </>,
    );

    const input = screen.getByLabelText('Code');
    const describedBy = input.getAttribute('aria-describedby') ?? '';
    expect(describedBy).toContain('extra-desc');
    expect(describedBy).toContain(screen.getByRole('alert').id);
    expect(describedBy).toContain(screen.getByText('6 digits').id);
  });

  it('renders prefixIcon and interactive suffixSlot', () => {
    render(
      <Input
        label="Search"
        prefixIcon={<span data-testid="prefix-icon">@</span>}
        suffixSlot={<button type="button">Clear</button>}
      />,
    );

    expect(screen.getByTestId('prefix-icon')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Clear' })).toBeInTheDocument();
  });

  it('renders tabular-nums character counter and highlights overflow in red', () => {
    const { rerender } = render(
      <Input label="Title" maxLength={5} showCounter defaultValue="abc" />,
    );

    const counter = screen.getByText('3/5');
    expect(counter).toHaveClass('tabular-nums');
    expect(counter).not.toHaveClass('text-red');

    const input = screen.getByLabelText('Title');
    fireEvent.change(input, { target: { value: 'abcdef' } });
    const overflowCounter = screen.getByText('6/5');
    expect(overflowCounter).toHaveClass('tabular-nums', 'text-red');

    rerender(<Input label="Title" counter={{ current: 12, max: 10 }} value="123456789012" readOnly />);
    expect(screen.getByText('12/10')).toHaveClass('tabular-nums', 'text-red');
  });

  it('forwards ref and uses flat disabled styling', () => {
    const ref = React.createRef<HTMLInputElement>();
    render(<Input ref={ref} label="Locked" disabled />);

    const input = screen.getByLabelText('Locked');
    expect(ref.current).toBe(input);
    expect(input).toBeDisabled();
    expect(input.parentElement).toHaveClass('bg-paper-3');
  });
});

describe('Textarea', () => {
  it('links label, error alert, aria-invalid, border-red-strong, and --fs-input', () => {
    const ref = React.createRef<HTMLTextAreaElement>();
    render(
      <Textarea
        ref={ref}
        label="Prompt"
        hint="Describe the scene"
        error="Prompt is too short"
      />,
    );

    const textarea = screen.getByLabelText('Prompt');
    const alert = screen.getByRole('alert');

    expect(ref.current).toBe(textarea);
    expect(textarea).toHaveClass('text-[length:var(--fs-input)]', 'border-red-strong');
    expect(textarea).toHaveAttribute('aria-invalid', 'true');
    expect(textarea.getAttribute('aria-describedby')).toContain(alert.id);
  });

  it('renders tabular-nums counter and highlights overflow in red', () => {
    render(
      <Textarea
        label="Notes"
        maxLength={10}
        showCounter
        value="Too long text"
        onChange={() => {}}
      />,
    );

    const counter = screen.getByText('13/10');
    expect(counter).toHaveClass('tabular-nums', 'text-red');
  });
});
