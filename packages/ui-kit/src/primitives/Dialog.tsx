import * as React from 'react';
import { Dialog as BaseDialog } from '@base-ui/react/dialog';
import { cn } from '../lib/cn';

export type DialogSize = 'sm' | 'md' | 'lg';

export interface DialogProps {
  open?: boolean | undefined;
  defaultOpen?: boolean | undefined;
  onOpenChange?: ((open: boolean) => void) | undefined;
  trigger?: React.ReactNode;
  title: React.ReactNode;
  description?: React.ReactNode;
  children?: React.ReactNode;
  footer?: React.ReactNode;
  size?: DialogSize | undefined;
  busy?: boolean | undefined;
  closeLabel?: string | undefined;
  showCloseButton?: boolean | undefined;
  className?: string | undefined;
  bodyClassName?: string | undefined;
  initialFocus?: BaseDialog.Popup.Props['initialFocus'];
  finalFocus?: BaseDialog.Popup.Props['finalFocus'];
}

export type DrawerProps = DialogProps;

const DIALOG_SIZE_CLASS: Record<DialogSize, string> = {
  sm: 'max-w-[440px]',
  md: 'max-w-[560px]',
  lg: 'max-w-[720px]',
};

const DRAWER_SIZE_CLASS: Record<DialogSize, string> = {
  sm: 'max-w-[420px]',
  md: 'max-w-[560px]',
  lg: 'max-w-[680px]',
};

function hasContent(node: React.ReactNode): boolean {
  return node !== undefined && node !== null && node !== false && node !== '';
}

function CloseIcon() {
  return (
    <svg viewBox="0 0 16 16" fill="none" aria-hidden="true" className="h-4 w-4">
      <path
        d="M4 4l8 8m0-8l-8 8"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  );
}

interface OverlaySurfaceProps extends DialogProps {
  variant: 'dialog' | 'drawer';
}

function OverlaySurface({
  variant,
  open,
  defaultOpen,
  onOpenChange,
  trigger,
  title,
  description,
  children,
  footer,
  size = 'md',
  busy = false,
  closeLabel,
  showCloseButton = true,
  className,
  bodyClassName,
  initialFocus,
  finalFocus,
}: OverlaySurfaceProps): React.ReactElement {
  const isDrawer = variant === 'drawer';
  const layerClass = isDrawer ? 'z-[var(--z-drawer)]' : 'z-[var(--z-modal)]';
  const widthClass = isDrawer ? DRAWER_SIZE_CLASS[size] : DIALOG_SIZE_CLASS[size];

  const handleOpenChange: NonNullable<BaseDialog.Root.Props['onOpenChange']> = (
    nextOpen,
    eventDetails,
  ) => {
    if (busy && !nextOpen) {
      eventDetails.cancel();
      return;
    }
    onOpenChange?.(nextOpen);
  };

  const renderTrigger = () => {
    if (!hasContent(trigger)) return null;
    if (React.isValidElement(trigger)) {
      const isNativeButton = typeof trigger.type === 'string' ? trigger.type === 'button' : true;
      return <BaseDialog.Trigger render={trigger} nativeButton={isNativeButton} />;
    }
    return <BaseDialog.Trigger>{trigger}</BaseDialog.Trigger>;
  };

  return (
    <BaseDialog.Root
      disablePointerDismissal={busy}
      onOpenChange={handleOpenChange}
      {...(open !== undefined ? { open } : {})}
      {...(defaultOpen !== undefined ? { defaultOpen } : {})}
    >
      {renderTrigger()}
      <BaseDialog.Portal>
        <BaseDialog.Backdrop className={cn('fixed inset-0 bg-scrim', layerClass)} />
        <BaseDialog.Viewport
          className={cn(
            'fixed inset-0 flex',
            layerClass,
            isDrawer ? 'items-stretch justify-end' : 'items-center justify-center p-4',
          )}
        >
          <BaseDialog.Popup
            {...(initialFocus !== undefined ? { initialFocus } : {})}
            {...(finalFocus !== undefined ? { finalFocus } : {})}
            className={cn(
              'flex w-full flex-col overflow-hidden bg-paper-2 text-ink shadow-lg outline-none',
              isDrawer
                ? 'h-full max-h-dvh border-l border-card-edge'
                : 'max-h-[calc(100dvh-2rem)] rounded-[var(--radius-xl)] border border-card-edge',
              widthClass,
              className,
            )}
          >
            <header className="sticky top-0 z-10 flex shrink-0 items-start justify-between gap-4 border-b border-border-subtle bg-paper-2 px-6 py-4">
              <div className="min-w-0 flex-1 space-y-1">
                <BaseDialog.Title className="text-[length:var(--fs-lg)] font-semibold tracking-tight text-ink">
                  {title}
                </BaseDialog.Title>
                {hasContent(description) ? (
                  <BaseDialog.Description className="text-[length:var(--fs-sm)] text-ink-4">
                    {description}
                  </BaseDialog.Description>
                ) : null}
              </div>
              {showCloseButton && closeLabel !== undefined ? (
                <BaseDialog.Close
                  disabled={busy}
                  aria-label={closeLabel}
                  className={cn(
                    'inline-flex h-[var(--control-h-sm)] w-[var(--control-h-sm)] shrink-0 cursor-pointer items-center justify-center rounded-[var(--radius-md)] text-ink-3 transition-colors duration-[var(--dur-quick)]',
                    'hover:bg-chrome-hover hover:text-ink focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
                    'disabled:cursor-not-allowed disabled:bg-paper-3 disabled:text-ink-4',
                  )}
                >
                  <CloseIcon />
                </BaseDialog.Close>
              ) : null}
            </header>
            <div className={cn('min-h-0 flex-1 overflow-y-auto px-6 py-4', bodyClassName)}>
              {children}
            </div>
            {hasContent(footer) ? (
              <footer className="sticky bottom-0 z-10 flex shrink-0 flex-wrap items-center justify-end gap-2 border-t border-border-subtle bg-paper-2 px-6 py-4">
                {footer}
              </footer>
            ) : null}
          </BaseDialog.Popup>
        </BaseDialog.Viewport>
      </BaseDialog.Portal>
    </BaseDialog.Root>
  );
}

export function Dialog(props: DialogProps): React.ReactElement {
  return <OverlaySurface variant="dialog" {...props} />;
}

export function Drawer(props: DrawerProps): React.ReactElement {
  return <OverlaySurface variant="drawer" {...props} />;
}
