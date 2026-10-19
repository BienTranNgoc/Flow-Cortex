/** Every `errorCode` the server writes on a step, with the sentence a member reads for it. */
const SENTENCES: Record<string, string> = {
  input_rejected: "We couldn't use that uploaded file. Upload it again.",
  probe_failed:
    "We couldn't read that file as audio or video. Upload a video or audio file (for example .mp4).",
  lease_expired: 'The media engine stopped responding. Try running again.',
  queue_timeout: 'The media engine was too busy to start this in time. Try running again.',
  run_timeout: 'This file took too long to process and was stopped. Try a shorter file.',
  media_disabled: 'The media engine is switched off right now.',
  contract_violation: 'The media engine rejected this job. Try again later.',
  speech_too_long:
    'The approved script is too long for the 10-second video. Start a new run with a shorter script.',
  APPROVAL_REJECTED: 'You rejected this content, so the run stopped.',
  duration_exceeded:
    'This video is longer than 60 seconds. Trim it to 60 seconds or less and start again.',
  no_audio_stream: 'This video has no sound to dub. Upload a video with speech.',
  no_speech_detected: "We couldn't hear any speech to dub in this video.",
  translation_invalid: 'The translation came back incomplete. Try running again.',
  separation_failed: "We couldn't separate the music from the voice in this video.",
  compose_failed: "We couldn't build the final video. Try running again.",
  provider_quota_exceeded: "Today's free AI quota is used up. Try again later.",
  provider_unavailable: "The AI service isn't answering right now. Try again in a few minutes.",
  store_unavailable: "We couldn't save part of this result. Try running again.",
  voice_alignment_failed: "We couldn't match the AI voice to the lines. Try running again.",
  dub_disabled:
    'Vietnamese dubbing was switched off while this video was being processed. Start again later.',
};

/** A dub run reads these codes in its own words, whichever step — worker or inline — hit them. */
const DUB_SENTENCES: Record<string, string> = {
  run_timeout:
    'This step took longer than expected and was stopped. Try again later, or try a shorter part of the video.',
  APPROVAL_REJECTED: 'You cancelled this video.',
};

/** Codes a member caused on purpose, so no error code is shown under the sentence. */
const DUB_CODELESS: ReadonlySet<string> = new Set(['APPROVAL_REJECTED']);

/** The reaper closes inline steps with these codes too, and those never reached the media engine. */
const REAPED_CODES: ReadonlySet<string> = new Set([
  'queue_timeout',
  'lease_expired',
  'run_timeout',
]);
const REAPED_INLINE = 'This step stopped before it finished. Try running again.';

/** Codes whose server message is written for members and carries specifics the sentence lacks. */
const MEMBER_MESSAGE_CODES: ReadonlySet<string> = new Set(['speech_too_long']);

export const NO_MESSAGE = 'This step stopped with an error.';

/**
 * A step failure in the member's words. A failure without a known code (an engine error such as an
 * unknown step type) carries a message the server already wrote for members, so it is shown as is.
 * Unless the step is known to run on the media engine, a reaped step gets the neutral sentence.
 * A step of a dub run reads the dub sentence for a code that has one, before any of that.
 */
export function stepErrorSentence(
  code: string | undefined,
  message: string | undefined,
  remote: boolean,
  dub = false,
): string {
  const dubSentence = dub && code ? DUB_SENTENCES[code] : undefined;
  if (dubSentence) {
    return dubSentence;
  }
  if (code && REAPED_CODES.has(code) && !remote) {
    return REAPED_INLINE;
  }
  if (code && MEMBER_MESSAGE_CODES.has(code) && message) {
    return message;
  }
  return (code ? SENTENCES[code] : undefined) ?? message ?? NO_MESSAGE;
}

/** Whether the step's error code is shown under its sentence. */
export function showsErrorCode(code: string | undefined, dub: boolean): boolean {
  return Boolean(code) && !(dub && code && DUB_CODELESS.has(code));
}
