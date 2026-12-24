---
version: alpha
name: Flow-Cortex admin
description: >-
  Light and dark design system for the Flow-Cortex admin console. Shared tokens
  live in `packages/ui-kit/src/styles/tokens.css` (SSOT) and Tailwind v4 mappings
  in `packages/ui-kit/src/styles/tailwind.css`; `src/styles/tokens.css` imports
  the SSOT and defines pure `--admin-*` aliases with zero raw colour literals.
  The colours below are the default light scheme; `:root[data-theme='dark']`
  overrides them in the SSOT, which wins on any conflict. Every colour name is
  the token name without its `--admin-` prefix, except the unprefixed `line-*`,
  `input-border`, `tone-*` and `nodi-*` groups.
colors:
  paper: '#f7f8fa'
  paper-2: '#ffffff'
  paper-3: '#eef1f5'
  btn-bg: '#ffffff'
  btn-bg-hover: '#eef1f5'
  input-bg: '#ffffff'
  chrome-hover: '#eef1f5'
  chrome-active: '#cfeae6'
  chrome-border: '#e6e9ed'
  border-subtle: '#e6e9ed'
  card-surface: '#ffffff'
  card-surface-2: '#f7f8fa'
  ink: '#0c1620'
  ink-2: '#1c2530'
  ink-3: '#2b3641'
  ink-4: '#4a5762'
  ink-5: '#596672'
  nav-ink: '#2b3641'
  primary: '#066058'
  primary-hover: '#054842'
  primary-foreground: '#ffffff'
  primary-ink: '#066058'
  primary-soft: '#cfeae6'
  red: '#b8264b'
  red-foreground: '#ffffff'
  red-hover: '#8f1c3b'
  red-soft: '#fde0e6'
  warning: '#92580a'
  warning-soft: '#fff3dd'
  green: '#0a6b3e'
  green-soft: '#cdebd6'
  blue: '#1d4ed8'
  blue-soft: '#dbeafe'
  shadow-color: '#0c1620'
  line-2: '#76838f'
  line-3: '#b6c0cb'
  input-border: '#5a6b78'
  nodi-body: '#35e5e0'
  nodi-ink: '#061016'
  nodi-cheek: '#5174ff'
  nodi-blush: '#ff8fa3'
  nodi-eye: '#ffffff'
  nodi-port: '#0b6a80'
  nodi-headset: '#ff7a59'
  nodi-earcup: '#ffb46b'
typography:
  sans:
    fontFamily: Google Sans Flex Variable
rounded:
  sm: 6px
  md: 10px
  lg: 12px
  xl: 16px
  full: 9999px
---

## Overview

The admin console consumes shared design tokens from `packages/ui-kit/src/styles/tokens.css` (SSOT) via `src/styles/tokens.css`, which declares pure `--admin-*` alias mappings with zero duplicated hex literals. Light is the default (`:root`), matching the member SPA; dark applies when the root element carries `data-theme="dark"`, overriding shared colour tokens under the same name. `public/theme-init.js` applies the stored choice before the bundle loads and falls back to Light when no preference is stored. One accent family, teal (`primary`), carries links, the current navigation entry and the call to action. The chrome is flat: no gradient, no frosted glass, no glow. `accent` is an alias of `primary` and `accent-soft` of `primary-soft`, not a second accent.

Styling and UI primitives share the `@flow-cortex/ui-kit` foundation: Tailwind CSS v4 (`tailwindcss` + `@tailwindcss/vite`) bridged via `packages/ui-kit/src/styles/tailwind.css` (`tailwindcss/theme.css` + `tailwindcss/utilities.css` without Preflight, `@theme inline` token mappings, and bare-element resets wrapped in `@layer base` so utility classes override element defaults without breaking legacy CSS), `@base-ui/react` headless primitives, `class-variance-authority` (`cva`) + `clsx` + `tailwind-merge` (exposed as `cn()`), and `sonner` for toasts.

## Colors

