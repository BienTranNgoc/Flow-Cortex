import { parseReport } from './stepOutputFields';

const CHANNELS = ['telegram', 'email', 'slack'] as const;

export interface Delivery {
  readonly channel: (typeof CHANNELS)[number];
  readonly alreadySent: boolean;
  readonly shortened: boolean;
  readonly mayRepeat: boolean;
  readonly repeat: boolean;
  readonly file: string | null;
}

/** What a delivery step reported, or null when the text is not its report. */
export function parseDelivery(text: string | undefined): Delivery | null {
  const report = parseReport(text ?? '');
  const channel = CHANNELS.find((name) => name === report?.channel);
  if (!report || !channel || typeof report.sent !== 'boolean') return null;
  return {
    channel,
    alreadySent: report.alreadySent === true,
    shortened: report.shortened === true,
    mayRepeat: report.mayRepeat === true,
    repeat: report.repeat === true,
    file: typeof report.file === 'string' ? report.file : null,
  };
}
