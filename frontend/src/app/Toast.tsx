import { CheckCircle, Info, Warning, WarningCircle, X } from '@phosphor-icons/react';
import { useEffect, useState } from 'react';
import './Toast.css';

const DEFAULT_AUTO_DISMISS_MS = 3000;

export type ToastTone = 'error' | 'warning' | 'info' | 'success';

export interface ToastItem {
  label?: string | undefined;
  detail: string;
}

export interface ToastProps {
  id?: string | undefined;
  tone?: ToastTone | undefined;
  summary: string;
  items?: readonly ToastItem[] | undefined;
  dismissLabel: string;
  autoDismissMs?: number | undefined;
  onDismiss?: (() => void) | undefined;
}

function toneIcon(tone: ToastTone) {
  switch (tone) {
    case 'error':
      return <WarningCircle size={16} weight="fill" />;
    case 'warning':
      return <Warning size={16} weight="fill" />;
    case 'success':
      return <CheckCircle size={16} weight="fill" />;
    case 'info':
      return <Info size={16} weight="fill" />;
  }
}

/** Floating top-right toast using semantic tokens with hover-pausable auto-dismiss. */
export function Toast({
  id,
  tone = 'info',
  summary,
  items = [],
  dismissLabel,
  autoDismissMs = DEFAULT_AUTO_DISMISS_MS,
  onDismiss,
}: Readonly<ToastProps>) {
  const [paused, setPaused] = useState(false);

  useEffect(() => {
    if (!onDismiss || paused || autoDismissMs <= 0) {
      return undefined;
    }
    const timer = setTimeout(onDismiss, autoDismissMs);
    return () => clearTimeout(timer);
  }, [summary, items, onDismiss, paused, autoDismissMs]);

  const isError = tone === 'error';
  const chipLayout = items.length > 0 && items.every((item) => !item.label);

  return (
    <div
      id={id}
      className={`app-toast app-toast--${tone}`}
      role={isError ? 'alert' : undefined}
      aria-live={isError ? undefined : 'polite'}
      onMouseEnter={() => setPaused(true)}
      onMouseLeave={() => setPaused(false)}
    >
      <span className="app-toast-icon" aria-hidden="true">
        {toneIcon(tone)}
      </span>
      <div className="app-toast-body">
        <p className="app-toast-summary">{summary}</p>
        {items.length > 0 &&
          (chipLayout ? (
            <ul className="app-toast-chips">
              {items.map((item, idx) => (
                <li className="app-toast-chip" key={`${item.detail}-${idx}`}>
                  {item.detail}
                </li>
              ))}
            </ul>
          ) : (
            <ul className="app-toast-list">
              {items.map((item, idx) => (
                <li className="app-toast-item" key={`${item.label ?? ''}-${item.detail}-${idx}`}>
                  {item.label ? (
                    <>
                      <span className="app-toast-name" title={item.label}>
                        {item.label}
                      </span>
                      <span className="app-toast-detail">{item.detail}</span>
                    </>
                  ) : (
                    <span className="app-toast-detail app-toast-detail--single">{item.detail}</span>
                  )}
                </li>
              ))}
            </ul>
          ))}
      </div>
      {onDismiss && (
        <button
          type="button"
          className="app-toast-close"
          onClick={onDismiss}
          aria-label={dismissLabel}
        >
          <X size={14} weight="bold" aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
