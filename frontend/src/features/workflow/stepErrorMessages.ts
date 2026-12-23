import type { TFunction } from 'i18next';
import type { Locale } from '../../lib/i18n';

/** Every `errorCode` the server or worker writes on a step, mapped to a member-facing i18n key. */
const SENTENCE_KEYS: Record<string, string> = {
  input_rejected: 'workflow.stepError.input_rejected',
  probe_failed: 'workflow.stepError.probe_failed',
  audio_extraction_failed: 'workflow.stepError.audio_extraction_failed',
  audio_alignment_failed: 'workflow.stepError.audio_alignment_failed',
  audio_alignment_out_of_range: 'workflow.stepError.audio_alignment_out_of_range',
  duration_exceeded: 'workflow.stepError.duration_exceeded',
  no_audio_stream: 'workflow.stepError.no_audio_stream',
  lease_expired: 'workflow.stepError.lease_expired',
  queue_timeout: 'workflow.stepError.queue_timeout',
  run_timeout: 'workflow.stepError.run_timeout',
  media_disabled: 'workflow.stepError.media_disabled',
  contract_violation: 'workflow.stepError.contract_violation',
  speech_too_long: 'workflow.stepError.speech_too_long',
  provider_capability_unavailable: 'workflow.stepError.provider_capability_unavailable',
  provider_request_failed: 'workflow.stepError.provider_request_failed',
  provider_response_invalid: 'workflow.stepError.provider_response_invalid',
  provider_timeout: 'workflow.stepError.provider_timeout',
  provider_quota_exceeded: 'workflow.stepError.provider_quota_exceeded',
  provider_unavailable: 'workflow.stepError.provider_unavailable',
  provider_busy: 'workflow.stepError.provider_busy',
  provider_no_capacity: 'workflow.stepError.provider_no_capacity',
  sibling_failed: 'workflow.stepError.sibling_failed',
  run_cancelled: 'workflow.stepError.run_cancelled',
  APPROVAL_REJECTED: 'workflow.stepError.APPROVAL_REJECTED',
  INSUFFICIENT_CREDITS: 'workflow.stepError.INSUFFICIENT_CREDITS',
  dub_disabled: 'workflow.stepError.dub_disabled',
  store_unavailable: 'workflow.stepError.store_unavailable',
  translation_invalid: 'workflow.stepError.translation_invalid',
  no_speech_detected: 'workflow.stepError.no_speech_detected',
  separation_failed: 'workflow.stepError.separation_failed',
  compose_failed: 'workflow.stepError.compose_failed',
  voice_alignment_failed: 'workflow.stepError.voice_alignment_failed',
  REVIEW_EXPIRED: 'workflow.stepError.REVIEW_EXPIRED',
  load_template_invalid_input: 'workflow.stepError.load_template_invalid_input',
  load_template_not_found: 'workflow.stepError.load_template_not_found',
  load_template_invalid_template: 'workflow.stepError.load_template_invalid_template',
  load_template_missing_input: 'workflow.stepError.load_template_missing_input',
  step_config_invalid: 'workflow.stepError.step_config_invalid',
  text_validation_failed: 'workflow.stepError.text_validation_failed',
  text_pattern_too_slow: 'workflow.stepError.text_pattern_too_slow',
  save_template_invalid: 'workflow.stepError.save_template_invalid',
  save_template_not_owner: 'workflow.stepError.save_template_not_owner',
  data_store_key_not_found: 'workflow.stepError.data_store_key_not_found',
  data_store_set_invalid: 'workflow.stepError.data_store_set_invalid',
  data_store_set_not_owner: 'workflow.stepError.data_store_set_not_owner',
  document_encrypted: 'workflow.stepError.document_encrypted',
  document_old_format: 'workflow.stepError.document_old_format',
  document_unreadable:'workflow.stepError.document_unreadable',
  document_no_text: 'workflow.stepError.document_no_text',
  document_sheet_not_found: 'workflow.stepError.document_sheet_not_found',
  export_needs_table: 'workflow.stepError.export_needs_table',
  export_empty: 'workflow.stepError.export_empty',
  export_too_large: 'workflow.stepError.export_too_large',
  delivery_no_text: 'workflow.stepError.delivery_no_text',
  delivery_no_file: 'workflow.stepError.delivery_no_file',
  delivery_file_too_large: 'workflow.stepError.delivery_file_too_large',
  delivery_unclear: 'workflow.stepError.delivery_unclear',
  delivery_daily_limit: 'workflow.stepError.delivery_daily_limit',
  delivery_no_chat: 'workflow.stepError.delivery_no_chat',
  delivery_email_unverified: 'workflow.stepError.delivery_email_unverified',
  workflow_call_child_delivery_not_ready:
    'workflow.stepError.workflow_call_child_delivery_not_ready',
  table_needs_table: 'workflow.stepError.table_needs_table',
  table_column_missing: 'workflow.stepError.table_column_missing',
  table_expression_invalid: 'workflow.stepError.table_expression_invalid',
  table_not_a_number: 'workflow.stepError.table_not_a_number',
  table_too_large: 'workflow.stepError.table_too_large',
};

