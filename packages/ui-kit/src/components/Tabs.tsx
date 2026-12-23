import { useId, useRef, type KeyboardEvent, type ReactNode } from 'react';
import { cn } from '../lib/cn';
import './Tabs.css';

export interface TabItem<Value extends string = string> {
  readonly value: Value;
  readonly label: string;
  readonly count?: number | undefined;
  readonly disabled?: boolean | undefined;
}

export interface TabsProps<Value extends string = string> {
  /** Names the group of tabs. */
  readonly label: string;
  readonly items: readonly TabItem<Value>[];
  readonly value: Value;
  readonly onChange: (value: Value) => void;
  readonly variant?: 'line' | 'segment' | undefined;
  /** The content of the selected tab. */
  readonly children: ReactNode;
  readonly className?: string | undefined;
}

/** Position to move to among `count` tabs, or -1 when the key does not move. */
function nextPosition(key: string, position: number, count: number): number {
  switch (key) {
    case 'ArrowRight':
      return (position + 1) % count;
    case 'ArrowLeft':
      return (position - 1 + count) % count;
    case 'Home':
      return 0;
    case 'End':
      return count - 1;
    default:
      return -1;
  }
}

/** Tabs that swap the panel below them; the arrow keys, Home and End select as they move. */
export function Tabs<Value extends string>({
  label,
  items,
  value,
  onChange,
  variant = 'line',
  children,
  className,
}: Readonly<TabsProps<Value>>) {
  const baseId = useId();
  const panelId = `${baseId}panel`;
  const tabId = (tab: Value) => `${baseId}tab-${items.findIndex((item) => item.value === tab)}`;
  const buttons = useRef(new Map<Value, HTMLButtonElement>());

  const enabled = items.filter((item) => !item.disabled);
  const tabStop = (enabled.find((item) => item.value === value) ?? enabled[0])?.value;

  const handleKeyDown = (event: KeyboardEvent<HTMLButtonElement>, from: Value) => {
    // Alt with an arrow is the browser's back and forward.
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    const position = enabled.findIndex((item) => item.value === from);
    const target = enabled[nextPosition(event.key, position, enabled.length)];
    if (!target) return;
    event.preventDefault();
    buttons.current.get(target.value)?.focus();
    if (target.value !== value) onChange(target.value);
  };

  return (
    <div className={cn('fc-tabs', `fc-tabs--${variant}`, className)}>
      <div className="fc-tabs__list" role="tablist" aria-label={label}>
        {items.map((item) => {
          const selected = item.value === value;
          return (
            <button
              key={item.value}
              ref={(button) => {
                if (button) buttons.current.set(item.value, button);
                else buttons.current.delete(item.value);
              }}
              type="button"
              role="tab"
              id={tabId(item.value)}
              className="fc-tabs__tab"
              aria-selected={selected}
              aria-controls={selected ? panelId : undefined}
              tabIndex={item.value === tabStop ? 0 : -1}
              disabled={item.disabled}
              onClick={() => {
                if (!selected) onChange(item.value);
              }}
              onKeyDown={(event) => handleKeyDown(event, item.value)}
            >
              {item.label}
              {item.count !== undefined && <span className="fc-tabs__count"> {item.count}</span>}
            </button>
          );
        })}
      </div>
      <div className="fc-tabs__panel" role="tabpanel" id={panelId} aria-labelledby={tabId(value)}>
        {children}
      </div>
    </div>
  );
}
