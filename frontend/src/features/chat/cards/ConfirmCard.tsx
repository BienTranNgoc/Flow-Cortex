import type { ChatCardAdVideo } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../../lib/i18n';
import { CreditsRefusal } from '../../credits/CreditsRefusal';
import { formatCredits } from '../../credits/formatCredits';
import { formatDateTime } from '../../../lib/format';
import { stepTypeLabelKey } from '../../marketplace/stepTypeLabels';
import { newUuidV4 } from '../../support/uuid';
import { chatProblem } from '../chatProblem';
import { AttachmentPicker } from '../stream/AttachmentPicker';
import { useAttachments } from '../stream/useAttachments';
import { useSendMessage } from '../useConversations';
import {
  expiryOf,
  PRODUCT_FIELD_NAMES,
  type CardEstimate,
  type CardImage,
  type CardModel,
  type ProductFields,
} from './cardModel';
import { cardProblem } from './cardProblem';
import { useConfirmCard } from './useConfirmCard';

const MAX_IMAGES = 10;
const MAX_AD_VIDEO_IMAGES = 3;
const FIELD_MAX: Record<keyof ProductFields, number> = {
  productName: 200,
  description: 4000,
  cta: 500,
  price: 200,
  promotion: 500,
};
const EXPIRY_TIME_FORMAT: Intl.DateTimeFormatOptions = { timeStyle: 'short' };
const MULTILINE = new Set<keyof ProductFields>(['description']);

interface ConfirmCardProps {
  conversationId: string;
  messageId: string;
  card: CardModel;
}

function ProductForm({
  draft,
  fields,
  locked,
  errors,
  onChange,
}: Readonly<{
  draft: ProductFields;
  fields: readonly (keyof ProductFields)[];
  locked: boolean;
  errors: Record<string, string>;
  onChange: (name: keyof ProductFields, value: string) => void;
}>) {
  const { t } = useTranslation();
  const prefix = useId();
  return (
    <div className="chat-card__fields">
      {fields.map((name) => {
        const id = `${prefix}-${name}`;
        const error = errors[name];
        const required = name === 'productName' || name === 'description';
        const shared = {
          id,
          value: draft[name],
          maxLength: FIELD_MAX[name],
          readOnly: locked,
          required,
          'aria-invalid': error ? true : undefined,
          'aria-describedby': error ? `${id}-error` : undefined,
        };
        return (
          <div key={name} className="chat-card__field">
            <label htmlFor={id}>
              {t(`chat.card.field.${name}`)}
              {!required && <span className="chat-card__optional"> {t('chat.card.optional')}</span>}
            </label>
            {MULTILINE.has(name) ? (
              <textarea
                {...shared}
                className="chat-card__input"
                onChange={(event) => onChange(name, event.target.value)}
              />
            ) : (
              <input
                {...shared}
                className="chat-card__input"
                onChange={(event) => onChange(name, event.target.value)}
              />
            )}
            {error && (
              <p id={`${id}-error`} role="alert" className="form-error">
                {error}
              </p>
            )}
          </div>
        );
      })}
    </div>
  );
}