- Text: `ink` for body, `ink-3` for secondary text, `ink-5` (`#596672` light / `#8a9cab` dark) for muted labels and pagination controls, and `primary-ink` (`#066058` light / `#5ef0e0` dark) for brand-tinted text. `ink`, `ink-3`, `ink-5`, and `primary-ink` hold at least 4.5:1 on their target surfaces (`paper`, `paper-2`, `paper-3`).
- Surface: three-tier flat surfaces matching the member SPA — light uses `#f7f8fa` (`paper`), `#ffffff` (`paper-2` / `card-surface`), `#eef1f5` (`paper-3`); dark uses cold slate `#0e1419` (`paper`), `#161d24` (`paper-2` / `card-surface`), `#1d2630` (`paper-3`). `chrome-hover` is a hovered navigation entry, `chrome-active` (`primary-soft`) the current entry, `input-bg` a field.
- Border: `border-subtle` / `chrome-border` (also `card-edge`, `#e6e9ed` light / `#25303c` dark) is the decorative hairline edge of the sidebar, topbar, tables and cards, with no contrast floor. `input-border` (`#5a6b78` light / `#687886` dark) is the field edge and holds 3:1 on `paper` and `paper-2`.
- Status: each pill pairs a foreground with its soft background (`warning`, `green`, `red`); `info` and `muted` pills use `pill-info-bg` and `pill-muted-bg`, translucent fills over `card-surface-2`. Every pair holds 4.5:1.
- Links use `primary`. Hover and press on a primary button use `primary-hover`. Danger buttons use `red` fill with `red-foreground` (`#ffffff` light / `#2a0a10` dark) text and `red-hover` (`#8f1c3b` light / `#ffbcbc` dark) on hover and press.
- Flat modal and drawer backdrops use `scrim` (`color-mix(in srgb, var(--shadow-color) 50%, transparent)`) with zero blur.
- In the workflow operations pages, `blue` and `blue-soft` indicate active or informational status.
- Translucent fills are `color-mix(in srgb, var(--token) N%, transparent)` over an opaque token, never an `rgba()` literal.
- `nodi-*` is the mascot art of the shared `NodiMark`; they are the one unprefixed group because the component reads the same names in both apps. They are non-text art.

## Typography

One family, `--admin-font-sans`: Google Sans Flex Variable, self-hosted from `@fontsource-variable/google-sans-flex` and imported once in `main.tsx`, falling back to Inter, then the system sans-serif. Controls inherit it. Shared spacing (`--sp-1..7`) and type (`--fs-xs..2xl`) scales mirror the member SPA; form inputs use `--fs-input` (`--fs-md` / 15px on desktop, `--fs-base` / 16px on `(any-pointer: coarse)` or below 1024px to avoid iOS Safari auto-zoom). Page titles and metric readouts use `-0.02em` tracking (`tabular-nums` on numeric counters).

## Layout

Pages stay free of horizontal scroll at 375, 768 and 1280px. `--admin-control-h` (36px) sets the height of inputs, buttons, topbar triggers and icon buttons, while compact controls use `--control-h-sm` (32px); both become `--admin-hit-min` / `--hit-min` (44px) alongside `--fs-input` (`--fs-base`, 16px) on `(any-pointer: coarse)` or below 1024px. Sidebar entries stay `--admin-hit-min` (44px) in both pinned and collapsed rail modes (square 44×44px icon tiles centered in the rail, tooltip with `--admin-shadow`). Adjacent controls stay 8px apart.

The support inbox keeps its filter toolbar on one row from 1280px, wraps it below that and stacks one control per row at 720px or less, where table rows become labelled cards with the selection checkbox first. From 1024px the table region scrolls inside the page (its height is the viewport minus the toolbar and bulk bar), so the page itself does not scroll. Selection checkboxes are 24px and take the `--admin-focus-ring` on keyboard focus.

## Shapes

`sm` for chips and small blocks, `md` for fields, buttons and navigation entries, `lg` for cards and the popover, `xl` for dialogs, `full` for pills.

