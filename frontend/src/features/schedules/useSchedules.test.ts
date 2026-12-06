import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { stubApi, type FakeReply } from '../../test/fakeApi';
import { useScheduleFires, useScheduleQuery } from './useSchedules';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  fire,
  firesPage,
  requestedUrls,
  schedule,
} from './schedulesFixtures';

function wrapper({ children }: Readonly<{ children: ReactNode }>) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return createElement(
    QueryClientProvider,
    { client },
    createElement(MemoryRouter, null, children),
  );
}

/** Lets pending promises settle without moving the clock. */
async function flush() {
  await act(async () => {
    for (let i = 0; i < 60; i += 1) await vi.advanceTimersByTimeAsync(0);
  });
}

function callsTo(path: string): number {
  return requestedUrls().filter((url) => url.split('?')[0] === path).length;
}

/** Real timers: lets the request chain run, then proves no further request follows. */
async function settleReal() {
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 60));
  });
}

describe('useSchedules', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('sends no schedule request while the features answer is pending', async () => {
    stubApi({ [`GET ${FEATURES_URL}`]: () => new Promise<FakeReply>(() => {}) });
    renderHook(() => useScheduleQuery('w1'), { wrapper });
    await waitFor(() => expect(callsTo(FEATURES_URL)).toBe(1));
    await settleReal();

    expect(callsTo(SCHEDULE_URL)).toBe(0);
  });

  it('sends no schedule or fires request while the switch is off', async () => {
    stubApi({ [`GET ${FEATURES_URL}`]: { status: 200, body: { schedules: false } } });
    renderHook(
      () => {
        useScheduleQuery('w1');
        useScheduleFires('w1', 0);
      },
      { wrapper },
    );
    await waitFor(() => expect(callsTo(FEATURES_URL)).toBe(1));
    await settleReal();

    expect(callsTo(SCHEDULE_URL)).toBe(0);
    expect(callsTo(FIRES_URL)).toBe(0);
  });

  it('reads a 404 of the schedule as none, not as an error', async () => {
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${SCHEDULE_URL}`]: { status: 404, body: { status: 404, detail: 'No schedule' } },
    });
    const { result } = renderHook(() => useScheduleQuery('w1'), { wrapper });

    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data).toBeNull();
  });

  it('reads the first page of fires again at 15000 ms and not at 14999 ms', async () => {
    vi.useFakeTimers();
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
      [`GET ${FIRES_URL}`]: firesPage([fire(1)]),
    });
    renderHook(() => useScheduleFires('w1', 0), { wrapper });
    await flush();
    expect(callsTo(FIRES_URL)).toBe(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(14_999);
    });
    expect(callsTo(FIRES_URL)).toBe(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1);
    });
    await flush();
    expect(callsTo(FIRES_URL)).toBe(2);
  });
});
