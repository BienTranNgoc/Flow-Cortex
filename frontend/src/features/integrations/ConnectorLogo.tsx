import { Plugs, SlackLogo } from '@phosphor-icons/react';

interface ConnectorLogoProps {
  readonly connector: string;
  readonly label: string;
}

function BrandMark({ connector, label }: Readonly<ConnectorLogoProps>) {
  switch (connector) {
    case 'google':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <path
            d="M21.8 12.23c0-.71-.06-1.4-.18-2.06H12v3.9h5.5a4.7 4.7 0 0 1-2.04 3.08v2.56h3.3c1.93-1.78 3.04-4.4 3.04-7.48Z"
            fill="#4285F4"
          />
          <path
            d="M12 22c2.75 0 5.06-.91 6.75-2.47l-3.3-2.56c-.91.61-2.08.97-3.45.97-2.65 0-4.9-1.79-5.7-4.2H2.89v2.64A10 10 0 0 0 12 22Z"
            fill="#34A853"
          />
          <path
            d="M6.3 13.74A6.01 6.01 0 0 1 5.99 12c0-.6.11-1.19.31-1.74V7.62H2.89A10 10 0 0 0 2 12c0 1.61.39 3.14 1.09 4.38l3.21-2.64Z"
            fill="#FBBC05"
          />
          <path
            d="M12 6.06c1.5 0 2.84.51 3.9 1.53l2.92-2.92C17.05 3.02 14.74 2 12 2A10 10 0 0 0 2.89 7.62l3.41 2.64C7.1 7.85 9.35 6.06 12 6.06Z"
            fill="#EA4335"
          />
        </svg>
      );
    case 'telegram':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <circle cx="12" cy="12" r="10" fill="#229ED9" />
          <path
            d="M16.95 7.63 6.7 11.58c-.7.28-.69.67-.13.85l2.63.82 6.09-3.84c.29-.18.55-.08.33.11l-4.93 4.45-.18 2.77c.27 0 .39-.12.54-.27l1.3-1.26 2.7 1.99c.5.27.85.13.98-.46l1.77-8.33c.18-.73-.28-1.06-.85-.78Z"
            fill="#FFFFFF"
          />
        </svg>
      );
    case 'slack':
      return <SlackLogo size={22} weight="regular" />;
    case 'http':
      return <Plugs size={22} weight="duotone" color="var(--primary)" />;
    case 'gmail':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <path d="M3 7.5V18a1.5 1.5 0 0 0 1.5 1.5H7v-8.4L3 7.5Z" fill="#4285F4" />
          <path d="M21 7.5V18a1.5 1.5 0 0 1-1.5 1.5H17v-8.4l4-3.6Z" fill="#34A853" />
          <path d="M17 11.1 21 7.5V6a1.5 1.5 0 0 0-2.44-1.17L12 10.1 5.44 4.83A1.5 1.5 0 0 0 3 6v1.5l4 3.6 5 4.05 5-4.05Z" fill="#EA4335" />
          <path d="M3 6v1.5l4 3.6V6.08L5.44 4.83A1.5 1.5 0 0 0 3 6Z" fill="#C5221F" />
          <path d="M21 6v1.5l-4 3.6V6.08l1.56-1.25A1.5 1.5 0 0 1 21 6Z" fill="#FBBC04" />
        </svg>
      );
    case 'zalo':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <rect x="2" y="2" width="20" height="20" rx="6" fill="#0068FF" />
          <path
            d="M7.2 8.2h5.2c.38 0 .58.45.32.73l-3.77 4.44h3.58v1.43H6.97c-.38 0-.58-.45-.32-.73l3.77-4.44H7.2V8.2Z"
            fill="#FFFFFF"
          />
          <circle cx="15.8" cy="14.1" r="1.4" fill="#FFFFFF" />
        </svg>
      );
    case 'facebook':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <circle cx="12" cy="12" r="10" fill="#1877F2" />
          <path
            d="M15.6 12.75 16 10h-2.6V8.2c0-.76.37-1.5 1.56-1.5H16.2V4.36S15.1 4.17 14.05 4.17c-2.2 0-3.65 1.34-3.65 3.76V10H8v2.75h2.4v6.75a9.6 9.6 0 0 0 3 0v-6.75h2.2Z"
            fill="#FFFFFF"
          />
        </svg>
      );
    case 'tiktok':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <rect x="2" y="2" width="20" height="20" rx="5.5" fill="#111111" />
          <path
            d="M14.7 6.5c.35 1.34 1.3 2.34 2.62 2.7v1.92a4.6 4.6 0 0 1-2.6-.82v4.12a3.9 3.9 0 1 1-3.9-3.9c.23 0 .46.02.68.06v2.04a1.94 1.94 0 1 0 1.24 1.8V6.5h1.96Z"
            fill="#25F4EE"
            transform="translate(-0.55 -0.45)"
          />
          <path
            d="M14.7 6.5c.35 1.34 1.3 2.34 2.62 2.7v1.92a4.6 4.6 0 0 1-2.6-.82v4.12a3.9 3.9 0 1 1-3.9-3.9c.23 0 .46.02.68.06v2.04a1.94 1.94 0 1 0 1.24 1.8V6.5h1.96Z"
            fill="#FE2C55"
            transform="translate(0.55 0.45)"
          />
          <path
            d="M14.7 6.5c.35 1.34 1.3 2.34 2.62 2.7v1.92a4.6 4.6 0 0 1-2.6-.82v4.12a3.9 3.9 0 1 1-3.9-3.9c.23 0 .46.02.68.06v2.04a1.94 1.94 0 1 0 1.24 1.8V6.5h1.96Z"
            fill="#FFFFFF"
          />
        </svg>
      );
    case 'youtube':
      return (
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none">
          <path
            d="M21.58 7.19a2.5 2.5 0 0 0-1.76-1.77C18.26 5 12 5 12 5s-6.26 0-7.82.42a2.5 2.5 0 0 0-1.76 1.77C2 8.76 2 12 2 12s0 3.24.42 4.81a2.5 2.5 0 0 0 1.76 1.77C5.74 19 12 19 12 19s6.26 0 7.82-.42a2.5 2.5 0 0 0 1.76-1.77C22 15.24 22 12 22 12s0-3.24-.42-4.81Z"
            fill="#FF0000"
          />
          <path d="M10 15V9l5.2 3-5.2 3Z" fill="#FFFFFF" />
        </svg>
      );
    default:
      return <>{label.charAt(0).toUpperCase()}</>;
  }
}

/** The connector's brand mark; decorative, the card names it. */
export function ConnectorLogo({ connector, label }: Readonly<ConnectorLogoProps>) {
  return (
    <span className="integrations-logo" aria-hidden="true">
      <BrandMark connector={connector} label={label} />
    </span>
  );
}