const DELIVERY_STEP = /\.deliver$/;

/** What a code of any step means for one that sends a message: it may have left before the step was closed. */
const DELIVERY_KEYS: Record<string, string> = {
  lease_expired: 'workflow.stepError.delivery_reaped',
  run_timeout: 'workflow.stepError.delivery_reaped',
  connector_not_connected: 'workflow.stepError.delivery_not_connected',
  connector_usage_disabled: 'workflow.stepError.delivery_not_connected',
  connector_reconnect_needed: 'workflow.stepError.delivery_not_connected',
  connector_refused: 'workflow.stepError.delivery_refused',
  connector_turned_off: 'workflow.stepError.delivery_switched_off',
};

/** One failed check of a text, in the line shape the backend `TextCheck` writes. */
const TEXT_CHECK_LINES: readonly { shape: RegExp; key: string; names: readonly string[] }[] = [
  { shape: /^Too short: (\d+) of at least (\d+) characters\.$/, key: 'short', names: ['actual', 'limit'] },
  { shape: /^Too long: (\d+) of at most (\d+) characters\.$/, key: 'long', names: ['actual', 'limit'] },
  { shape: /^Missing words: (.+)\.$/, key: 'missing', names: ['words'] },
  { shape: /^Forbidden words: (.+)\.$/, key: 'forbidden', names: ['words'] },
  { shape: /^Pattern not matched\.$/, key: 'pattern', names: [] },
];

function textCheckReason(line: string, t: TFunction): string | null {
  for (const { shape, key, names } of TEXT_CHECK_LINES) {
    const match = shape.exec(line);
    if (match) {
      const values = Object.fromEntries(names.map((name, index) => [name, match[index + 1] ?? '']));
      return t(`workflow.stepError.textCheck.${key}`, {
        ...values,
        interpolation: { escapeValue: false },
      });
    }
  }
  return null;
}

export const KNOWN_STEP_ERROR_CODES: readonly string[] = Object.keys(SENTENCE_KEYS);

const AI_STEP_TYPES: ReadonlySet<string> = new Set([
  'generate_script',
  'generate_storyboard',
  'generate_speech',
  'generate_video',
  'render_video',
]);

const AI_CONTEXT_KEYS: Record<string, string> = {
  run_timeout: 'workflow.stepError.context.ai.run_timeout',
  queue_timeout: 'workflow.stepError.context.ai.queue_timeout',
  lease_expired: 'workflow.stepError.context.ai.lease_expired',
  contract_violation: 'workflow.stepError.context.ai.contract_violation',
  media_disabled: 'workflow.stepError.context.ai.media_disabled',
};

/** The reaper closes inline steps with these codes too, and those never reached the media engine. */
const REAPED_CODES: ReadonlySet<string> = new Set([
  'queue_timeout',
  'lease_expired',
  'run_timeout',
]);
const REAPED_INLINE = 'workflow.stepError.reapedInline';

/** Codes whose server message is written for members and carries specifics the sentence lacks. */
const MEMBER_MESSAGE_CODES: ReadonlySet<string> = new Set(['speech_too_long']);

/**
 * Codes whose server message names specifics (identifiers, the same in every language) that belong in
 * the sentence. `parse` returns the sentence's values, or null when the message is not in the shape
 * the server writes; the plain sentence then applies. Keep `parse` in step with the backend `TemplateLoad`.
 */
const MESSAGE_DETAILS: Record<
  string,
  {
    key: string;
    parse: (message: string, t: TFunction) => Record<string, string> | null;
  }
