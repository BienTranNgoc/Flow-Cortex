import type { ReactNode } from 'react';
import { cn } from '../lib/cn';
import { Button, ButtonLink } from './Button';
import type { LinkTarget } from './linkTarget';
import './StateView.css';

/** The way on: a link when it has `href` or `to`, a button otherwise. */
export interface StateViewAction extends LinkTarget {
  readonly label: string;
  readonly onClick?: (() => void) | undefined;
  readonly loading?: boolean | undefined;
}

export interface StateViewProps {
  /** `error` is announced at once; `noMatch` is the empty result of a search or filter. */
  readonly kind: 'empty' | 'noMatch' | 'error';
  readonly title: string;
  readonly body?: ReactNode;
  readonly icon?: ReactNode;
  readonly action?: StateViewAction | undefined;
  readonly className?: string | undefined;
}

function Action({ label, onClick, loading, as, href, to }: Readonly<StateViewAction>) {
  if (href !== undefined || to !== undefined) {
    return (
      <ButtonLink size="sm" as={as} href={href} to={to}>
        {label}
      </ButtonLink>
    );
  }
  return (
    <Button size="sm" loading={loading} onClick={() => onClick?.()}>
      {label}
    </Button>
  );
}

/** Says why there is no content and offers one way on. */
export function StateView({
  kind,
  title,
  body,
  icon,
  action,
  className,
}: Readonly<StateViewProps>) {
  return (
    <div
      className={cn('fc-state', `fc-state--${kind}`, className)}
      role={kind === 'error' ? 'alert' : undefined}
    >
      {icon && (
        <div className="fc-state__icon" aria-hidden="true">
          {icon}
        </div>
      )}
      <div className="fc-state__text">
        <p className="fc-state__title">{title}</p>
        {body && <div className="fc-state__body">{body}</div>}
      </div>
      {action && <Action {...action} />}
    </div>
  );
}
