import * as React from 'react';
import { Tabs as BaseTabs } from '@base-ui/react/tabs';
import { cva } from 'class-variance-authority';
import { cn } from '../lib/cn';

export type TabsVariant = 'underline' | 'pill' | 'segmented';

export interface TabItem {
  value: string;
  label: React.ReactNode;
  content?: React.ReactNode;
  disabled?: boolean | undefined;
  icon?: React.ReactNode;
  badge?: React.ReactNode;
}

export interface TabsRootProps
  extends Omit<React.HTMLAttributes<HTMLDivElement>, 'defaultValue'> {
  variant?: TabsVariant | undefined;
  value?: string | undefined;
  defaultValue?: string | undefined;
  onValueChange?: ((value: string) => void) | undefined;
}

export interface TabsListProps extends React.HTMLAttributes<HTMLDivElement> {
  activateOnFocus?: boolean | undefined;
  loopFocus?: boolean | undefined;
}

export interface TabsTabProps extends Omit<React.ButtonHTMLAttributes<HTMLButtonElement>, 'value'> {
  value: string;
  disabled?: boolean | undefined;
}

export interface TabsPanelProps extends React.HTMLAttributes<HTMLDivElement> {
  value: string;
  keepMounted?: boolean | undefined;
}

export interface TabsProps extends Omit<TabsRootProps, 'children'> {
  items?: readonly TabItem[] | undefined;
  activateOnFocus?: boolean | undefined;
  loopFocus?: boolean | undefined;
  keepMounted?: boolean | undefined;
  listClassName?: string | undefined;
  panelClassName?: string | undefined;
  listLabel?: string | undefined;
  children?: React.ReactNode;
}

const TabsVariantContext = React.createContext<TabsVariant>('underline');

const tabsListVariants = cva('flex flex-wrap items-center', {
  variants: {
    variant: {
      underline: 'gap-1 border-b border-border-subtle',
      pill: 'gap-1.5',
      segmented: 'inline-flex gap-1 rounded-[var(--radius-md)] border border-border-subtle bg-paper-3 p-1',
    },
  },
  defaultVariants: {
    variant: 'underline',
  },
});

const tabsTabVariants = cva(
  [
    'inline-flex min-h-[var(--control-h-sm)] cursor-pointer select-none items-center justify-center gap-1.5 text-[length:var(--fs-sm)] font-medium transition-colors duration-[var(--dur-quick)]',
    'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
    'data-[disabled]:cursor-not-allowed data-[disabled]:text-ink-4',
  ],
  {
    variants: {
      variant: {
        underline:
          '-mb-px border-b-2 border-transparent px-3 py-2 text-ink-4 hover:text-ink data-[active]:border-primary data-[active]:text-primary-ink',
        pill: 'rounded-[var(--radius-pill)] px-3.5 py-1.5 text-ink-3 hover:bg-chrome-hover hover:text-ink data-[active]:bg-primary-soft data-[active]:text-primary-ink',
        segmented:
          'rounded-[var(--radius-sm)] px-3 py-1.5 text-ink-3 hover:text-ink data-[active]:bg-paper-2 data-[active]:text-ink data-[active]:shadow-sm',
      },
    },
    defaultVariants: {
      variant: 'underline',
    },
  },
);

export function TabsRoot({
  variant = 'underline',
  value,
  defaultValue,
  onValueChange,
  className,
  children,
  ...rest
}: TabsRootProps): React.ReactElement {
  return (
    <TabsVariantContext.Provider value={variant}>
      <BaseTabs.Root
        {...(value !== undefined ? { value } : {})}
        {...(defaultValue !== undefined ? { defaultValue } : {})}
        {...(onValueChange !== undefined
          ? {
              onValueChange: (next) => {
                if (typeof next === 'string') {
                  onValueChange(next);
                }
              },
            }
          : {})}
        className={cn('flex flex-col gap-3', className)}
        {...rest}
      >
        {children}
      </BaseTabs.Root>
    </TabsVariantContext.Provider>
  );
}

export function TabsList({
  activateOnFocus = true,
  loopFocus = true,
  className,
  children,
  ...rest
}: TabsListProps): React.ReactElement {
  const variant = React.useContext(TabsVariantContext);

  return (
    <BaseTabs.List
      activateOnFocus={activateOnFocus}
      loopFocus={loopFocus}
      className={cn(tabsListVariants({ variant }), className)}
      {...rest}
    >
      {children}
    </BaseTabs.List>
  );
}

export function TabsTab({
  value,
  disabled = false,
  className,
  children,
  ...rest
}: TabsTabProps): React.ReactElement {
  const variant = React.useContext(TabsVariantContext);

  return (
    <BaseTabs.Tab
      value={value}
      disabled={disabled}
      className={cn(tabsTabVariants({ variant }), className)}
      {...rest}
    >
      {children}
    </BaseTabs.Tab>
  );
}

export function TabsPanel({
  value,
  keepMounted = false,
  className,
  children,
  ...rest
}: TabsPanelProps): React.ReactElement {
  return (
    <BaseTabs.Panel
      value={value}
      keepMounted={keepMounted}
      className={cn(
        'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
        className,
      )}
      {...rest}
    >
      {children}
    </BaseTabs.Panel>
  );
}

export function Tabs({
  items,
  variant = 'underline',
  value,
  defaultValue,
  onValueChange,
  activateOnFocus = true,
  loopFocus = true,
  keepMounted = false,
  listClassName,
  panelClassName,
  listLabel,
  className,
  children,
  ...rest
}: TabsProps): React.ReactElement {
  const firstEnabledValue = items?.find((item) => !item.disabled)?.value;
  const resolvedDefaultValue = defaultValue ?? (value === undefined ? firstEnabledValue : undefined);

  return (
    <TabsRoot
      variant={variant}
      {...(value !== undefined ? { value } : {})}
      {...(resolvedDefaultValue !== undefined ? { defaultValue: resolvedDefaultValue } : {})}
      {...(onValueChange !== undefined ? { onValueChange } : {})}
      className={className}
      {...rest}
    >
      {items !== undefined ? (
        <>
          <TabsList
            activateOnFocus={activateOnFocus}
            loopFocus={loopFocus}
            {...(listLabel !== undefined ? { 'aria-label': listLabel } : {})}
            className={listClassName}
          >
            {items.map((item) => (
              <TabsTab key={item.value} value={item.value} disabled={item.disabled ?? false}>
                {item.icon !== undefined && item.icon !== null && item.icon !== false ? (
                  <span aria-hidden="true" className="inline-flex shrink-0 items-center">
                    {item.icon}
                  </span>
                ) : null}
                <span>{item.label}</span>
                {item.badge !== undefined && item.badge !== null && item.badge !== false ? (
                  <span className="inline-flex shrink-0 items-center">{item.badge}</span>
                ) : null}
              </TabsTab>
            ))}
          </TabsList>
          {items.map((item) =>
            item.content !== undefined ? (
              <TabsPanel
                key={item.value}
                value={item.value}
                keepMounted={keepMounted}
                className={panelClassName}
              >
                {item.content}
              </TabsPanel>
            ) : null,
          )}
        </>
      ) : (
        children
      )}
    </TabsRoot>
  );
}
