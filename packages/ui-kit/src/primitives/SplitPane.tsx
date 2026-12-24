import * as React from 'react';
import { cn } from '../lib/cn';
import { Tabs, type TabItem } from './Tabs';

export interface SplitPanePanel {
  id: string;
  label: React.ReactNode;
  content: React.ReactNode;
  minSize?: number | undefined;
  maxSize?: number | undefined;
  collapsible?: boolean | undefined;
  defaultCollapsed?: boolean | undefined;
  className?: string | undefined;
}

export interface SplitPaneProps extends React.HTMLAttributes<HTMLDivElement> {
  panels:
    | readonly [SplitPanePanel, SplitPanePanel]
    | readonly [SplitPanePanel, SplitPanePanel, SplitPanePanel];
  sizes?: readonly number[] | undefined;
  defaultSizes?: readonly number[] | undefined;
  onSizesChange?: ((sizes: number[]) => void) | undefined;
  minSize?: number | undefined;
  maxSize?: number | undefined;
  step?: number | undefined;
  mobileMode?: 'tabs' | 'stack' | undefined;
  resizeLabel?: ((leftPanel: SplitPanePanel, rightPanel: SplitPanePanel) => string) | undefined;
  collapseLabel?: ((panel: SplitPanePanel) => string) | undefined;
  expandLabel?: ((panel: SplitPanePanel) => string) | undefined;
  mobileTabsLabel?: string | undefined;
}

function initialSizesFor(
  count: number,
  defaultSizes: readonly number[] | undefined,
): number[] {
  if (defaultSizes !== undefined && defaultSizes.length === count) {
    return [...defaultSizes];
  }
  return count === 3 ? [25, 50, 25] : [50, 50];
}

function clampPair(
  current: readonly number[],
  leftIndex: number,
  targetLeft: number,
  leftMin: number,
  leftMax: number,
  rightMin: number,
  rightMax: number,
): number[] {
  const leftSize = current[leftIndex] ?? 0;
  const rightSize = current[leftIndex + 1] ?? 0;
  const pairTotal = leftSize + rightSize;

  const effectiveMin = Math.max(leftMin, pairTotal - rightMax);
  const effectiveMax = Math.min(leftMax, pairTotal - rightMin);
  const clampedLeft = Math.min(Math.max(targetLeft, effectiveMin), effectiveMax);
  const nextRight = pairTotal - clampedLeft;

  const next = [...current];
  next[leftIndex] = Math.round(clampedLeft * 100) / 100;
  next[leftIndex + 1] = Math.round(nextRight * 100) / 100;
  return next;
}

