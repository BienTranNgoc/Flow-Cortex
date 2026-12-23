import type { ShowcaseResponse } from '@flow-cortex/api-client';
import { useEffect, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { looksLikeJson } from '../runCanvasModel';
import './showcase.css';

interface CardCoverProps {
  readonly showcase: ShowcaseResponse | undefined;
  /** The illustration shown when the owner chose nothing or the chosen image does not load. */
  readonly fallback: ReactNode;
  readonly className: string;
  readonly imageClassName: string;
}

/** The owner's cover, else the sample when it is an image, else the illustration, else nothing. */
export function CardCover({
  showcase,
  fallback,
  className,
  imageClassName,
}: Readonly<CardCoverProps>) {
  const sampleImage = showcase?.sample?.files.find((file) => file.mime?.startsWith('image/'))?.url;
  const chosen = showcase?.coverUrl ?? sampleImage;
  const [broken, setBroken] = useState(false);
  useEffect(() => setBroken(false), [chosen]);
  const src = broken ? undefined : chosen;
  if (!src && !fallback) return null;
  return (
    <div className={className} aria-hidden="true">
      {src ? (
        <img
          src={src}
          alt=""
          className={imageClassName}
          loading="lazy"
          onError={() => setBroken(true)}
        />
      ) : (
        fallback
      )}
    </div>
  );
}

/** One line that says the card has a sample result, with its text when it reads as text. */
export function CardSample({ showcase }: Readonly<{ showcase: ShowcaseResponse | undefined }>) {
  const { t } = useTranslation();
  const sample = showcase?.sample;
  if (!sample) return null;
  const text = sample.text && !looksLikeJson(sample.text) ? sample.text : undefined;
  return (
    <p className="showcase-line">
      {text ? t('showcase.card.text', { text }) : t('showcase.card.available')}
    </p>
  );
}