## Elevation

Shadows come only from tokens: `--admin-shadow-sm`, `--admin-shadow`, `--admin-shadow-lg`, `--scrim` (flat overlay backdrop), and the focus ring `--admin-focus-ring` (`0 0 0 2px var(--admin-primary)`). Raw shadow values live only in `packages/ui-kit/src/styles/tokens.css`. No gradient, `backdrop-filter`, blur or glow anywhere.

## Z-Index Scale

Shell and overlay layers reference the 9-level `--z-*` scale declared in `packages/ui-kit/src/styles/tokens.css` rather than numeric literals.

| token           | value | layer                                                                                     |
| --------------- | ----- | ----------------------------------------------------------------------------------------- |
| `--z-sticky`    | `100` | sticky table headers and section bars                                                     |
| `--z-header`    | `300` | `.cortex-admin-header` sticky topbar                                                      |
| `--z-launcher`  | `400` | floating corner launchers                                                                 |
| `--z-sidebar`   | `450` | `.cortex-admin-nav--collapsed` rail sidebar                                               |
| `--z-drawer`    | `550` | slide-over drawers and trays                                                              |
| `--z-modal`     | `600` | modal dialogs                                                                             |
| `--z-popover`   | `700` | `.cortex-admin-user-menu__panel`, `.admin-bell__panel`, `.cortex-admin-nav__tip` tooltips |
| `--z-toast`     | `800` | toast notifications and Sonner toaster                                                    |
| `--z-skip-link` | `900` | keyboard skip-to-content links                                                            |

## Motion

Hover and press take `dur-quick` (120ms) on `ease-standard`; settling and the drawer take `dur-standard` (220ms). Only `transform` and `opacity` are animated; nothing animates colour, shadow, size or offsets. Reduced motion removes every transition and animation. Keyboard focus draws a 2px `primary` outline offset by 2px.

## Components

- Field: `input-bg` fill, `input-border` edge, `ink` text, `ink-3` placeholder.
- Button: `btn-bg` fill, `border-subtle` / `line-2` outline (`.cortex-admin-btn--secondary` for subtle hairline); the primary button is a solid `primary` fill with `primary-foreground` text and `primary-hover` on hover and press. Disabled buttons flatten onto `paper-3` with `ink-4` text instead of dimming opacity.
- Switch: every on/off control with `role="switch"` is one 40×22px pill with a 16px thumb, `input-border` when off and `primary` when on (`input[role='switch']` or `button.cortex-admin-switch` in `base.css`). A feature stylesheet never sizes it; on touch the tap area grows to 44px while the drawing stays small.
- Page heading: `h1`, then at most one description of up to 88ch. No eyebrow above it, because the header breadcrumb already names the group. Every page starts on the same left edge.
- Settings rows: one panel per group with rows divided by a `border-subtle` line. A row shows its range once, and names its source only when that is not the configured or default value.
- Header controls (language, theme) are `control-h` tall.
- Pill: foreground on its soft partner, fully rounded.
- Card: `card-surface` fill, `card-edge` edge, `--admin-shadow-sm`.
- Sign-in appearance (`/auth-look`): one card per look with a picture of the member sign-in page; the live look has a `primary` edge and a "showing" pill, so it does not rest on colour alone. Each date input reads its value back in words and names Vietnam time, and a summary sentence precedes Save. The preview dialog shows the same pictures at desktop and phone size under a `warning` pill saying visitors do not see it; they are captures, made again with `features/authLook/previews/capture.mjs` when the member art changes.
- Icons: Phosphor, for every interface and navigation icon. The one exception is the ui-kit `ThemeToggle`, which keeps its inline SVG; brand and provider marks keep their own artwork.

### Shared primitives (`@flow-cortex/ui-kit`)

All 12 flat-chrome, token-driven primitives are exported from `@flow-cortex/ui-kit` with zero router, i18n, or icon-pack dependencies (all user-facing copy and custom icons are passed via props):

