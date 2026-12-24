import { setToken } from '@flow-cortex/api-client';
import { QueryClientProvider } from '@tanstack/react-query';
import { act, render, waitFor } from '@testing-library/react';
import { createElement } from 'react';
import { AccountCacheReset } from '../../app/AccountCacheReset';
import type { FakeReply } from '../../test/fakeApi';
import { FakeXhr } from '../../test/fakeXhr';
import { jwt } from '../../test/jwt';
import { assetItem, callsTo, failure, newClient, ok, stubAssetApi } from './assetFixtures';
import {
  addUploads,
  clearUploads,
  getUploads,
  pendingBytes,
  removeUpload,
  retryUpload,
} from './uploadQueue';

const GRANT = '/api/v1/assets/uploads';
const CREATE = '/api/v1/assets';

const SAVED: FakeReply = { status: 201, body: assetItem(1, { source: 'library' }) };

function stubUploads(create: () => FakeReply = () => SAVED) {
  let grants = 0;
  return stubAssetApi({
    [`POST ${GRANT}`]: () => {
      grants += 1;
      return {
        status: 201,
        body: {
          uploadId: `u${grants}`,
          url: `http://store/u${grants}`,
          method: 'PUT',
          headers: { 'Content-Type': 'video/mp4' },
          expiresAt: '2030-01-01T00:00:00Z',
          maxBytes: 1000,
        },
      };
    },
    [`POST ${CREATE}`]: () => create(),
  });
}

const file = (name: string) => new File(['0123456789'], name, { type: 'video/mp4' });
const statuses = () => getUploads().map((entry) => entry.status);
const xhr = async (n: number) => {
  await waitFor(() => expect(FakeXhr.instances.length).toBeGreaterThan(n));
  return FakeXhr.instances[n]!;
};
const leaveIsGuarded = () => {
  const event = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(event);
  return event.defaultPrevented;
};

beforeEach(() => {
  FakeXhr.instances.length = 0;
  vi.stubGlobal('XMLHttpRequest', FakeXhr);
});

afterEach(() => {
  act(() => clearUploads());
  setToken(null);
  window.localStorage.clear();
  vi.unstubAllGlobals();
});

