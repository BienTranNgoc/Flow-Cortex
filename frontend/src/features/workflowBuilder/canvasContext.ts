import { createContext, useContext } from 'react';
import type { ProblemKind } from '@flow-cortex/api-client';

/** What a node shows, kept outside the React Flow node objects so a refetch never replaces them. */
export interface NodeInfo {
  readonly order: number;
  readonly name: string;
  readonly typeLabel: string;
  readonly remote: boolean;
  /** The accessible name: built from the current language every render. */
  readonly label: string;
  readonly problems: readonly ProblemKind[];
}

export interface CanvasContextValue {
  readonly info: ReadonlyMap<string, NodeInfo>;
  readonly selectedId: string | null;
  /** The one node in the tab order (roving tabindex). */
  readonly tabStopId: string | null;
  readonly onSelect: (stepId: string) => void;
  /** Focus landed on a node: it becomes the tab stop. */
  readonly onActivate: (stepId: string) => void;
  /** Keyboard focus brings its node whole into the canvas. */
  readonly reveal: (stepId: string) => void;
  /** Opens the palette to add a step that takes `position`. */
  readonly onInsert: (position: number) => void;
  /** Adds a copy of the step right after it. */
  readonly onDuplicate: (stepId: string) => void;
}

export const CanvasContext = createContext<CanvasContextValue | null>(null);

export function useCanvasContext(): CanvasContextValue {
  const context = useContext(CanvasContext);
  if (!context) throw new Error('Canvas nodes render inside a BuilderCanvas.');
  return context;
}
