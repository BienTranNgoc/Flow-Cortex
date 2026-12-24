/** A script card payload and its message, for the tests of the card. */
export const SCRIPT_PAYLOAD = {
  type: 'video_script',
  state: 'pending',
  version: 1,
  revision: 0,
  title: 'Morning coffee',
  titleByAssistant: true,
  audio: 'VOICE_FEMALE',
  audioByAssistant: true,
  photos: [{ uploadId: 'u1', fileName: 'stall.jpg' }],
  scenes: [
    {
      id: 's1',
      narration: 'Open from 6 every morning.',
      source: 'photo',
      uploadId: 'u1',
      picture: 'A stall',
    },
    { id: 's2', narration: 'Slow drip coffee.', source: 'ai', picture: 'A filter over a glass' },
  ],
  assumptions: [{ sceneId: 's1', text: 'The stall opens at 6.', quote: 'from 6' }],
  notes: [],
};

export const scriptMessage = (payload: object = {}) => ({
  id: 'm1',
  seq: 2,
  role: 'assistant',
  kind: 'card',
  body: '',
  status: 'done',
  payload: { ...SCRIPT_PAYLOAD, ...payload },
});
