import {
  EnvelopeSimple,
  FacebookLogo,
  GoogleLogo,
  Plugs,
  SlackLogo,
  TelegramLogo,
  TiktokLogo,
  YoutubeLogo,
  type Icon,
} from '@phosphor-icons/react';

const ICONS: Readonly<Record<string, Icon>> = {
  google: GoogleLogo,
  telegram: TelegramLogo,
  slack: SlackLogo,
  http: Plugs,
  gmail: EnvelopeSimple,
  facebook: FacebookLogo,
  tiktok: TiktokLogo,
  youtube: YoutubeLogo,
};

interface ConnectorLogoProps {
  readonly connector: string;
  readonly label: string;
}

/** The connector's mark; decorative, the card names it. Zalo has no Phosphor glyph, so it gets a letter. */
export function ConnectorLogo({ connector, label }: Readonly<ConnectorLogoProps>) {
  const Glyph = Object.hasOwn(ICONS, connector) ? ICONS[connector] : undefined;
  return (
    <span className="integrations-logo" aria-hidden="true">
      {Glyph ? <Glyph size={24} weight="regular" /> : label.charAt(0).toUpperCase()}
    </span>
  );
}