/** The total price and what each step of the run costs. */
function EstimateBreakdown({ estimate }: Readonly<{ estimate: CardEstimate }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  return (
    <div className="chat-card__estimate">
      <p className="chat-card__cost">
        {t('credits.estimatedCost', { amount: formatCredits(estimate.totalCredits, locale) })}
      </p>
      {estimate.steps.length > 0 && (
        <ul className="chat-card__estimate-steps" aria-label={t('chat.card.estimateSteps')}>
          {estimate.steps.map((step) => {
            const key = stepTypeLabelKey(step.type);
            return (
              <li key={`${step.order}-${step.type}`} className="chat-card__estimate-step">
                <span>{key === null ? step.type : t(key)}</span>
                <span className="chat-card__credits">{formatCredits(step.credits, locale)}</span>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}

/** What the member can do about a card that expired: ask the assistant for a fresh one. */
function ExpiredNotice({
  conversationId,
  card,
}: Readonly<{ conversationId: string; card: CardModel }>) {
  const { t } = useTranslation();
  const ask = useSendMessage(conversationId);
  const key = useRef(newUuidV4());
  const problem = ask.isError ? chatProblem(ask.error, t) : null;
  return (
    <div className="chat-card__expired">
      <p role="alert" className="form-error">
        {t('chat.card.expired')}
      </p>
      <button
        type="button"
        className="chat-button chat-button--primary"
        disabled={ask.isPending || ask.isSuccess}
        aria-busy={ask.isPending}
        onClick={() =>
          ask.mutate({
            text: t('chat.card.askAgainText', { name: card.workflowName }),
            key: key.current,
            ...(card.uploads.length > 0 ? { attachments: card.uploads } : {}),
          })
        }
      >
        {t('chat.card.askAgain')}
      </button>
      {problem && (
        <p role="alert" className="form-error">
          {problem.message}
        </p>
      )}
    </div>
  );
}

/**
 * The card the assistant proposes: what will run, with which inputs and what it should cost. The
 * run starts only on "Run"; the server makes a repeated confirm return the same run. A card past
 * its expiry cannot run: the member asks again. A card whose price changed shows the new price and
 * waits for a fresh "Run".
 */
export function ConfirmCard({ conversationId, messageId, card }: Readonly<ConfirmCardProps>) {
  const { t } = useTranslation();
  const confirm = useConfirmCard(conversationId, messageId);
  const isVideo = card.kind === 'ad_video';
  const hasImages = isVideo || card.uploads.length > 0;
  const attachments = useAttachments(isVideo ? MAX_AD_VIDEO_IMAGES : MAX_IMAGES);
  const [draft, setDraft] = useState<ProductFields>(card.product);
  const pressed = useRef(false);

  const started = card.state === 'started' || confirm.isSuccess;
  const expired = card.state === 'images-expired' && attachments.ready.length === 0;
  const imageCount =
    attachments.ready.length || (card.state === 'images-expired' ? 0 : card.uploads.length);
  const edited = PRODUCT_FIELD_NAMES.some((name) => draft[name] !== card.product[name]);
  const problem = confirm.isError ? cardProblem(confirm.error, t, activeLocale()) : null;
  const expiry = expiryOf(card);
  const cardExpired =
    !started && (problem?.kind === 'card-expired' || (expiry !== null && expiry <= Date.now()));
  const repriced = problem?.kind === 'repriced' ? problem : null;
  const estimate = repriced?.estimate ?? card.estimate;
  const fieldErrors = problem?.kind === 'invalid' ? problem.fields : {};
  const fieldLess =
    problem?.kind === 'invalid' &&
    !PRODUCT_FIELD_NAMES.some((name) => fieldErrors[name]) &&
    !fieldErrors.attachments;
  const alertMessage = problem?.kind === 'alert' || fieldLess ? (problem?.message ?? null) : null;

  const incomplete =
    (isVideo && (draft.productName.trim() === '' || draft.description.trim() === '')) ||
    (hasImages && imageCount < 1) ||
    (isVideo && imageCount > MAX_AD_VIDEO_IMAGES);
  const canRun = !started && !confirm.isPending && !attachments.uploading && !incomplete;

  const send = (acknowledgeCost: boolean) => {
    if (pressed.current) return;
    pressed.current = true;
    const adVideo: ChatCardAdVideo = {
      productName: draft.productName.trim(),
      description: draft.description.trim(),
    };
    for (const name of ['cta', 'price', 'promotion'] as const) {
      if (draft[name].trim() !== '') adVideo[name] = draft[name].trim();
    }
    confirm.mutate(
      {
        acknowledgeCost,
        ...(isVideo && edited ? { adVideo } : {}),
        ...(attachments.ready.length > 0 ? { attachments: attachments.ready } : {}),
      },
      { onSettled: () => (pressed.current = false) },
    );
  };

  let shownImages: readonly CardImage[] = card.uploads;
  if (attachments.ready.length > 0) shownImages = attachments.ready;
  else if (card.state === 'images-expired') shownImages = [];
  const editable = !started && !cardExpired;

  let cardTone: 'active' | 'done' | 'error' = 'active';
  if (started) cardTone = 'done';
  else if (cardExpired || expired || problem !== null) cardTone = 'error';

  return (
    <section
      className="chat-card"
      data-tone={cardTone}
      aria-label={t('chat.card.label', { name: card.workflowName })}
    >
      <h3 className="chat-card__title">{card.workflowName}</h3>
      {isVideo ? (
        <ProductForm
          draft={draft}
          fields={PRODUCT_FIELD_NAMES}
          locked={!editable}
          errors={fieldErrors}
          onChange={(name, value) => setDraft((current) => ({ ...current, [name]: value }))}
        />
      ) : (
        card.input.trim() !== '' && (
          <p className="chat-card__input-text">
            <span className="chat-card__caption">{t('chat.card.input')}</span> {card.input}
          </p>
        )
      )}
      {card.answers?.map((answer) => (
        <p key={answer.label} className="chat-card__input-text">
          <span className="chat-card__caption">{answer.label}</span> {answer.value}
        </p>
      ))}
      {hasImages && (
        <div className="chat-card__images">
          <span className="chat-card__caption">{t('chat.card.images')}</span>
          {shownImages.length > 0 ? (
            <ul className="chat-card__image-list">
              {shownImages.map((image) => (
                <li key={image.uploadId}>{image.fileName}</li>
              ))}
            </ul>
          ) : (
            <span>{t('chat.card.noImages')}</span>
          )}
        </div>
      )}
      {expired && !started && (
        <p role="alert" className="form-error">
          {t('chat.card.imagesExpired')}
        </p>
      )}
      {fieldErrors.attachments && (
        <p role="alert" className="form-error">
          {fieldErrors.attachments}
        </p>
      )}
      {hasImages && editable && (
        <AttachmentPicker
          attachments={attachments}
          max={isVideo ? MAX_AD_VIDEO_IMAGES : MAX_IMAGES}
          label={
            card.state === 'images-expired'
              ? t('chat.card.attachAgain')
              : t('chat.card.changeImages')
          }
          disabled={confirm.isPending}
        />
      )}
      {estimate !== null ? (
        <EstimateBreakdown estimate={estimate} />
      ) : (
        card.estimatedCredits !== null && (
          <p className="chat-card__cost">
            {t('credits.estimatedCost', {
              amount: formatCredits(card.estimatedCredits, activeLocale()),
            })}
          </p>
        )
      )}
      {expiry !== null && !started && !cardExpired && (
        <p className="chat-card__expiry">
          {t('chat.card.validUntil', {
            time: formatDateTime(new Date(expiry), activeLocale(), EXPIRY_TIME_FORMAT),
          })}
        </p>
      )}
      {repriced && (
        <p role="alert" className="form-error">
          {repriced.estimate === null
            ? t('chat.card.repricedGeneric')
            : t('chat.card.repriced', {
                amount: formatCredits(repriced.estimate.totalCredits, activeLocale()),
              })}
        </p>
      )}
      {problem?.kind === 'credits' && (
        <CreditsRefusal
          message={problem.message}
          busy={confirm.isPending}
          onRunAnyway={problem.canRunAnyway ? () => send(true) : undefined}
        />
      )}
      {alertMessage !== null && (
        <p role="alert" className="form-error">
          {alertMessage}
        </p>
      )}
      {started && (
        <p className="chat-card__started" role="status">
          {t('chat.card.started')}
        </p>
      )}
      {cardExpired && <ExpiredNotice conversationId={conversationId} card={card} />}
      {!started && !cardExpired && (
        <button
          type="button"
          className="chat-button chat-button--primary"
          disabled={!canRun}
          aria-busy={confirm.isPending}
          onClick={() => send(false)}
        >
          {confirm.isPending ? t('chat.card.running') : t('chat.card.run')}
        </button>
      )}
    </section>
  );
}
