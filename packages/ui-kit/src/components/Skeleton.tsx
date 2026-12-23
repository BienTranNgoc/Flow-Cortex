import { cn } from '../lib/cn';
import './Skeleton.css';

export interface SkeletonProps {
  readonly shape: 'text' | 'row' | 'card';
  readonly count?: number | undefined;
  readonly className?: string | undefined;
}

const PARTS = {
  text: ['line'],
  row: ['title', 'line'],
  card: ['media', 'title', 'line'],
} as const;

/**
 * Placeholders shaped like the content they stand in for. They are hidden from assistive
 * technology: the region that holds them carries `aria-busy`.
 */
export function Skeleton({ shape, count = 1, className }: Readonly<SkeletonProps>) {
  return (
    <>
      {Array.from({ length: count }, (_, index) => (
        <div
          key={index}
          className={cn('fc-skeleton', `fc-skeleton--${shape}`, className)}
          aria-hidden="true"
        >
          {PARTS[shape].map((part) => (
            <div key={part} className={`fc-skeleton__part fc-skeleton__part--${part}`} />
          ))}
        </div>
      ))}
    </>
  );
}
