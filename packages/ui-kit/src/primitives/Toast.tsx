import type * as React from 'react';
import {
  Toaster as SonnerToaster,
  toast as sonnerToast,
  type ExternalToast,
  type ToasterProps as SonnerToasterProps,
} from 'sonner';
import { cn } from '../lib/cn';

export type ToastOptions = ExternalToast;

export type ToasterProps = Omit<SonnerToasterProps, 'richColors' | 'visibleToasts'> & {
  visibleToasts?: number | undefined;
};

const BASE_TOAST_CLASSES = {
  toast:
    'group flex w-full items-start gap-2.5 rounded-[var(--radius-lg)] border border-card-edge bg-paper-2 px-4 py-3 text-[length:var(--fs-sm)] text-ink shadow-lg',
  icon: 'mt-0.5 shrink-0',
  content: 'min-w-0 flex-1',
  title: 'font-medium text-current leading-snug',
  description: 'text-[length:var(--fs-xs)] text-current leading-normal',
  actionButton:
    'inline-flex h-[var(--control-h-sm)] shrink-0 items-center justify-center rounded-[var(--radius-md)] bg-primary px-3 text-[length:var(--fs-xs)] font-medium text-primary-foreground hover:bg-primary-hover',
  cancelButton:
    'inline-flex h-[var(--control-h-sm)] shrink-0 items-center justify-center rounded-[var(--radius-md)] border border-input-border bg-btn-bg px-3 text-[length:var(--fs-xs)] font-medium text-ink hover:bg-btn-bg-hover',
  closeButton:
    'order-last ml-auto -mr-1 -mt-0.5 inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-[var(--radius-sm)] border border-transparent bg-transparent text-current opacity-0 transition-opacity duration-150 hover:border-border-subtle hover:bg-paper-2/70 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-primary group-hover:opacity-100 group-focus-within:opacity-100 [@media(hover:none)]:opacity-100',
  info: 'data-[type=info]:border-blue data-[type=info]:bg-blue-soft data-[type=info]:text-blue',
  success:
    'data-[type=success]:border-green data-[type=success]:bg-green-soft data-[type=success]:text-green',
  warning:
    'data-[type=warning]:border-warning data-[type=warning]:bg-warning-soft data-[type=warning]:text-warning',
  error:
    'data-[type=error]:border-red-strong data-[type=error]:bg-red-soft data-[type=error]:text-red',
} as const;

export function Toaster({
  visibleToasts = 3,
  position = 'bottom-right',
  closeButton = true,
  className,
  style,
  toastOptions,
  ...rest
}: ToasterProps): React.ReactElement {
  const mergedClassNames = {
    ...BASE_TOAST_CLASSES,
    ...toastOptions?.classNames,
    toast: cn(BASE_TOAST_CLASSES.toast, toastOptions?.classNames?.toast),
    icon: cn(BASE_TOAST_CLASSES.icon, toastOptions?.classNames?.icon),
    content: cn(BASE_TOAST_CLASSES.content, toastOptions?.classNames?.content),
    title: cn(BASE_TOAST_CLASSES.title, toastOptions?.classNames?.title),
    description: cn(BASE_TOAST_CLASSES.description, toastOptions?.classNames?.description),
    actionButton: cn(BASE_TOAST_CLASSES.actionButton, toastOptions?.classNames?.actionButton),
    cancelButton: cn(BASE_TOAST_CLASSES.cancelButton, toastOptions?.classNames?.cancelButton),
    closeButton: cn(BASE_TOAST_CLASSES.closeButton, toastOptions?.classNames?.closeButton),
    info: cn(BASE_TOAST_CLASSES.info, toastOptions?.classNames?.info),
    success: cn(BASE_TOAST_CLASSES.success, toastOptions?.classNames?.success),
    warning: cn(BASE_TOAST_CLASSES.warning, toastOptions?.classNames?.warning),
    error: cn(BASE_TOAST_CLASSES.error, toastOptions?.classNames?.error),
  };

  return (
    <SonnerToaster
      position={position}
      visibleToasts={visibleToasts}
      closeButton={closeButton}
      className={cn('z-[var(--z-toast)]', className)}
      style={{ zIndex: 'var(--z-toast)', ...style }}
      toastOptions={{
        ...toastOptions,
        unstyled: true,
        classNames: mergedClassNames,
      }}
      {...rest}
    />
  );
}

export const toast = {
  info: (message: React.ReactNode, options?: ToastOptions): string | number =>
    sonnerToast.info(message, options),
  ok: (message: React.ReactNode, options?: ToastOptions): string | number =>
    sonnerToast.success(message, options),
  warn: (message: React.ReactNode, options?: ToastOptions): string | number =>
    sonnerToast.warning(message, options),
  err: (message: React.ReactNode, options?: ToastOptions): string | number =>
    sonnerToast.error(message, options),
  dismiss: (id?: string | number): string | number => sonnerToast.dismiss(id),
};
