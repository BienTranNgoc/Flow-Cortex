import type { ReactNode } from 'react';

interface BusyRegionProps {
  /** The existing loading string: heard by assistive technology, never shown. */
  readonly label: string;
  readonly className?: string;
  readonly children: ReactNode;
}

/** The region that holds Skeleton placeholders: marked busy, with the loading string kept for screen readers. */
export function BusyRegion({ label, className, children }: Readonly<BusyRegionProps>) {
  return (
    <div role="status" aria-busy="true" className={className}>
      <span className="visually-hidden">{label}</span>
      {children}
    </div>
  );
}
