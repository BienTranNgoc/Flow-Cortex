import i18n from '../../lib/i18n';
import enWorkflow from '../../locales/en/workflow.json';
import viWorkflow from '../../locales/vi/workflow.json';
import { KNOWN_STEP_ERROR_CODES, recoveryKey, stepErrorSentence } from './stepErrorMessages';

const en = i18n.getFixedT('en');
const vi = i18n.getFixedT('vi');

describe('stepErrorSentence', () => {
  it('shows how long the voice-over ran when it is longer than the 10-second video', () => {
    const fromServer =
      'The approved script reads for 13.4 s, longer than the 10 s video. Start a new run with a shorter script.';
    expect(stepErrorSentence('speech_too_long', fromServer, true, en, 'en')).toBe(fromServer);
  });

  it('falls back to the general sentence when the server sent no message', () => {
    expect(stepErrorSentence('speech_too_long', undefined, true, en, 'en')).toBe(
      enWorkflow.stepError.speech_too_long,
    );
  });

  it('REVIEW_EXPIRED reads the member sentence in either language, not the server message', () => {
    const fromServer = 'The server wording';

    expect(stepErrorSentence('REVIEW_EXPIRED', fromServer, false, en, 'en')).toBe(
      'No one decided in time, so the run stopped.',
    );
    const sentence = stepErrorSentence('REVIEW_EXPIRED', fromServer, false, vi, 'vi');
    expect(sentence).toBe(viWorkflow.stepError.REVIEW_EXPIRED);
    expect(sentence).not.toBe(fromServer);
  });

  describe('speech_too_long with a server message', () => {
    const fromServer =
      'The approved script reads for 11.2 s, longer than the 10 s video. Start a new run with a shorter script.';

    it('reads the Vietnamese generic sentence in Vietnamese, without the seconds', () => {
      const sentence = stepErrorSentence('speech_too_long', fromServer, true, vi, 'vi');

      expect(sentence).toBe(viWorkflow.stepError.speech_too_long);
      expect(sentence).not.toContain('11.2');
    });

    it('reads the server message verbatim in English', () => {
      expect(stepErrorSentence('speech_too_long', fromServer, true, en, 'en')).toBe(fromServer);
    });

    it('renders clear per-scene 5s limit details in both Vietnamese and English', () => {
      const closeMsg = 'Product close speech is 5806 ms, exceeding the 5000 ms scene limit';
      const mcMsg = 'MC hook speech is 6120 ms, exceeding the 5000 ms scene limit';

      expect(stepErrorSentence('speech_too_long', closeMsg, true, vi, 'vi')).toContain(
        'Cảnh 2 (cận cảnh sản phẩm)',
      );
      expect(stepErrorSentence('speech_too_long', closeMsg, true, vi, 'vi')).toContain('5.8 giây');
      expect(stepErrorSentence('speech_too_long', mcMsg, true, vi, 'vi')).toContain('Cảnh 1 (MC)');
      expect(stepErrorSentence('speech_too_long', mcMsg, true, vi, 'vi')).toContain('6.1 giây');

      expect(stepErrorSentence('speech_too_long', closeMsg, true, en, 'en')).toContain(
        'Scene 2 (product close-up) speech is 5.8s, exceeding the 5s scene limit',
      );
      expect(stepErrorSentence('speech_too_long', mcMsg, true, en, 'en')).toContain(
        'Scene 1 (MC) speech is 6.1s, exceeding the 5s scene limit',
      );
    });
  });

  it('renders localized messages for sibling_failed in English and Vietnamese', () => {
    expect(stepErrorSentence('sibling_failed', 'sibling failed', true, en, 'en')).toBe(
      enWorkflow.stepError.sibling_failed,
    );
    expect(stepErrorSentence('sibling_failed', 'sibling failed', true, vi, 'vi')).toBe(
      viWorkflow.stepError.sibling_failed,
    );
  });

  it('renders localized messages for run_cancelled in English and Vietnamese', () => {
    expect(stepErrorSentence('run_cancelled', 'Run was cancelled by user', true, en, 'en')).toBe(
      enWorkflow.stepError.run_cancelled,
    );
    expect(stepErrorSentence('run_cancelled', 'Run was cancelled by user', true, vi, 'vi')).toBe(
      viWorkflow.stepError.run_cancelled,
    );
  });

  it('maps every known step error code in both English and Vietnamese without leaking raw text', () => {
    const rawWorkerError =
      'transient retry budget exhausted after 3 redeliveries: provider masked transient failure: upstream_temporarily_unavailable';

    for (const code of KNOWN_STEP_ERROR_CODES) {
      const viText = stepErrorSentence(code, rawWorkerError, true, vi, 'vi');
      expect(viText).toBeTruthy();
      expect(viText).not.toContain(rawWorkerError);
      expect(viText).not.toContain('workflow.stepError.');

      const enText = stepErrorSentence(code, rawWorkerError, true, en, 'en');
      expect(enText).toBeTruthy();
      if (code !== 'speech_too_long') {
        expect(enText).not.toContain(rawWorkerError);
      }
      expect(enText).not.toContain('workflow.stepError.');
    }
  });

  it('covers every errorCode the backend writes on a step', () => {
    const backendCodes = [
      'input_rejected',
      'probe_failed',
      'audio_extraction_failed',
      'audio_alignment_failed',
      'audio_alignment_out_of_range',
      'provider_capability_unavailable',
      'provider_request_failed',
      'provider_response_invalid',
      'provider_timeout',
      'contract_violation',
      'run_timeout',
      'duration_exceeded',
      'no_audio_stream',
      'sibling_failed',
      'run_cancelled',
      'queue_timeout',
      'lease_expired',
      'media_disabled',
      'store_unavailable',
      'translation_invalid',
      'no_speech_detected',
      'separation_failed',
      'compose_failed',
      'voice_alignment_failed',
      'dub_disabled',
      'speech_too_long',
      'provider_quota_exceeded',
      'provider_unavailable',
      'provider_busy',
      'provider_no_capacity',
      'INSUFFICIENT_CREDITS',
      'APPROVAL_REJECTED',
      'load_template_invalid_input',
      'load_template_not_found',
      'load_template_invalid_template',
      'load_template_missing_input',
      'step_config_invalid',
      'text_validation_failed',
      'text_pattern_too_slow',
      'save_template_invalid',
      'save_template_not_owner',
      'data_store_key_not_found',
      'data_store_set_invalid',
      'data_store_set_not_owner',
      'document_encrypted',
      'document_old_format',
      'document_unreadable',
      'document_no_text',
      'document_sheet_not_found',
      'export_needs_table',
      'export_empty',
      'export_too_large',
      'delivery_no_text',
      'delivery_no_file',
      'delivery_file_too_large',
      'delivery_unclear',
      'delivery_daily_limit',
      'delivery_no_chat',
      'delivery_email_unverified',
      'workflow_call_child_delivery_not_ready',
      'table_needs_table',
      'table_column_missing',
      'table_expression_invalid',
      'table_not_a_number',
      'table_too_large',
    ];

    expect(backendCodes.filter((code) => !KNOWN_STEP_ERROR_CODES.includes(code))).toEqual([]);
  });

  it('says a message may already have arrived when a sending step was cut off', () => {
    const sentence = (type: string) =>
      stepErrorSentence('lease_expired', undefined, false, vi, 'vi', type);

    expect(sentence('telegram.deliver')).toBe(viWorkflow.stepError.delivery_reaped);
    expect(sentence('echo')).toBe(viWorkflow.stepError.reapedInline);
    expect(
      stepErrorSentence('connector_not_connected', 'x', false, en, 'en', 'slack.deliver'),
    ).toBe(enWorkflow.stepError.delivery_not_connected);
    expect(
      stepErrorSentence('connector_turned_off', 'x', false, en, 'en', 'email.deliver'),
    ).toBe('Sending over this channel is switched off right now, so nothing was sent.');
  });

  it('names the column and the row a table step stopped at', () => {
    expect(
      stepErrorSentence('table_not_a_number', 'Not a number in row 3 of column: Giá', false, vi, 'vi'),
    ).toBe('Hàng 3 của cột Giá không phải là số.');
    expect(stepErrorSentence('table_column_missing', 'No column named: a&b', false, en, 'en')).toBe(
      'The table has no column named a&b.',
    );
    expect(stepErrorSentence('table_column_missing', 'Odd.', false, en, 'en')).toBe(
      enWorkflow.stepError.table_column_missing,
    );
  });

  it('tells the member a busy provider pool is temporary, in both languages', () => {
    const fromServer = 'Too many videos are being processed right now. Try again in a few minutes.';

    expect(stepErrorSentence('provider_busy', fromServer, false, en, 'en')).toBe(
      enWorkflow.stepError.provider_busy,
    );
    expect(stepErrorSentence('provider_busy', fromServer, false, vi, 'vi')).toBe(
      viWorkflow.stepError.provider_busy,
    );
  });

  it('tells the member a pool with no free machine stopped the run without a charge, in both languages', () => {
    const fromServer = 'H3 had no free machine for 600 s';

    expect(stepErrorSentence('provider_no_capacity', fromServer, false, vi, 'vi')).toBe(
      'Máy tạo clip đang hết chỗ nên lượt này đã dừng, chưa trừ credit. Thử lại sau ít phút.',
    );
    const english = stepErrorSentence('provider_no_capacity', fromServer, false, en, 'en');
    expect(english).toBe(enWorkflow.stepError.provider_no_capacity);
    expect(english).not.toContain('H3');
  });

  it('uses AI-step context copy instead of file/media-engine copy for AI and Ad Video steps', () => {
    const aiSteps = [
      'generate_script',
      'generate_storyboard',
      'generate_speech',
      'generate_video',
      'render_video',
    ];
    const codes = [
      'run_timeout',
      'queue_timeout',
      'lease_expired',
      'contract_violation',
      'media_disabled',
    ] as const;

    for (const stepType of aiSteps) {
      for (const code of codes) {
        const viText = stepErrorSentence(code, 'raw error', true, vi, 'vi', stepType);
        expect(viText).toBe(viWorkflow.stepError.context.ai[code]);
        expect(viText.toLowerCase()).not.toContain('tệp');
        expect(viText.toLowerCase()).not.toContain('bộ xử lý media');

        const enText = stepErrorSentence(code, 'raw error', true, en, 'en', stepType);
        expect(enText).toBe(enWorkflow.stepError.context.ai[code]);
        expect(enText.toLowerCase()).not.toContain('file');
        expect(enText.toLowerCase()).not.toContain('media engine');
      }
    }

    expect(stepErrorSentence('run_timeout', 'raw error', true, vi, 'vi', 'probe')).toBe(
      viWorkflow.stepError.run_timeout,
    );
  });

  it('reads the category sentence for a code without its own sentence and never leaks the server message', () => {
    const rawError = 'NullPointerException at com.flowcortex.InternalService:42';
    expect(stepErrorSentence('unknown_future_code', rawError, true, en, 'en', undefined, 'internal')).toBe(
      enWorkflow.stepError.category.internal,
    );
    expect(stepErrorSentence(undefined, rawError, true, vi, 'vi', undefined, 'internal')).toBe(
      viWorkflow.stepError.category.internal,
    );
  });

  it('falls back to noMessage only when there is no category either', () => {
    const rawError = 'NullPointerException at com.flowcortex.InternalService:42';
    expect(stepErrorSentence('unknown_future_code', rawError, true, en, 'en')).toBe(
      enWorkflow.stepError.noMessage,
    );
    expect(stepErrorSentence(undefined, rawError, true, vi, 'vi')).toBe(
      viWorkflow.stepError.noMessage,
    );
  });

  it('uses the category sentence in Vietnamese for connector_upstream_error, not the server message', () => {
    const fromServer = 'The connected service answered 502 Bad Gateway.';
    const sentence = stepErrorSentence(
      'connector_upstream_error',
      fromServer,
      false,
      vi,
      'vi',
      'connector.call',
      'provider_error',
    );

    expect(sentence).toBe(viWorkflow.stepError.category.provider_error);
    expect(sentence).not.toContain('502');
  });

  it('keeps the code sentence for probe_failed', () => {
    expect(stepErrorSentence('probe_failed', 'raw', true, en, 'en', 'probe', 'validation')).toBe(
      "We couldn't read that file as audio or video. Upload a video or audio file (for example .mp4).",
    );
  });

  it('keeps the neutral sentence for a reaped inline step', () => {
    expect(stepErrorSentence('lease_expired', 'raw', false, en, 'en', 'echo', 'timeout')).toBe(
      enWorkflow.stepError.reapedInline,
    );
  });

  it('has a sentence for every category and an advice for every recovery in both languages', () => {
    const categories = [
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
    ];
    for (const category of categories) {
      const enText = stepErrorSentence('no_sentence_code', 'raw', true, en, 'en', undefined, category);
      const viText = stepErrorSentence('no_sentence_code', 'raw', true, vi, 'vi', undefined, category);
      for (const text of [enText, viText]) {
        expect(text).toBeTruthy();
        expect(text).not.toContain('workflow.stepError.');
        expect(text).not.toBe(enWorkflow.stepError.noMessage);
      }
      expect(viText).not.toBe(enText);
    }
    for (const recovery of ['retry', 'change_input', 'edit_workflow', 'top_up']) {
      const key = recoveryKey(recovery);
      expect(key).not.toBeNull();
      expect(en(key as string)).not.toContain('workflow.stepError.');
      expect(vi(key as string)).not.toContain('workflow.stepError.');
      expect(vi(key as string)).not.toBe(en(key as string));
    }
  });
});