- `Button` (`buttonVariants`): `@base-ui/react/button` wrapper with `primary | secondary | ghost | danger` variants, `sm | md | lg | icon` sizes (`--control-h-sm` / `--control-h` / `--hit-min`), width-preserving `loading` (`aria-busy="true"`, focus retained, click blocked), flat disabled fill, and polymorphic `render` prop.
- `Input` / `Textarea`: linked `label`, `hint`, and `error` (`aria-invalid="true"`, `role="alert"`, `aria-describedby`, `red-strong` border), optional `prefixIcon` / `suffixSlot`, `tabular-nums` character counter, and `--fs-input`.
- `Select` / `Combobox`: `@base-ui/react/select` and `@base-ui/react/combobox` wrappers (single, searchable, and multi-select with chips), portaled popup at `--z-popover`, full keyboard navigation, and caller-supplied `emptyLabel`.
- `Dialog` / `Drawer`: `@base-ui/react/dialog` overlays over flat `bg-scrim` (zero blur) at `--z-modal` (`sm` 440px / `md` 560px / `lg` 720px) and `--z-drawer` (`sm` 420px / `md` 560px / `lg` 680px), sticky header/footer framing a `min-h-0 overflow-y-auto` body, `busy` dismiss guard, and focus restoration.
- `Tabs`: `@base-ui/react/tabs` (`Tabs`, `TabsRoot`, `TabsList`, `TabsTab`, `TabsPanel`) with `underline | pill | segmented` variants, roving tabindex keyboard navigation, and wrapping `tablist`.
- `DataTable`: semantic `<table>` with sticky `--z-sticky` `thead`, `dense` mode, `mono` (`tabular-nums`), `clip`, responsive `hideBelow`, pinned right column, integrated `SkeletonTableRow` / `EmptyState` / `ErrorState`, and `<768px` stacked labelled cards.
- `Badge` / `StatusPill` (`badgeVariants`): `neutral | primary | ok | warn | err | info` tones pairing semantic foregrounds with `-soft` surfaces and optional dot/icon alongside visible text.
- `Toast`: `Toaster` and typed `toast.info` / `ok` / `warn` / `err` / `dismiss` helpers backed by `sonner`, capped at `visibleToasts={3}` at `--z-toast` with tokenized surfaces.
- `EmptyState` / `ErrorState`: neutral `paper-2` empty view (optional illustration + at most one action) versus `red-soft` / `red` `role="alert"` error view with optional retry button.
- `Skeleton`: `Skeleton`, `SkeletonLine`, `SkeletonCard`, `SkeletonTableRow`, and `SkeletonControl` wrapping `role="status"` + `aria-busy="true"` with `motion-reduce:animate-none`.
- `PageHeader`: optional labelled breadcrumb `<nav>`, single `h1`, `max-w-[60ch]` description, status chip strip, and wrapping action cluster.
- `SplitPane`: 2 or 3 independently scrollable (`min-h-0 min-w-0`) panes with drag + keyboard `role="separator"`, collapsible side panes, and `<1024px` tabs/stacked fallback.

Legacy `ConfirmDialog` remains exported from `@flow-cortex/ui-kit` until UI-2..UI-8 migration completes.

## Do's and Don'ts

- Do take every colour from a token; no literal colour outside `packages/ui-kit/src/styles/tokens.css` (`src/styles/tokens.css` holds `--admin-*` aliases only).
- Do edit `packages/ui-kit/src/styles/tokens.css` first; it wins over this file on any conflict.
- Do give every new colour token a value in both the light and the dark block.
- Do add a row to `packages/ui-kit/src/styles/contrast.test.ts` or `src/styles/contrast.test.ts` for every new text or border pair.
- Do use `--z-*` tokens for shell and overlay stacking; never introduce raw numeric `z-index` values on overlays.
- Don't paint a gradient, frosted backdrop or glow, and don't add a second accent hue.
- Don't use opacity to dim text; disabled controls are the only exception.
