import * as React from 'react';
import { Button as BaseButton } from '@base-ui/react/button';
import { cva, type VariantProps } from 'class-variance-authority';
import { cn } from '../lib/cn';

export const buttonVariants = cva(
  [
    'relative inline-flex items-center justify-center whitespace-nowrap rounded-[var(--radius-md)] border font-medium select-none cursor-pointer',
    'transition-[background-color,border-color,color,transform] duration-[var(--dur-quick)] active:scale-[0.98]',
    'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
    'disabled:bg-paper-3 disabled:text-ink-4 disabled:border-border-subtle disabled:cursor-not-allowed disabled:active:scale-100',
    'data-[disabled]:bg-paper-3 data-[disabled]:text-ink-4 data-[disabled]:border-border-subtle data-[disabled]:cursor-not-allowed data-[disabled]:active:scale-100',
  ],
  {
    variants: {
      variant: {
        primary: 'bg-primary text-primary-foreground border-transparent hover:bg-primary-hover',
        secondary:
          'bg-btn-bg text-ink border-input-border hover:bg-btn-bg-hover hover:border-input-border-hover',
        ghost: 'bg-transparent text-ink-2 border-transparent hover:bg-chrome-hover hover:text-ink',
        danger: 'bg-red text-red-foreground border-transparent hover:bg-red-hover',
      },
      size: {
        sm: 'h-[var(--control-h-sm)] px-3 text-[length:var(--fs-sm)] gap-1.5',
        md: 'h-[var(--control-h)] px-4 text-[length:var(--fs-md)] gap-2',
        lg: 'h-[var(--hit-min)] px-5 text-[length:var(--fs-base)] gap-2',
        icon: 'h-[var(--control-h)] w-[var(--control-h)] p-0 shrink-0',
      },
    },
    defaultVariants: {
      variant: 'primary',
      size: 'md',
    },
  },
);

export interface ButtonProps
  extends Omit<BaseButton.Props, 'className'>,
    VariantProps<typeof buttonVariants> {
  loading?: boolean | undefined;
  className?: string | undefined;
}

export const Button = React.forwardRef<HTMLElement, ButtonProps>(function Button(
  {
    variant,
    size,
    loading = false,
    disabled = false,
    render,
    nativeButton,
    focusableWhenDisabled,
    onClick,
    className,
    children,
    ...rest
  },
  ref,
) {
  const resolvedNativeButton =
    nativeButton ?? (React.isValidElement(render) && render.type !== 'button' ? false : true);

  const handleClick: NonNullable<BaseButton.Props['onClick']> = (event) => {
    if (loading || disabled) {
      event.preventDefault();
      return;
    }
    onClick?.(event);
  };

  return (
    <BaseButton
      ref={ref}
      disabled={disabled}
      nativeButton={resolvedNativeButton}
      {...(render !== undefined ? { render } : {})}
      {...(focusableWhenDisabled !== undefined ? { focusableWhenDisabled } : {})}
      {...(loading ? { 'aria-busy': true as const } : {})}
      onClick={handleClick}
      className={cn(
        buttonVariants({ variant, size }),
        loading && 'cursor-progress active:scale-100',
        className,
      )}
      {...rest}
    >
      <span
        className={cn('inline-flex items-center justify-center gap-[inherit]', loading && 'invisible')}
      >
        {children}
      </span>
      {loading ? (
        <span
          aria-hidden="true"
          className="pointer-events-none absolute inset-0 inline-flex items-center justify-center"
        >
          <svg
            viewBox="0 0 16 16"
            fill="none"
            className="h-4 w-4 animate-spin motion-reduce:animate-none"
          >
            <circle
              cx="8"
              cy="8"
              r="6"
              stroke="currentColor"
              strokeOpacity="0.25"
              strokeWidth="2"
            />
            <path
              d="M14 8a6 6 0 0 0-6-6"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
            />
          </svg>
        </span>
      ) : null}
    </BaseButton>
  );
});