describe('recoveryKey', () => {
  it('reads the English advice for each recovery', () => {
    expect(en(recoveryKey('retry') as string)).toBe('You can run this step again.');
    expect(en(recoveryKey('change_input') as string)).toBe('Start a new run with a different file or input.');
    expect(en(recoveryKey('edit_workflow') as string)).toBe(
      'Fix this step in the workflow, then start a new run.',
    );
    expect(en(recoveryKey('top_up') as string)).toBe('Top up your credits, then run this step again.');
  });

  it('gives no advice for none or a missing recovery', () => {
    expect(recoveryKey('none')).toBeNull();
    expect(recoveryKey(undefined)).toBeNull();
  });

  describe('text_validation_failed', () => {
    const fromServer =
      'Too short: 8 of at least 10 characters.\nMissing words: a&b, giảm giá.\nPattern not matched.';

    it('names every failed check in the member language', () => {
      expect(stepErrorSentence('text_validation_failed', fromServer, false, vi, 'vi')).toBe(
        'Văn bản không đạt các điều kiện của bước này: có 8 ký tự, cần ít nhất 10; thiếu a&b, giảm giá; không khớp mẫu quy định.',
      );
      expect(stepErrorSentence('text_validation_failed', fromServer, false, en, 'en')).toContain(
        'it has 8 characters, at least 10 are needed; it lacks a&b, giảm giá;',
      );
    });

    it('falls back to the plain sentence for a line it does not know', () => {
      expect(stepErrorSentence('text_validation_failed', 'Odd.', false, en, 'en')).toBe(
        enWorkflow.stepError.text_validation_failed,
      );
    });
  });

  describe('load_template_missing_input', () => {
    // Exactly what the backend TemplateLoad writes for two missing fields.
    const fromServer = 'Required input missing: productName, productImage.';

    it('names the missing fields in English', () => {
      expect(stepErrorSentence('load_template_missing_input', fromServer, false, en, 'en')).toBe(
        'Missing required template inputs: productName, productImage.',
      );
    });

    it('names the missing fields in Vietnamese without English prose', () => {
      const sentence = stepErrorSentence('load_template_missing_input', fromServer, false, vi, 'vi');

      expect(sentence).toBe('Còn thiếu đầu vào bắt buộc của mẫu: productName, productImage.');
      expect(sentence).not.toContain('Required');
    });

    it('does not entity-escape field names', () => {
      expect(
        stepErrorSentence('load_template_missing_input', 'Required input missing: a&b.', false, en, 'en'),
      ).toBe('Missing required template inputs: a&b.');
    });

    it.each([undefined, 'Something else went wrong', 'Required input missing: .'])(
      'falls back to the plain sentence when the message is %s',
      (message) => {
        expect(stepErrorSentence('load_template_missing_input', message, false, en, 'en')).toBe(
          'Some required inputs for the template are missing.',
        );
        expect(stepErrorSentence('load_template_missing_input', message, false, vi, 'vi')).toBe(
          viWorkflow.stepError.load_template_missing_input,
        );
      },
    );
  });
});
