import { forwardRef, type ComponentPropsWithoutRef, type MouseEvent, type ReactNode } from 'react';
import { cn } from '../lib/cn';
import type { LinkTarget } from './linkTarget';
import './Button.css';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger';
export type ControlSize = 'sm' | 'md' | 'lg';

interface ButtonLook {
  readonly variant?: ButtonVariant | undefined;
  readonly size?: ControlSize | undefined;
  readonly iconStart?: ReactNode;
  readonly iconEnd?: ReactNode;
  /** Takes the full width of its container. */
  readonly block?: boolean | undefined;
}

export interface ButtonProps extends ButtonLook, ComponentPropsWithoutRef<'button'> {
  /** Shows a spinner and ignores presses, while the button keeps its focus and width. */
  readonly loading?: boolean | undefined;
  /** Replaces the label while loading; its width is reserved from the start. */
  readonly busyLabel?: string | undefined;
}

export type ButtonLinkProps = ButtonLook & LinkTarget & Omit<ComponentPropsWithoutRef<'a'>, 'href'>;

export interface IconButtonProps extends Omit<
  ComponentPropsWithoutRef<'button'>,
  'aria-label' | 'aria-pressed' | 'title'
> {
  /** The accessible name, also shown as a tooltip on hover and keyboard focus. */
  readonly label: string;
  /** The icon. */
  readonly children: ReactNode;
  readonly variant?: 'ghost' | 'secondary' | undefined;
  readonly size?: ControlSize | undefined;
  /** Makes it a toggle button. */
  readonly pressed?: boolean | undefined;
  /** The edge the tooltip lines up with; use `end` near the right side of the window. */
  readonly tooltipAlign?: 'start' | 'center' | 'end' | undefined;
}

const BUSY = { 'aria-busy': true, 'aria-disabled': true } as const;

function look({
  variant = 'secondary',
  size = 'md',
  block = false,
}: Pick<ButtonLook, 'variant' | 'size' | 'block'>): string {
  return cn(
    'fc-button',
    `fc-button--${variant}`,
    `fc-button--${size}`,
    block && 'fc-button--block',
  );
}

function Icon({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <span className="fc-button__icon" aria-hidden="true">
      {children}
    </span>
  );
}

interface LabelProps extends Pick<ButtonLook, 'iconStart' | 'iconEnd'> {
  readonly children: ReactNode;
}

function Label({ iconStart, iconEnd, children }: Readonly<LabelProps>) {
  return (
    <>
      {iconStart && <Icon>{iconStart}</Icon>}
      <span>{children}</span>
      {iconEnd && <Icon>{iconEnd}</Icon>}
    </>
  );
}

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  {
    variant,
    size,
    iconStart,
    iconEnd,
    block,
    loading = false,
    busyLabel,
    type = 'button',
    disabled = false,
    className,
    onClick,
    children,
    ...rest
  },
  ref,
) {
  const relabelled = loading && busyLabel !== undefined;

  // Enter and Space arrive here as clicks, and so does a form submitted from one of its fields.
  const handleClick = (event: MouseEvent<HTMLButtonElement>) => {
    if (loading) {
      event.preventDefault();
      event.stopPropagation();
      return;
    }
    onClick?.(event);
  };

  return (
    <button
      {...rest}
      {...(loading ? BUSY : {})}
      ref={ref}
      type={type}
      // The native attribute would take the focus away from a button that turns busy.
      disabled={disabled && !loading}
      className={cn(look({ variant, size, block }), className)}
      onClick={handleClick}
    >
      <span
        className={cn(
          'fc-button__layer',
          relabelled && 'fc-button__layer--hidden',
          loading && !relabelled && 'fc-button__layer--faded',
        )}
        aria-hidden={relabelled || undefined}
      >
        <Label iconStart={iconStart} iconEnd={iconEnd}>
          {children}
        </Label>
      </span>
      {(loading || busyLabel !== undefined) && (
        <span
          className={cn('fc-button__layer', !loading && 'fc-button__layer--hidden')}
          aria-hidden={!loading || undefined}
        >
          <span className="fc-button__spinner" aria-hidden="true" />
          {busyLabel !== undefined && <span>{busyLabel}</span>}
        </span>
      )}
    </button>
  );
});

/** A link that looks like a button, for going somewhere rather than doing something. */
export const ButtonLink = forwardRef<HTMLAnchorElement, ButtonLinkProps>(function ButtonLink(
  { as: Component = 'a', variant, size, iconStart, iconEnd, block, className, children, ...rest },
  ref,
) {
  return (
    <Component {...rest} ref={ref} className={cn(look({ variant, size, block }), className)}>
      <span className="fc-button__layer">
        <Label iconStart={iconStart} iconEnd={iconEnd}>
          {children}
        </Label>
      </span>
    </Component>
  );
});

export const IconButton = forwardRef<HTMLButtonElement, IconButtonProps>(function IconButton(
  {
    label,
    children,
    variant = 'ghost',
    size,
    pressed,
    tooltipAlign = 'center',
    type = 'button',
    className,
    ...rest
  },
  ref,
) {
  return (
    <button
      {...rest}
      ref={ref}
      type={type}
      className={cn(
        look({ variant, size }),
        'fc-icon-button',
        `fc-icon-button--tip-${tooltipAlign}`,
        className,
      )}
      aria-label={label}
      aria-pressed={pressed}
      data-tooltip={label}
    >
      <Icon>{children}</Icon>
    </button>
  );
});
