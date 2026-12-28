import { DotsThreeVertical } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import '../assets.css';

export interface MenuAction {
  readonly key: string;
  readonly label: string;
  /** A sentence below the label, read out with it: what the member should know before the press. */
  readonly note?: string;
  readonly icon?: ReactNode;
  readonly danger?: boolean;
  /** Shown but not operable, e.g. Download of a file that is missing. */
  readonly disabled?: boolean;
  readonly onSelect: () => void;
}

interface ActionsMenuProps {
  /** Accessible name of the trigger, e.g. "Actions for Intro". */
  readonly label: string;
  readonly actions: readonly MenuAction[];
}

/**
 * A menu button: Enter or Space (or a click) opens it and focuses the first action, the arrow
 * keys move, Escape or a click outside closes it and returns focus to the button.
 */
export function ActionsMenu({ label, actions }: Readonly<ActionsMenuProps>) {
  const menuId = useId();
  const [open, setOpen] = useState(false);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const rootRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return undefined;
    menuRef.current?.querySelector<HTMLElement>('[role="menuitem"]:not([aria-disabled])')?.focus();
    const onPointer = (event: PointerEvent) => {
      if (event.target instanceof Node && !rootRef.current?.contains(event.target)) setOpen(false);
    };
    document.addEventListener('pointerdown', onPointer);
    return () => document.removeEventListener('pointerdown', onPointer);
  }, [open]);

  function items(): HTMLElement[] {
    return Array.from(
      menuRef.current?.querySelectorAll<HTMLElement>('[role="menuitem"]:not([aria-disabled])') ??
        [],
    );
  }

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const list = items();
    const at = list.indexOf(document.activeElement as HTMLElement);
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      setOpen(false);
      triggerRef.current?.focus();
    } else if (event.key === 'ArrowDown') {
      event.preventDefault();
      list[(at + 1) % list.length]?.focus();
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      list[(at - 1 + list.length) % list.length]?.focus();
    } else if (event.key === 'Home') {
      event.preventDefault();
      list[0]?.focus();
    } else if (event.key === 'End') {
      event.preventDefault();
      list.at(-1)?.focus();
    } else if (event.key === 'Tab') {
      setOpen(false);
    }
  }

  function choose(action: MenuAction) {
    if (action.disabled) return;
    // Focus goes back to the button first, so a dialog that opens next returns focus here.
    setOpen(false);
    triggerRef.current?.focus();
    action.onSelect();
  }

  return (
    <div className="assets-menu" ref={rootRef}>
      <button
        ref={triggerRef}
        type="button"
        className="assets-icon-button"
        aria-label={label}
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        onClick={() => setOpen((current) => !current)}
      >
        <DotsThreeVertical aria-hidden="true" weight="bold" />
      </button>
      {open && (
        <div
          id={menuId}
          ref={menuRef}
          role="menu"
          tabIndex={-1}
          aria-label={label}
          className="assets-menu__list"
          onKeyDown={onKeyDown}
        >
          {actions.map((action) => (
            <button
              key={action.key}
              type="button"
              role="menuitem"
              className={
                action.danger ? 'assets-menu__item assets-menu__item--danger' : 'assets-menu__item'
              }
              aria-disabled={action.disabled || undefined}
              tabIndex={-1}
              onClick={() => choose(action)}
            >
              {action.icon}
              {action.note ? (
                <span className="assets-menu__noted">
                  {action.label} <small>{action.note}</small>
                </span>
              ) : (
                action.label
              )}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
