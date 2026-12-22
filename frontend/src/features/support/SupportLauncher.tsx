import { X } from '@phosphor-icons/react';
import { forwardRef, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  clampSupportLauncherY,
  getSupportLauncherY,
  setSupportLauncherY,
} from './supportLauncherPrefs';
import './requests.css';

interface SupportLauncherProps {
  expanded: boolean;
  /** An admin reply waits unopened. */
  unread: boolean;
  /** Id of the panel while it is rendered. */
  controls: string | undefined;
  onClick: () => void;
  onHide?: () => void;
}

function HeadsetMascot() {
  return (
    <svg
      className="support-mascot"
      width="46"
      height="46"
      viewBox="0 0 56 56"
      aria-hidden="true"
      focusable="false"
    >
      <path
        d="M10.5 29C10.5 14.5 18 8.5 28 8.5S45.5 14.5 45.5 29"
        stroke="var(--nodi-ink)"
        strokeWidth="5.2"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="support-mascot__headset"
        d="M10.5 29C10.5 14.5 18 8.5 28 8.5S45.5 14.5 45.5 29"
        strokeWidth="2.8"
        fill="none"
        strokeLinecap="round"
      />
      <path
        className="support-mascot__body"
        d="M12 37.5C12 22 18.8 14.5 28 14.5C37.2 14.5 44 22 44 37.5Q40 42 36 38.4Q32 42 28 38.4Q24 42 20 38.4Q16 42 12 37.5Z"
        strokeWidth="2.4"
        strokeLinejoin="round"
      />
      <path
        d="M16.5 26Q18.8 19.2 24.5 17.6"
        fill="none"
        stroke="var(--nodi-eye)"
        strokeWidth="2.4"
        strokeLinecap="round"
        opacity="0.88"
      />
      <circle cx="17.5" cy="33.5" r="1.7" fill="var(--nodi-cheek, #5174ff)" opacity="0.85" />
      <circle className="support-mascot__eye" cx="23.2" cy="27.8" r="4.5" strokeWidth="1.9" />
      <circle className="support-mascot__eye" cx="32.8" cy="27.8" r="4.5" strokeWidth="1.9" />
      <circle className="support-mascot__pupil" cx="23.8" cy="28.2" r="2.2" />
      <circle className="support-mascot__pupil" cx="32.2" cy="28.2" r="2.2" />
      <circle cx="22.8" cy="27.1" r="0.9" fill="var(--nodi-eye)" />
      <circle cx="31.2" cy="27.1" r="0.9" fill="var(--nodi-eye)" />
      <path
        d="M25.6 33.8Q28 36 30.4 33.8"
        fill="none"
        stroke="var(--nodi-ink)"
        strokeWidth="1.9"
        strokeLinecap="round"
      />
      <path
        className="support-mascot__earcup"
        d="M12.2 24.5C8.6 24.5 7 27 7 30.2C7 33.4 8.6 35.8 12.2 35.8Z"
        strokeWidth="1.8"
        strokeLinejoin="round"
      />
      <path
        className="support-mascot__earcup"
        d="M43.8 24.5C47.4 24.5 49 27 49 30.2C49 33.4 47.4 35.8 43.8 35.8Z"
        strokeWidth="1.8"
        strokeLinejoin="round"
      />
      <path
        d="M46.2 34.8C45.2 39.2 41.4 41.4 36.2 41.4"
        fill="none"
        stroke="var(--nodi-ink)"
        strokeWidth="2.2"
        strokeLinecap="round"
      />
      <rect
        className="support-mascot__earcup"
        x="31.8"
        y="39.6"
        width="5.2"
        height="3.4"
        rx="1.7"
        strokeWidth="1.5"
      />
    </svg>
  );
}

