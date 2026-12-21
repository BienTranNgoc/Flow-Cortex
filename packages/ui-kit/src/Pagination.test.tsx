import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Pagination, type PaginationLabels } from './Pagination';

const LABELS: PaginationLabels = {
  nav: 'Pagination',
  summary: 'Total 200 items',
  previous: 'Previous',
  next: 'Next',
  pagePrefix: 'Page',
  pageInput: 'Go to page',
};

describe('Pagination', () => {
  it('disables Previous on the first page and navigates to page 2 on Next', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={1} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const prev = screen.getByRole('button', { name: /Previous/ });
    const next = screen.getByRole('button', { name: /Next/ });

    expect(prev).toHaveAttribute('aria-disabled', 'true');
    expect(next).toHaveAttribute('aria-disabled', 'false');

    fireEvent.click(prev);
    expect(onPageChange).not.toHaveBeenCalled();

    fireEvent.click(next);
    expect(onPageChange).toHaveBeenCalledWith(2);
  });

  it('disables Next on the last page and navigates to page 9 on Previous', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={10} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const prev = screen.getByRole('button', { name: /Previous/ });
    const next = screen.getByRole('button', { name: /Next/ });

    expect(next).toHaveAttribute('aria-disabled', 'true');
    expect(prev).toHaveAttribute('aria-disabled', 'false');

    fireEvent.click(next);
    expect(onPageChange).not.toHaveBeenCalled();

    fireEvent.click(prev);
    expect(onPageChange).toHaveBeenCalledWith(9);
  });

  it('jumps to the typed page on Enter', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={1} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    fireEvent.change(input, { target: { value: '5' } });
    fireEvent.keyDown(input, { key: 'Enter' });

    expect(onPageChange).toHaveBeenCalledWith(5);
  });

  it('clamps values above totalPages to totalPages on Enter', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={2} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    fireEvent.change(input, { target: { value: '999' } });
    fireEvent.keyDown(input, { key: 'Enter' });

    expect(onPageChange).toHaveBeenCalledWith(10);
    expect(input).toHaveValue('10');
  });

  it('clamps zero and negative values to 1 on blur', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={4} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    fireEvent.change(input, { target: { value: '-3' } });
    fireEvent.blur(input);

    expect(onPageChange).toHaveBeenCalledWith(1);
    expect(input).toHaveValue('1');
  });

  it('restores the current page without calling onPageChange on invalid or empty input', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={3} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    fireEvent.change(input, { target: { value: 'abc' } });
    fireEvent.blur(input);

    expect(onPageChange).not.toHaveBeenCalled();
    expect(input).toHaveValue('3');

    fireEvent.change(input, { target: { value: '   ' } });
    fireEvent.blur(input);

    expect(onPageChange).not.toHaveBeenCalled();
    expect(input).toHaveValue('3');
  });

  it('restores the draft on Escape without calling onPageChange', () => {
    const onPageChange = vi.fn();
    render(<Pagination page={3} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    fireEvent.change(input, { target: { value: '8' } });
    fireEvent.keyDown(input, { key: 'Escape' });

    expect(onPageChange).not.toHaveBeenCalled();
    expect(input).toHaveValue('3');
  });

  it('syncs the draft when the page prop changes externally', () => {
    const onPageChange = vi.fn();
    const { rerender } = render(
      <Pagination page={5} totalPages={10} labels={LABELS} onPageChange={onPageChange} />,
    );

    const input = screen.getByRole('textbox', { name: 'Go to page' });
    expect(input).toHaveValue('5');

    rerender(<Pagination page={1} totalPages={10} labels={LABELS} onPageChange={onPageChange} />);
    expect(input).toHaveValue('1');
  });
});
