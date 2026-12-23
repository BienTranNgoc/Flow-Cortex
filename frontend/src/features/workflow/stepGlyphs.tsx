import type { ReactNode } from 'react';
import type { StepState } from './stepDisplay';

function Glyph({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <svg
      className="pipeline-glyph"
      viewBox="0 0 16 16"
      width="16"
      height="16"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.5"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {children}
    </svg>
  );
}

const STATUS_PATHS: Record<StepState, ReactNode> = {
  pending: <circle cx="8" cy="8" r="5.5" />,
  waiting: (
    <>
      <circle cx="8" cy="8" r="5.5" />
      <path d="M8 4.5V8l2.2 1.4" />
    </>
  ),
  running: (
    <>
      <circle cx="8" cy="8" r="5.5" strokeDasharray="3 2.5" />
      <circle cx="8" cy="8" r="1.5" fill="currentColor" />
    </>
  ),
  completed: <path d="M3.5 8.5l3 3 6-7" />,
  error: <path d="M4 4l8 8M12 4l-8 8" />,
  stopped: (
    <>
      <circle cx="8" cy="8" r="5.5" />
      <rect x="6" y="6" width="4" height="4" fill="currentColor" stroke="none" />
    </>
  ),
  skipped: (
    <>
      <circle cx="8" cy="8" r="5.5" />
      <path d="M5 8h6" />
    </>
  ),
  'needs-you': (
    <path d="M6 14V7.5M6 7.5V3.5M8.5 7V2.5M11 7.5V4M6 9.5L4.5 8a1 1 0 0 0-1.5 1.3L6 14h4.5c1.4 0 2.5-1.1 2.5-2.5V7.5" />
  ),
};

/** The status icon: a shape per state, so state never rests on colour alone. */
export function StatusGlyph({ state }: Readonly<{ state: StepState }>) {
  return <Glyph>{STATUS_PATHS[state]}</Glyph>;
}

const TYPE_PATHS: Record<string, ReactNode> = {
  probe: (
    <>
      <circle cx="7" cy="7" r="4" />
      <path d="M10 10l3.5 3.5" />
    </>
  ),
  extract_audio: <path d="M2 8h1.5M5 5v6M8 3v10M11 6v4M14 7.5v1" />,
  transcribe: (
    <>
      <path d="M2 6v4M4.5 4v8M7 6v4" />
      <path d="M9.5 5h4.5M9.5 8h4.5M9.5 11h3" />
    </>
  ),
  compose_sales_dub: (
    <>
      <rect x="2" y="2.5" width="12" height="7.5" rx="1.5" />
      <path d="M7 4.5l3 1.7-3 1.7V4.5z" fill="currentColor" stroke="none" />
      <path d="M3 13h1.5M6.5 12v2M9 11.5v3M11.5 12.5v1M13.5 13h.5" />
    </>
  ),
  APPROVAL_CHECKPOINT: <path d="M8 2l5 2v4c0 3-2 5-5 6-3-1-5-3-5-6V4l5-2z" />,
  generate_script: (
    <>
      <rect x="3" y="2" width="10" height="12" rx="1.5" />
      <path d="M5.5 5.5h5M5.5 8h5M5.5 10.5h3" />
    </>
  ),
  evaluate_cv: (
    <>
      <rect x="3" y="2" width="10" height="12" rx="1.5" />
      <path d="M5.5 5.5h5M5.5 8h3M5.5 10.5l1.5 1.5 3-3" />
    </>
  ),
  recommend_jobs: (
    <>
      <rect x="2.5" y="5" width="11" height="8.5" rx="1.5" />
      <path d="M6 5V3.5A1.5 1.5 0 0 1 7.5 2h1A1.5 1.5 0 0 1 10 3.5V5" />
    </>
  ),
  generate_storyboard: (
    <>
      <rect x="2" y="3" width="5" height="10" rx="1" />
      <rect x="9" y="3" width="5" height="10" rx="1" />
    </>
  ),
  generate_speech: (
    <>
      <rect x="6" y="2" width="4" height="7" rx="2" />
      <path d="M4 7.5a4 4 0 0 0 8 0M8 11.5v2.5M5.5 14h5" />
    </>
  ),
  generate_video: (
    <>
      <rect x="2" y="4" width="8.5" height="8" rx="1.5" />
      <path d="M10.5 6.8l3.5-1.8v6l-3.5-1.8" />
    </>
  ),
  render_video: (
    <>
      <rect x="2" y="2.5" width="12" height="11" rx="1.5" />
      <path d="M6.5 5.8l4 2.2-4 2.2V5.8z" fill="currentColor" stroke="none" />
    </>
  ),
  'qa.review': (
    <>
      <path d="M5.5 6a2.5 2.5 0 1 1 3.7 2.2c-.8.5-1.2 1-1.2 1.8" />
      <path d="M8 13h.01" />
    </>
  ),
};

/** The step-type icon; a type without a drawing gets a plain dot. */
export function TypeGlyph({ type }: Readonly<{ type: string | undefined }>) {
  return (
    <Glyph>{TYPE_PATHS[type ?? ''] ?? <circle cx="8" cy="8" r="2" fill="currentColor" />}</Glyph>
  );
}
