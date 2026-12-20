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
      width="42"
      height="42"
      viewBox="0 0 56 56"
      aria-hidden="true"
      focusable="false"
    >
      <path
        className="support-mascot__body"
        d="M12 34C12 21 19 13 28 13S44 21 44 34Q41 37 38.5 34Q36 37 33.3 34Q30.6 37 28 34Q25.4 37 22.7 34Q20 37 17.5 34Q15 37 12 34Z"
        strokeWidth="2.4"
        strokeLinejoin="round"
      />
      <circle className="support-mascot__eye" cx="23" cy="25" r="4.4" strokeWidth="1.8" />
      <circle className="support-mascot__eye" cx="33" cy="25" r="4.4" strokeWidth="1.8" />
      <circle className="support-mascot__pupil" cx="22.4" cy="25.6" r="2" />
      <circle className="support-mascot__pupil" cx="32.4" cy="25.6" r="2" />
      <path
        className="support-mascot__headset"
        d="M10 27C10 15 46 15 46 27"
        strokeWidth="3.4"
        fill="none"
        strokeLinecap="round"
      />
      <rect
        className="support-mascot__earcup"
        x="6.5"
        y="24"
        width="6"
        height="10"
        rx="2.6"
        strokeWidth="1.6"
      />
      <rect
        className="support-mascot__earcup"
        x="43.5"
        y="24"
        width="6"
        height="10"
        rx="2.6"
        strokeWidth="1.6"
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
