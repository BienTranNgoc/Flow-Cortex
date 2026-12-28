import { useEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';

export interface FilmOption {
  readonly value: string;
  readonly label: string;
  readonly art: ReactNode;
  readonly badge?: string;
}

interface FilmChoiceProps {
  /** The name of the list, such as «Style». */
  readonly name: string;
  /** The button's name for a screen reader; it says what is chosen. */
  readonly buttonLabel: string;
  /** What the button shows of the choice. */
  readonly buttonText: string;
  readonly options: readonly FilmOption[];
  readonly value: string;
  readonly onChange: (value: string) => void;
}

const STEPS: Readonly<Record<string, number>> = {
  ArrowRight: 1,
  ArrowDown: 1,
  ArrowLeft: -1,
  ArrowUp: -1,
};

/**
 * A button that shows the choice and opens picture tiles. Arrow keys move between the tiles without
 * choosing, so that the list stays open until one is picked.
 */
export function FilmChoice({
  name,
  buttonLabel,
  buttonText,
  options,
  value,
  onChange,
}: Readonly<FilmChoiceProps>) {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return undefined;
    list.current?.querySelector<HTMLElement>('[aria-checked="true"]')?.focus();
    const outside = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', outside);
    return () => document.removeEventListener('pointerdown', outside);
  }, [open]);

  const close = () => {
    setOpen(false);
    button.current?.focus();
  };

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (!open) return;
    if (event.key === 'Escape') {
      event.preventDefault();
      close();
      return;
    }
    const tiles = [...(list.current?.querySelectorAll<HTMLElement>('[role="radio"]') ?? [])];
    const at = tiles.indexOf(document.activeElement as HTMLElement);
    const step = STEPS[event.key];
    let next: number | undefined;
    // From the button, which is no tile, the first or the last one follows.
    if (step !== undefined) {
      next = (Math.max(at, step > 0 ? -1 : 0) + step + tiles.length) % tiles.length;
    }
    if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = tiles.length - 1;
    if (next === undefined) return;
    event.preventDefault();
    tiles[next]?.focus();
  };

  return (
    <div
      ref={root}
      className="film-choice"
      onKeyDown={onKeyDown}
      onBlur={(event) => {
        // Tabbing out closes the list; a press on nothing focusable is left to the pointer handler.
        const next = event.relatedTarget;
        if (next && !event.currentTarget.contains(next)) setOpen(false);
      }}
    >
      <button
        ref={button}
        type="button"
        className="cortex-btn cortex-btn--secondary film-btn"
        aria-label={buttonLabel}
        aria-expanded={open}
        onClick={() => setOpen((was) => !was)}
      >
        {buttonText}
      </button>
      {open && (
        <div ref={list} className="film-tiles" role="radiogroup" aria-label={name}>
          {options.map((option) => (
            <button
              key={option.value}
              type="button"
              role="radio"
              aria-checked={option.value === value}
              tabIndex={option.value === value ? 0 : -1}
              className="film-tile"
              onClick={() => {
                onChange(option.value);
                close();
              }}
            >
              {option.art}
              <span>{option.label}</span>
              {option.badge && <span className="film-chip">{option.badge}</span>}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