/** Compact icon-only floating help launcher; drags vertically and snaps to the right edge. */
export const SupportLauncher = forwardRef<HTMLButtonElement, SupportLauncherProps>(
  function SupportLauncher({ expanded, unread, controls, onClick, onHide }, ref) {
    const { t } = useTranslation();
    const [topY, setTopY] = useState<number | null>(() => {
      const saved = getSupportLauncherY();
      return saved === null ? null : clampSupportLauncherY(saved, window.innerHeight);
    });
    const dragRef = useRef<{ startY: number; startTop: number; moved: boolean } | null>(null);
    const suppressClickRef = useRef(false);
    const suppressTimerRef = useRef<number | null>(null);

    useEffect(() => {
      const onResize = () => {
        setTopY((prev) => (prev === null ? null : clampSupportLauncherY(prev, window.innerHeight)));
      };
      window.addEventListener('resize', onResize);
      return () => {
        window.removeEventListener('resize', onResize);
        if (suppressTimerRef.current !== null) window.clearTimeout(suppressTimerRef.current);
      };
    }, []);

    const onPointerDown = (event: React.PointerEvent<HTMLButtonElement>) => {
      if (event.button !== 0) return;
      suppressClickRef.current = false;
      if (suppressTimerRef.current !== null) {
        window.clearTimeout(suppressTimerRef.current);
        suppressTimerRef.current = null;
      }
      const rect = event.currentTarget.getBoundingClientRect();
      dragRef.current = { startY: event.clientY, startTop: rect.top, moved: false };
      event.currentTarget.setPointerCapture?.(event.pointerId);
    };

    const onPointerMove = (event: React.PointerEvent<HTMLButtonElement>) => {
      const drag = dragRef.current;
      if (!drag) return;
      const delta = event.clientY - drag.startY;
      if (!drag.moved && Math.abs(delta) < 5) return;
      drag.moved = true;
      setTopY(clampSupportLauncherY(drag.startTop + delta, window.innerHeight));
    };

    const onPointerUp = (event: React.PointerEvent<HTMLButtonElement>) => {
      const drag = dragRef.current;
      if (!drag) return;
      dragRef.current = null;
      event.currentTarget.releasePointerCapture?.(event.pointerId);
      if (drag.moved) {
        suppressClickRef.current = true;
        suppressTimerRef.current = window.setTimeout(() => {
          suppressClickRef.current = false;
          suppressTimerRef.current = null;
        }, 0);
        const finalY = clampSupportLauncherY(
          drag.startTop + (event.clientY - drag.startY),
          window.innerHeight,
        );
        setTopY(finalY);
        setSupportLauncherY(finalY);
      }
    };

    const onPointerCancel = (event: React.PointerEvent<HTMLButtonElement>) => {
      if (!dragRef.current) return;
      dragRef.current = null;
      event.currentTarget.releasePointerCapture?.(event.pointerId);
    };

    const handleClick = () => {
      if (suppressClickRef.current) {
        suppressClickRef.current = false;
        return;
      }
      onClick();
    };

    const style = topY === null ? undefined : { top: `${topY}px`, bottom: 'auto' };

    return (
      <div className="support-launcher-wrap" style={style}>
        <button
          ref={ref}
          type="button"
          className="support-launcher"
          title={t('support.launcher.label')}
          aria-label={
            unread
              ? `${t('support.launcher.label')}. ${t('support.launcher.unread')}`
              : t('support.launcher.label')
          }
          aria-expanded={expanded}
          aria-controls={controls}
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerUp}
          onPointerCancel={onPointerCancel}
          onClick={handleClick}
        >
          <HeadsetMascot />
          {unread && <span className="support-launcher__dot" aria-hidden="true" />}
        </button>
        {onHide && !expanded && (
          <button
            type="button"
            className="support-launcher__hide"
            aria-label={t('common.userMenu.hideSupportButton')}
            onClick={onHide}
          >
            <X size={10} weight="bold" aria-hidden="true" />
          </button>
        )}
      </div>
    );
  },
);