function CollapseChevron({ collapsed }: { collapsed: boolean }) {
  return (
    <svg
      viewBox="0 0 16 16"
      fill="none"
      aria-hidden="true"
      className={cn('h-3.5 w-3.5 transition-transform duration-[var(--dur-quick)]', collapsed && 'rotate-180')}
    >
      <path
        d="M10 3.5L5.5 8l4.5 4.5"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export function SplitPane({
  panels,
  sizes: controlledSizes,
  defaultSizes,
  onSizesChange,
  minSize = 15,
  maxSize = 85,
  step = 5,
  mobileMode = 'tabs',
  resizeLabel,
  collapseLabel,
  expandLabel,
  mobileTabsLabel,
  className,
  ...rest
}: SplitPaneProps): React.ReactElement {
  const containerRef = React.useRef<HTMLDivElement | null>(null);
  const [initialState] = React.useState(() => {
    const baseSizes = initialSizesFor(panels.length, defaultSizes);
    const collapsed: Record<string, boolean> = {};
    const prior: Record<string, number> = {};
    const adjusted = [...baseSizes];

    for (let i = 0; i < panels.length; i += 1) {
      const panel = panels[i];
      if (panel?.defaultCollapsed) {
        const siblingIndex = i < panels.length - 1 ? i + 1 : i - 1;
        const width = adjusted[i] ?? 0;
        collapsed[panel.id] = true;
        prior[panel.id] = width;
        adjusted[i] = 0;
        adjusted[siblingIndex] = (adjusted[siblingIndex] ?? 0) + width;
      }
    }
    return { adjusted, collapsed, prior };
  });

  const [uncontrolledSizes, setUncontrolledSizes] = React.useState<number[]>(
    () => initialState.adjusted,
  );
  const [collapsedMap, setCollapsedMap] = React.useState<Record<string, boolean>>(
    () => initialState.collapsed,
  );
  const priorSizesRef = React.useRef<Record<string, number>>(initialState.prior);

  const rawSizes =
    controlledSizes !== undefined && controlledSizes.length === panels.length
      ? [...controlledSizes]
      : uncontrolledSizes.length === panels.length
        ? uncontrolledSizes
        : initialSizesFor(panels.length, defaultSizes);

  const commitSizes = React.useCallback(
    (next: number[]) => {
      if (controlledSizes === undefined) {
        setUncontrolledSizes(next);
      }
      onSizesChange?.(next);
    },
    [controlledSizes, onSizesChange],
  );

  const boundsFor = (index: number): { min: number; max: number } => {
    const panel = panels[index];
    return {
      min: panel?.minSize ?? minSize,
      max: panel?.maxSize ?? maxSize,
    };
  };

  const resizePair = (leftIndex: number, targetLeft: number) => {
    const leftBounds = boundsFor(leftIndex);
    const rightBounds = boundsFor(leftIndex + 1);
    const next = clampPair(
      rawSizes,
      leftIndex,
      targetLeft,
      leftBounds.min,
      leftBounds.max,
      rightBounds.min,
      rightBounds.max,
    );
    commitSizes(next);
  };

  const handleToggleCollapse = (panelIndex: number) => {
    const panel = panels[panelIndex];
    if (!panel) return;
    const siblingIndex = panelIndex < panels.length - 1 ? panelIndex + 1 : panelIndex - 1;
    const isCollapsed = Boolean(collapsedMap[panel.id]);

    if (!isCollapsed) {
      const currentWidth = rawSizes[panelIndex] ?? 0;
      priorSizesRef.current[panel.id] = currentWidth;
      const next = [...rawSizes];
      next[panelIndex] = 0;
      next[siblingIndex] = (next[siblingIndex] ?? 0) + currentWidth;
      setCollapsedMap((prev) => ({ ...prev, [panel.id]: true }));
      commitSizes(next);
    } else {
      const restored = priorSizesRef.current[panel.id] ?? boundsFor(panelIndex).min;
      const siblingCurrent = rawSizes[siblingIndex] ?? 0;
      const siblingMin = boundsFor(siblingIndex).min;
      const granted = Math.min(restored, Math.max(0, siblingCurrent - siblingMin));
      const next = [...rawSizes];
      next[panelIndex] = granted;
      next[siblingIndex] = siblingCurrent - granted;
      setCollapsedMap((prev) => ({ ...prev, [panel.id]: false }));
      commitSizes(next);
    }
  };

  const startDrag = (leftIndex: number, startClientX: number) => {
    const container = containerRef.current;
    if (!container) return;
    const rect = container.getBoundingClientRect();
    if (rect.width <= 0) return;

    const startSizes = [...rawSizes];
    const startLeft = startSizes[leftIndex] ?? 0;
    const leftBounds = boundsFor(leftIndex);
    const rightBounds = boundsFor(leftIndex + 1);

    const onMove = (clientX: number) => {
      const deltaPercent = ((clientX - startClientX) / rect.width) * 100;
      const next = clampPair(
        startSizes,
        leftIndex,
        startLeft + deltaPercent,
        leftBounds.min,
        leftBounds.max,
        rightBounds.min,
        rightBounds.max,
      );
      commitSizes(next);
    };

    const handleMouseMove = (event: MouseEvent) => onMove(event.clientX);
    const handlePointerMove = (event: PointerEvent) => onMove(event.clientX);
    const cleanup = () => {
      window.removeEventListener('mousemove', handleMouseMove);
      window.removeEventListener('pointermove', handlePointerMove);
      window.removeEventListener('mouseup', cleanup);
      window.removeEventListener('pointerup', cleanup);
    };

    window.addEventListener('mousemove', handleMouseMove);
    window.addEventListener('pointermove', handlePointerMove);
    window.addEventListener('mouseup', cleanup);
    window.addEventListener('pointerup', cleanup);
  };

  const mobileTabItems: TabItem[] = panels.map((panel) => ({
    value: panel.id,
    label: panel.label,
    content: (
      <div className={cn('min-h-0 min-w-0 overflow-y-auto', panel.className)}>
        {panel.content}
      </div>
    ),
  }));

  return (
    <div className={cn('flex h-full min-h-0 min-w-0 w-full flex-col', className)} {...rest}>
      <div
        ref={containerRef}
        data-split-desktop=""
        className="hidden h-full min-h-0 min-w-0 w-full lg:flex"
      >
        {panels.map((panel, index) => {
          const isCollapsed = Boolean(collapsedMap[panel.id]);
          const sizePercent = rawSizes[index] ?? 0;
          const nextPanel = panels[index + 1];
          const leftBounds = boundsFor(index);
          const rightBounds = nextPanel ? boundsFor(index + 1) : undefined;
          const pairTotal = sizePercent + (rawSizes[index + 1] ?? 0);
          const effectiveMin =
            rightBounds !== undefined
              ? Math.max(leftBounds.min, pairTotal - rightBounds.max)
              : leftBounds.min;
          const effectiveMax =
            rightBounds !== undefined
              ? Math.min(leftBounds.max, pairTotal - rightBounds.min)
              : leftBounds.max;

          return (
            <React.Fragment key={panel.id}>
              <section
                data-split-pane={panel.id}
                style={isCollapsed ? undefined : { flexBasis: `${sizePercent}%` }}
                className={cn(
                  'min-h-0 min-w-0 overflow-y-auto',
                  isCollapsed
                    ? 'flex shrink-0 flex-col items-center border-r border-border-subtle bg-paper-2 py-2'
                    : 'flex flex-col grow-0 shrink-0',
                  panel.className,
                )}
              >
                {panel.collapsible ? (
                  <div
                    className={cn(
                      'flex shrink-0 items-center border-b border-border-subtle px-2 py-1.5',
                      isCollapsed ? 'justify-center border-b-0' : 'justify-between gap-2',
                    )}
                  >
                    {!isCollapsed ? (
                      <span className="truncate text-[length:var(--fs-xs)] font-semibold text-ink-3">
                        {panel.label}
                      </span>
                    ) : null}
                    <button
                      type="button"
                      aria-expanded={!isCollapsed}
                      aria-label={
                        isCollapsed
                          ? expandLabel?.(panel)
                          : collapseLabel?.(panel)
                      }
                      onClick={() => handleToggleCollapse(index)}
                      className="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-[var(--radius-sm)] text-ink-3 transition-colors duration-[var(--dur-quick)] hover:bg-chrome-hover hover:text-ink focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary"
                    >
                      <CollapseChevron collapsed={isCollapsed} />
                    </button>
                  </div>
                ) : null}
                {!isCollapsed ? (
                  <div className="min-h-0 min-w-0 flex-1 overflow-y-auto">{panel.content}</div>
                ) : null}
              </section>

              {nextPanel ? (
                <div
                  role="separator"
                  tabIndex={0}
                  aria-orientation="vertical"
                  aria-valuenow={Math.round(sizePercent)}
                  aria-valuemin={Math.round(effectiveMin)}
                  aria-valuemax={Math.round(effectiveMax)}
                  {...(resizeLabel !== undefined
                    ? { 'aria-label': resizeLabel(panel, nextPanel) }
                    : {})}
                  onMouseDown={(event) => {
                    event.preventDefault();
                    startDrag(index, event.clientX);
                  }}
                  onPointerDown={(event) => {
                    if (event.pointerType === 'mouse') return;
                    startDrag(index, event.clientX);
                  }}
                  onKeyDown={(event) => {
                    if (event.key === 'ArrowRight') {
                      event.preventDefault();
                      resizePair(index, sizePercent + step);
                    } else if (event.key === 'ArrowLeft') {
                      event.preventDefault();
                      resizePair(index, sizePercent - step);
                    } else if (event.key === 'Home') {
                      event.preventDefault();
                      resizePair(index, effectiveMin);
                    } else if (event.key === 'End') {
                      event.preventDefault();
                      resizePair(index, effectiveMax);
                    }
                  }}
                  className="group relative flex w-2 shrink-0 cursor-col-resize select-none items-center justify-center bg-transparent transition-colors duration-[var(--dur-quick)] hover:bg-chrome-hover focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-primary"
                >
                  <span
                    aria-hidden="true"
                    className="h-8 w-0.5 rounded-[var(--radius-full)] bg-border-subtle transition-colors duration-[var(--dur-quick)] group-hover:bg-primary group-focus-visible:bg-primary"
                  />
                </div>
              ) : null}
            </React.Fragment>
          );
        })}
      </div>

      <div
        data-split-mobile=""
        className="flex h-full min-h-0 min-w-0 w-full flex-col gap-3 lg:hidden"
      >
        {mobileMode === 'tabs' ? (
          <Tabs
            variant="segmented"
            items={mobileTabItems}
            {...(mobileTabsLabel !== undefined ? { listLabel: mobileTabsLabel } : {})}
            className="min-h-0 flex-1"
            panelClassName="min-h-0 flex-1 overflow-y-auto"
          />
        ) : (
          panels.map((panel) => (
            <section
              key={panel.id}
              className={cn(
                'flex min-h-0 min-w-0 flex-col gap-2 rounded-[var(--radius-lg)] border border-card-edge bg-paper-2 p-3',
                panel.className,
              )}
            >
              <h2 className="text-[length:var(--fs-sm)] font-semibold text-ink-2">{panel.label}</h2>
              <div className="min-h-0 min-w-0 overflow-y-auto">{panel.content}</div>
            </section>
          ))
        )}
      </div>
    </div>
  );
}
