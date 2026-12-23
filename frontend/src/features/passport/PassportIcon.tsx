import type { Icon } from '@phosphor-icons/react';
import { Check } from '@phosphor-icons/react/dist/csr/Check';
import { CheckCircle } from '@phosphor-icons/react/dist/csr/CheckCircle';
import { Info } from '@phosphor-icons/react/dist/csr/Info';
import { PencilSimple } from '@phosphor-icons/react/dist/csr/PencilSimple';
import { TextAlignLeft } from '@phosphor-icons/react/dist/csr/TextAlignLeft';

const ICONS = {
  kept: Check,
  edited: PencilSimple,
  shortened: TextAlignLeft,
  match: CheckCircle,
  info: Info,
} satisfies Record<string, Icon>;

export type PassportIconName = keyof typeof ICONS;

/** Decoration only: a word always stands beside it. */
export function PassportIcon({ name }: Readonly<{ name: PassportIconName }>) {
  const Glyph = ICONS[name];
  return <Glyph className="passport-icon" size={20} aria-hidden="true" />;
}
