import { forwardRef, type ComponentPropsWithoutRef, type ReactNode } from 'react';
import { cn } from '../lib/cn';
import type { LinkTarget } from './linkTarget';
import './Chip.css';

export interface ChipProps extends Omit<ComponentPropsWithoutRef<'button'>, 'aria-pressed'> {
  /** Whether this filter is on. */
  readonly selected: boolean;
  readonly icon?: ReactNode;
  readonly count?: number | undefined;
}

export interface ChipLinkProps extends LinkTarget, Omit<ComponentPropsWithoutRef<'a'>, 'href'> {
  readonly icon?: ReactNode;
}

function ChipIcon({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <span className="fc-chip__icon" aria-hidden="true">
      {children}
    </span>
  );
}

/** A filter that is on or off. */
export const Chip = forwardRef<HTMLButtonElement, ChipProps>(function Chip(
  { selected, icon, count, type = 'button', className, children, ...rest },
  ref,
) {
  return (
    <button
      {...rest}
      ref={ref}
      type={type}
      className={cn('fc-chip', className)}
      aria-pressed={selected}
    >
      {icon && <ChipIcon>{icon}</ChipIcon>}
      {children}
      {count !== undefined && <span className="fc-chip__count"> {count}</span>}
    </button>
  );
});

/** A short way to another page. */
export const ChipLink = forwardRef<HTMLAnchorElement, ChipLinkProps>(function ChipLink(
  { as: Component = 'a', icon, className, children, ...rest },
  ref,
) {
  return (
    <Component {...rest} ref={ref} className={cn('fc-chip', className)}>
      {icon && <ChipIcon>{icon}</ChipIcon>}
      {children}
    </Component>
  );
});
