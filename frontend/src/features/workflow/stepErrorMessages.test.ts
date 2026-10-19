import { stepErrorSentence } from './stepErrorMessages';

describe('stepErrorSentence', () => {
  it('shows how long the voice-over ran when it is longer than the 15-second limit', () => {
    const fromServer =
      'The approved script reads for 15.1 s, longer than the 15 s limit. Start a new run with a shorter script.';
    expect(stepErrorSentence('speech_too_long', fromServer, true)).toBe(fromServer);
  });

  it('falls back to the general sentence when the server sent no message', () => {
    expect(stepErrorSentence('speech_too_long', undefined, true)).toBe(
      'The voice-over is longer than 15 seconds. Start a new run with a shorter script.',
    );
  });
});
