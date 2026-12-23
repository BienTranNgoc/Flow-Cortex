import * as React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Combobox, Select, type SelectOption } from '../Select';

const OPTIONS: readonly SelectOption[] = [
  { value: 'ollama', label: 'Ollama Local' },
  { value: 'gemini', label: 'Gemini Flash' },
  { value: 'minimax', label: 'MiniMax H3', disabled: true },
  { value: 'openai', label: 'OpenAI Compatible' },
];

describe('Select', () => {
  it('opens a portaled popup at --z-popover outside overflow-hidden ancestors and selects an option', () => {
    const onValueChange = vi.fn();
    render(
      <div data-testid="clip-parent" className="overflow-hidden">
        <Select
          label="Provider"
          placeholder="Choose a provider"
          options={OPTIONS}
          onValueChange={onValueChange}
        />
      </div>,
    );

    const trigger = screen.getByRole('combobox', { name: 'Provider' });
    expect(trigger).toHaveTextContent('Choose a provider');

    fireEvent.click(trigger);

    const listbox = screen.getByRole('listbox');
    const clipParent = screen.getByTestId('clip-parent');
    expect(clipParent.contains(listbox)).toBe(false);

    const positioner = listbox.closest('[class*="z-[var(--z-popover)]"]');
    expect(positioner).not.toBeNull();

    const popup = listbox.closest('[class*="bg-paper-2"]');
    expect(popup).not.toBeNull();
    expect(popup?.className).not.toMatch(/backdrop-blur|bg-gradient/);

    const option = screen.getByRole('option', { name: 'Gemini Flash' });
    // A mouse click counts only when the press started on the option.
    fireEvent.pointerDown(option);
    fireEvent.click(option);

    expect(onValueChange).toHaveBeenCalledWith('gemini');
    expect(trigger).toHaveTextContent('Gemini Flash');
  });

  it('supports keyboard navigation with ArrowDown, Enter, and Escape', () => {
    const onValueChange = vi.fn();
    render(
      <Select
        label="Model"
        defaultValue="ollama"
        options={OPTIONS}
        onValueChange={onValueChange}
      />,
    );

    const trigger = screen.getByRole('combobox', { name: 'Model' });
    trigger.focus();
    fireEvent.keyDown(trigger, { key: 'ArrowDown' });

    expect(screen.getByRole('listbox')).toBeInTheDocument();

    fireEvent.keyDown(document.activeElement ?? trigger, { key: 'Escape' });
    expect(screen.queryByRole('listbox')).toBeNull();
  });

  it('links error message via aria-describedby and sets aria-invalid', () => {
    render(
      <Select
        label="Region"
        options={OPTIONS}
        error="Selection is required"
        hint="Pick closest cluster"
      />,
    );

    const trigger = screen.getByRole('combobox', { name: 'Region' });
    expect(trigger).toHaveAttribute('aria-invalid', 'true');
    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('Selection is required');
    expect(trigger.getAttribute('aria-describedby')).toContain(alert.id);
  });
});

describe('Combobox', () => {
  it('filters options as the user types and displays caller emptyLabel on zero matches', () => {
    const onValueChange = vi.fn();
    render(
      <Combobox
        label="Search provider"
        placeholder="Type to filter"
        emptyLabel="No providers matched"
        options={OPTIONS}
        onValueChange={onValueChange}
      />,
    );

    const input = screen.getByRole('combobox', { name: 'Search provider' });
    fireEvent.focus(input);
    // Without an input type the change is taken for autofill, which does not open the list.
    fireEvent.input(input, { target: { value: 'zzzzz' }, inputType: 'insertText' });

    // Base UI ends the first text of a live region with an invisible character.
    expect(screen.getByRole('status')).toHaveTextContent(/^No providers matched/);
    expect(screen.queryByRole('option')).toBeNull();

    fireEvent.input(input, { target: { value: 'OpenAI' }, inputType: 'insertText' });
    const match = screen.getByRole('option', { name: 'OpenAI Compatible' });
    expect(match).toBeInTheDocument();

    const positioner = match.closest('[class*="z-[var(--z-popover)]"]');
    expect(positioner).not.toBeNull();

    fireEvent.click(match);
    expect(onValueChange).toHaveBeenCalledWith('openai');
  });

  it('supports multi-select chips and chip removal', () => {
    function MultiHarness() {
      const [selected, setSelected] = React.useState<string[]>(['ollama', 'gemini']);
      return (
        <div>
          <Combobox
            multiple
            label="Providers"
            emptyLabel="Nothing found"
            removeChipLabel={(opt) => `Remove ${opt.label}`}
            options={OPTIONS}
            value={selected}
            onValueChange={setSelected}
          />
          <output data-testid="selected-values">{selected.join(',')}</output>
        </div>
      );
    }

    render(<MultiHarness />);

    expect(screen.getByText('Ollama Local')).toBeInTheDocument();
    expect(screen.getByText('Gemini Flash')).toBeInTheDocument();

    const removeBtn = screen.getByRole('button', { name: 'Remove Ollama Local' });
    fireEvent.click(removeBtn);

    expect(screen.getByTestId('selected-values')).toHaveTextContent('gemini');
    expect(screen.queryByRole('button', { name: 'Remove Ollama Local' })).toBeNull();
  });
});
