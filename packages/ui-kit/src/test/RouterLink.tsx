import { forwardRef, type ComponentPropsWithoutRef } from 'react';

interface RouterLinkProps extends Omit<ComponentPropsWithoutRef<'a'>, 'href'> {
  readonly to: string;
}

/** Stands in for an app's router link: takes `to` and works out the address itself. */
export const RouterLink = forwardRef<HTMLAnchorElement, RouterLinkProps>(function RouterLink(
  { to, children, ...rest },
  ref,
) {
  return (
    <a {...rest} ref={ref} href={`/app${to}`}>
      {children}
    </a>
  );
});