> = {
  load_template_missing_input: {
    key: 'workflow.stepError.load_template_missing_input_fields',
    parse: (message) => {
      const match = /^Required input missing: (.+)\.$/.exec(message);
      const fields = match?.[1];
      return fields ? { fields } : null;
    },
  },
  text_validation_failed: {
    key: 'workflow.stepError.text_validation_failed_reasons',
    parse: (message, t) => {
      const reasons = message.split('\n').map((line) => textCheckReason(line, t));
      return reasons.includes(null) ? null : { reasons: reasons.join('; ') };
    },
  },
  table_column_missing: {
    key: 'workflow.stepError.table_column_missing_name',
    parse: (message) => {
      const column = /^No column named: ([^]+)$/.exec(message)?.[1];
      return column ? { column } : null;
    },
  },
  table_not_a_number: {
    key: 'workflow.stepError.table_not_a_number_cell',
    parse: (message) => {
      const [, row, column] = /^Not a number in row (\d+) of column: ([^]+)$/.exec(message) ?? [];
      return row && column ? { row, column } : null;
    },
  },
  speech_too_long: {
    key: 'workflow.stepError.speech_too_long_scene',
    parse: (message, t) => {
      const match = /^(MC hook|Product close) speech is (\d+) ms, exceeding the (\d+) ms scene limit$/.exec(
        message.trim(),
      );
      if (!match) return null;
      const [, kind, actualMs, limitMs] = match;
      const segment =
        kind === 'MC hook'
          ? t('workflow.stepError.speechSegmentMc')
          : t('workflow.stepError.speechSegmentProduct');
      return {
        segment,
        actual: (Number(actualMs) / 1000).toFixed(1),
        limit: String(Math.round(Number(limitMs) / 1000)),
      };
    },
  },
};

export const NO_MESSAGE = 'workflow.stepError.noMessage';

/** The closed category set of the server's failure record. */
const CATEGORIES: ReadonlySet<string> = new Set([
  'validation',
  'handoff',
  'configuration',
  'contract',
  'review_rejected',
  'insufficient_credits',
  'timeout',
  'provider_error',
  'quota_exceeded',
  'unavailable',
  'processing',
  'internal',
]);

/** Recoveries that come with advice; `none` has none. */
const ADVISED_RECOVERIES: ReadonlySet<string> = new Set([
  'retry',
  'change_input',
  'edit_workflow',
  'top_up',
]);

/** The i18n key of the advice for a failure record's `recovery`, or null when there is none to give. */
export function recoveryKey(recovery: string | undefined): string | null {
  return recovery && ADVISED_RECOVERIES.has(recovery)
    ? `workflow.stepError.recovery.${recovery}`
    : null;
}

/**
 * Resolves a step failure into a member-facing sentence using one ordered rule table. A code without
 * its own sentence reads the sentence of its failure `category`; only with no category either does it
 * fall back to `NO_MESSAGE`, so raw server/worker errors never leak.
 */
export function stepErrorSentence(
  code: string | undefined,
  message: string | undefined,
  remote: boolean,
  t: TFunction,
  locale: Locale,
  stepType?: string,
  category?: string,
): string {
  const deliveryKey =
    code && stepType && DELIVERY_STEP.test(stepType) ? DELIVERY_KEYS[code] : undefined;
  if (deliveryKey) {
    return t(deliveryKey);
  }
  if (code && REAPED_CODES.has(code) && !remote) {
    return t(REAPED_INLINE);
  }
  const detail = code && message ? MESSAGE_DETAILS[code] : undefined;
  const values = detail?.parse(message as string, t);
  if (detail && values) {
    // React escapes text nodes, so i18next escaping would only show entities for names like `a&b`.
    return t(detail.key, { ...values, interpolation: { escapeValue: false } });
  }
  if (code && MEMBER_MESSAGE_CODES.has(code) && message && locale === 'en') {
    return message;
  }
  if (code && stepType && AI_STEP_TYPES.has(stepType)) {
    const contextKey = AI_CONTEXT_KEYS[code];
    if (contextKey) {
      return t(contextKey);
    }
  }
  const key = code ? SENTENCE_KEYS[code] : undefined;
  if (key) {
    return t(key);
  }
  if (category && CATEGORIES.has(category)) {
    return t(`workflow.stepError.category.${category}`);
  }
  return t(NO_MESSAGE);
}
