import { createRef, type FormEvent } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { Button, ButtonLink, IconButton } from './Button';
import { RouterLink } from '../test/RouterLink';

describe('Button', () => {
  it('runs its action once per press and does not submit a form by default', () => {
    const onClick = vi.fn();
    render(<Button onClick={onClick}>Approve</Button>);

    const button = screen.getByRole('button', { name: 'Approve' });
    fireEvent.click(button);

    expect(onClick).toHaveBeenCalledTimes(1);
    expect(button).toHaveAttribute('type', 'button');
    expect(button).not.toHaveAttribute('aria-busy');
    expect(button).not.toHaveAttribute('aria-disabled');
  });

  it('keeps its focus and says it is busy when it starts loading, even if also disabled', () => {
    const { rerender } = render(<Button>Approve</Button>);
    const button = screen.getByRole('button', { name: 'Approve' });
    button.focus();

    rerender(
      <Button loading disabled>
        Approve
      </Button>,
    );

    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('aria-busy', 'true');
    expect(button).toHaveAttribute('aria-disabled', 'true');
    expect(button).not.toHaveAttribute('disabled');
    expect(button).toHaveAccessibleName('Approve');
  });

  it('ignores a press while busy and hides it from its container', () => {
    const onClick = vi.fn();
    const onContainerClick = vi.fn();
    render(
      <div onClick={onContainerClick}>
        <Button loading onClick={onClick}>
          Approve
        </Button>
      </div>,
    );
    const button = screen.getByRole('button', { name: 'Approve' });

    expect(fireEvent.click(button)).toBe(false);

    expect(onClick).not.toHaveBeenCalled();
    expect(onContainerClick).not.toHaveBeenCalled();
  });

  // A browser turns Enter, on the button or in a field of its form, into a click on the button.
  it.each([
    { loading: false, submits: 1 },
    { loading: true, submits: 0 },
  ])('submits its form $submits times on Enter with loading $loading', ({ loading, submits }) => {
    const onSubmit = vi.fn((event: FormEvent) => event.preventDefault());
    render(
      <form onSubmit={onSubmit}>
        <Button type="submit" loading={loading}>
          Send
        </Button>
      </form>,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Send' }), { detail: 0 });

    expect(onSubmit).toHaveBeenCalledTimes(submits);
  });

  it('holds both labels at all times, so that swapping them cannot change its width', () => {
    const { rerender } = render(<Button busyLabel="Sending">Approve</Button>);
    const button = screen.getByRole('button', { name: 'Approve' });
    const restText = button.textContent;

    rerender(
      <Button busyLabel="Sending" loading>
        Approve
      </Button>,
    );

    expect(button).toHaveAccessibleName('Sending');
    expect(button.textContent).toBe(restText);
    expect(restText).toBe('ApproveSending');
  });

  it('is announced as disabled and does nothing', () => {
    const onClick = vi.fn();
    render(
      <Button disabled onClick={onClick}>
        Approve
      </Button>,
    );
    const button = screen.getByRole('button', { name: 'Approve' });

    fireEvent.click(button);

    expect(button).toBeDisabled();
    expect(onClick).not.toHaveBeenCalled();
  });

  it('leaves its icons out of its name and hands out its element', () => {
    const ref = createRef<HTMLButtonElement>();
    render(
      <Button ref={ref} iconStart={<span>icon</span>} iconEnd={<span>arrow</span>}>
        Open
      </Button>,
    );

    expect(screen.getByRole('button', { name: 'Open' })).toBe(ref.current);
  });
});

describe('ButtonLink', () => {
  it('is a plain link by default', () => {
    render(<ButtonLink href="/runs">All runs</ButtonLink>);

    expect(screen.getByRole('link', { name: 'All runs' })).toHaveAttribute('href', '/runs');
  });

  it('renders the link component the app passes', () => {
    render(
      <ButtonLink as={RouterLink} to="/runs">
        All runs
      </ButtonLink>,
    );

    expect(screen.getByRole('link', { name: 'All runs' })).toHaveAttribute('href', '/app/runs');
  });
});

describe('IconButton', () => {
  it('takes its name and its tooltip from the label', () => {
    render(<IconButton label="Close menu">x</IconButton>);

    const button = screen.getByRole('button', { name: 'Close menu' });
    expect(button).toHaveAttribute('data-tooltip', 'Close menu');
    expect(button).not.toHaveAttribute('aria-pressed');
  });

  it.each([true, false])('says whether it is pressed: %s', (pressed) => {
    render(
      <IconButton label="Pin menu" pressed={pressed}>
        x
      </IconButton>,
    );

    expect(screen.getByRole('button', { name: 'Pin menu', pressed })).toBeInTheDocument();
  });
});
