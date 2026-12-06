export type ShortcutAction =
  'add' | 'duplicate' | 'delete' | 'moveUp' | 'moveDown' | 'undo' | 'redo' | 'help' | 'save';

/** Display keys of every shortcut, in the order the help dialog lists them. */
export const SHORTCUTS: readonly { readonly action: ShortcutAction; readonly keys: string }[] = [
  { action: 'add', keys: 'N' },
  { action: 'duplicate', keys: 'D' },
  { action: 'delete', keys: 'Delete' },
  { action: 'moveUp', keys: 'Alt + ↑' },
  { action: 'moveDown', keys: 'Alt + ↓' },
  { action: 'undo', keys: 'Ctrl/Cmd + Z' },
  { action: 'redo', keys: 'Ctrl/Cmd + Shift + Z' },
  { action: 'help', keys: '?' },
  { action: 'save', keys: 'Ctrl/Cmd + S' },
];

type KeyLike = Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'metaKey' | 'shiftKey' | 'altKey'>;

/** A control the owner types into, or a dialog: single-letter shortcuts must leave both alone. */
export function isTypingTarget(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) return false;
  return Boolean(
    target.closest('input, textarea, select, [contenteditable=""], [contenteditable="true"]') ||
    target.closest('dialog, [role="dialog"]'),
  );
}

/** The shortcut a key press means, or null. Ctrl/Cmd+S is told apart so the page can bind it anywhere. */
export function shortcutOf(event: KeyLike): ShortcutAction | null {
  if (event.ctrlKey || event.metaKey) return commandShortcut(event);
  if (event.altKey) return altShortcut(event);
  return plainShortcut(event);
}

function commandShortcut(event: KeyLike): ShortcutAction | null {
  if (event.altKey) return null;
  const key = event.key.toLowerCase();
  if (key === 's' && !event.shiftKey) return 'save';
  if (key === 'z') return event.shiftKey ? 'redo' : 'undo';
  if (key === 'y' && event.ctrlKey && !event.shiftKey) return 'redo';
  return null;
}

function altShortcut(event: KeyLike): ShortcutAction | null {
  if (event.key === 'ArrowUp') return 'moveUp';
  if (event.key === 'ArrowDown') return 'moveDown';
  return null;
}

const PLAIN_LETTERS: Readonly<Record<string, ShortcutAction>> = { n: 'add', d: 'duplicate' };

function plainShortcut(event: KeyLike): ShortcutAction | null {
  if (event.key === 'Delete') return 'delete';
  if (event.key === '?') return 'help';
  return event.shiftKey ? null : (PLAIN_LETTERS[event.key.toLowerCase()] ?? null);
}