describe('upload queue', () => {
  it('sends one file at a time in the chosen order and reports its progress', async () => {
    const calls = stubUploads();
    const client = newClient();
    const invalidate = vi.spyOn(client, 'invalidateQueries');
    addUploads([file('a.mp4'), file('b.mp4')], client);

    const first = await xhr(0);
    expect(statuses()).toEqual(['sending', 'waiting']);
    expect(callsTo(calls, 'POST', GRANT)).toHaveLength(1);
    expect(callsTo(calls, 'POST', GRANT)[0]?.body).toEqual({ fileName: 'a.mp4', size: 10 });
    first.progress(7, 10);
    expect(getUploads()[0]?.percent).toBe(70);
    expect(pendingBytes(getUploads())).toBe(20);

    first.respond(200);
    await xhr(1);
    expect(statuses()).toEqual(['done', 'sending']);
    expect(callsTo(calls, 'POST', CREATE)[0]?.body).toEqual({ uploadId: 'u1', fileName: 'a.mp4' });
    expect(getUploads()[0]?.assetId).toBe('a1');
    expect(invalidate).toHaveBeenCalled();
    expect(pendingBytes(getUploads())).toBe(10);
  });

  it('cancels the running file without saving it and starts the next one', async () => {
    const calls = stubUploads();
    addUploads([file('a.mp4'), file('b.mp4')], newClient());
    const first = await xhr(0);
    const abort = vi.spyOn(first, 'abort');

    removeUpload(getUploads()[0]!.id);

    expect(abort).toHaveBeenCalled();
    await xhr(1);
    expect(getUploads().map((entry) => entry.name)).toEqual(['b.mp4']);
    expect(callsTo(calls, 'POST', CREATE)).toHaveLength(0);
  });

  it('sends a file that stopped at 70% again from the start with a new grant', async () => {
    const calls = stubUploads();
    addUploads([file('a.mp4')], newClient());
    const first = await xhr(0);
    first.progress(7, 10);
    first.failNetwork();

    await waitFor(() => expect(statuses()).toEqual(['failed']));
    expect(getUploads()[0]).toMatchObject({ percent: 70, failure: { reason: 'connection' } });
    expect(callsTo(calls, 'POST', CREATE)).toHaveLength(0);
    // A failed file takes no room until it is tried again.
    expect(pendingBytes(getUploads())).toBe(0);

    retryUpload(getUploads()[0]!.id);
    const second = await xhr(1);
    expect(second.url).toBe('http://store/u2');
    second.respond(200);
    await waitFor(() => expect(statuses()).toEqual(['done']));
  });

  it('repeats only the save when the file arrived and the save could not answer', async () => {
    let saves = 0;
    const calls = stubUploads(() => {
      saves += 1;
      return saves === 1
        ? { status: 503, body: { status: 503, detail: 'Try again later' } }
        : { status: 200, body: assetItem(1) };
    });
    addUploads([file('a.mp4')], newClient());
    (await xhr(0)).respond(200);
    await waitFor(() => expect(statuses()).toEqual(['failed']));
    expect(getUploads()[0]?.failure).toEqual({ reason: 'save', message: 'Try again later' });

    retryUpload(getUploads()[0]!.id);

    await waitFor(() => expect(statuses()).toEqual(['done']));
    expect(callsTo(calls, 'POST', GRANT)).toHaveLength(1);
    expect(callsTo(calls, 'POST', CREATE).map((call) => call.body)).toEqual([
      { uploadId: 'u1', fileName: 'a.mp4' },
      { uploadId: 'u1', fileName: 'a.mp4' },
    ]);
  });

  it('shows the reason of a refused save and starts over on retry', async () => {
    const calls = stubAssetApi({
      [`POST ${GRANT}`]: ok({ uploadId: 'u1', url: 'http://store/u1', headers: {} }),
      [`POST ${CREATE}`]: failure(400, { errors: { uploadId: 'This file is not a video.' } }),
    });
    addUploads([file('a.mp4')], newClient());
    (await xhr(0)).respond(200);
    await waitFor(() => expect(statuses()).toEqual(['failed']));
    expect(getUploads()[0]?.failure?.message).toBe('This file is not a video.');

    retryUpload(getUploads()[0]!.id);

    await xhr(1);
    expect(callsTo(calls, 'POST', GRANT)).toHaveLength(2);
  });

  it('shows the reason of a refused grant without sending anything', async () => {
    stubAssetApi({ [`POST ${GRANT}`]: failure(409, { detail: 'Not enough room.' }) });
    addUploads([file('a.mp4')], newClient());

    await waitFor(() => expect(statuses()).toEqual(['failed']));
    expect(getUploads()[0]?.failure?.message).toBe('Not enough room.');
    expect(FakeXhr.instances).toHaveLength(0);
  });

  it('asks before the tab closes only while a file is waiting or moving', async () => {
    stubUploads();
    expect(leaveIsGuarded()).toBe(false);

    addUploads([file('a.mp4')], newClient());
    expect(leaveIsGuarded()).toBe(true);

    (await xhr(0)).failNetwork();
    await waitFor(() => expect(statuses()).toEqual(['failed']));
    expect(leaveIsGuarded()).toBe(false);
  });

  it('stops and forgets everything when the member signs out', async () => {
    const calls = stubUploads();
    setToken(jwt('a'), true);
    const client = newClient();
    render(createElement(QueryClientProvider, { client }, createElement(AccountCacheReset)));
    addUploads([file('a.mp4'), file('b.mp4')], client);
    const first = await xhr(0);
    const abort = vi.spyOn(first, 'abort');

    act(() => setToken(null));

    expect(abort).toHaveBeenCalled();
    expect(getUploads()).toEqual([]);
    expect(leaveIsGuarded()).toBe(false);
    expect(FakeXhr.instances).toHaveLength(1);
    expect(callsTo(calls, 'POST', CREATE)).toHaveLength(0);
  });
});
