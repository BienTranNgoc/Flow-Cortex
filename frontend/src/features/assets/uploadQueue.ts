import {
  ApiError,
  authHeaders,
  createAsset,
  requestAssetUpload,
  unwrap,
} from '@flow-cortex/api-client';
import type { QueryClient } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';
import { problemDetailOf } from '../../lib/problemMessage';
import { UploadFailedError, uploadFile } from '../workflow/uploadFile';
import { invalidateAssets } from './assetsApi';

export type UploadStatus = 'waiting' | 'sending' | 'saving' | 'done' | 'failed';

export interface UploadFailure {
  /** `connection`: the sending broke off; `save`: the file arrived but saving it got no answer. */
  readonly reason: 'connection' | 'save' | 'other';
  /** The server's own sentence, when it sent one. */
  readonly message?: string | undefined;
}

export interface UploadEntry {
  readonly id: string;
  readonly name: string;
  readonly size: number;
  readonly status: UploadStatus;
  readonly percent: number;
  readonly failure?: UploadFailure | undefined;
  readonly assetId?: string | undefined;
}

interface Job {
  entry: UploadEntry;
  readonly file: File;
  readonly client: QueryClient;
  controller: AbortController;
  /** Set once the whole file is in the store and a retry may repeat the save alone. */
  uploadId?: string | undefined;
}

// Outside React, so sending goes on while the member visits other pages.
let jobs: Job[] = [];
let snapshot: readonly UploadEntry[] = [];
let sequence = 0;
const listeners = new Set<() => void>();

const isBusy = (entry: UploadEntry) =>
  entry.status === 'waiting' || entry.status === 'sending' || entry.status === 'saving';

function warnBeforeLeaving(event: BeforeUnloadEvent) {
  event.preventDefault();
  event.returnValue = '';
}

function emit() {
  snapshot = jobs.map((job) => job.entry);
  if (snapshot.some(isBusy)) window.addEventListener('beforeunload', warnBeforeLeaving);
  else window.removeEventListener('beforeunload', warnBeforeLeaving);
  listeners.forEach((listener) => listener());
}

function update(job: Job, change: Partial<UploadEntry>) {
  if (!jobs.includes(job)) return;
  job.entry = { ...job.entry, ...change };
  emit();
}

function failureOf(error: unknown, saving: boolean): UploadFailure {
  if (error instanceof ApiError) {
    return {
      reason: saving ? 'save' : 'other',
      message: Object.values(error.problem?.errors ?? {})[0] ?? problemDetailOf(error),
    };
  }
  if (saving) return { reason: 'save' };
  const refused = error instanceof UploadFailedError && error.status !== null;
  return { reason: refused ? 'other' : 'connection' };
}

async function run(job: Job) {
  const { signal } = job.controller;
  const fileName = job.file.name;
  try {
    if (job.uploadId === undefined) {
      update(job, { status: 'sending', percent: 0 });
      const grant = await unwrap(
        requestAssetUpload({ fileName, size: job.file.size }, { ...authHeaders(), signal }),
      );
      if (signal.aborted) return;
      await uploadFile(
        grant.url,
        job.file,
        grant.headers,
        (percent) => update(job, { percent }),
        signal,
      );
      if (signal.aborted) return;
      job.uploadId = grant.uploadId;
    }
    update(job, { status: 'saving', percent: 100 });
    const asset = await unwrap(createAsset({ uploadId: job.uploadId, fileName }, authHeaders()));
    if (signal.aborted) return;
    update(job, { status: 'done', assetId: asset.id });
    void invalidateAssets(job.client);
  } catch (error) {
    if (signal.aborted) return;
    // Saving twice is safe, so an unanswered or failed save keeps its upload; a refusal does not.
    if (error instanceof ApiError && error.status < 500) job.uploadId = undefined;
    update(job, { status: 'failed', failure: failureOf(error, job.entry.status === 'saving') });
  } finally {
    pump();
  }
}

function pump() {
  if (jobs.some(({ entry }) => entry.status === 'sending' || entry.status === 'saving')) return;
  const next = jobs.find(({ entry }) => entry.status === 'waiting');
  if (next) void run(next);
}

export function addUploads(files: readonly File[], client: QueryClient): void {
  for (const file of files) {
    sequence += 1;
    jobs.push({
      entry: {
        id: `upload-${sequence}`,
        name: file.name,
        size: file.size,
        status: 'waiting',
        percent: 0,
      },
      file,
      client,
      controller: new AbortController(),
    });
  }
  emit();
  pump();
}

export function retryUpload(id: string): void {
  const job = jobs.find(({ entry }) => entry.id === id);
  if (!job || job.entry.status !== 'failed') return;
  job.controller = new AbortController();
  update(job, { status: 'waiting', percent: 0, failure: undefined });
  pump();
}

/** Cancel, Discard and Hide: the row goes, and anything still being sent for it stops. */
export function removeUpload(id: string): void {
  jobs.find(({ entry }) => entry.id === id)?.controller.abort();
  jobs = jobs.filter(({ entry }) => entry.id !== id);
  emit();
  pump();
}

/** The account was left: nothing of it may be sent or shown to the next one. */
export function clearUploads(): void {
  const dropped = jobs;
  jobs = [];
  dropped.forEach((job) => job.controller.abort());
  emit();
}

export function getUploads(): readonly UploadEntry[] {
  return snapshot;
}

/** Bytes on their way to becoming assets, which the storage check counts as taken. */
export function pendingBytes(entries: readonly UploadEntry[]): number {
  return entries.reduce((sum, entry) => (isBusy(entry) ? sum + entry.size : sum), 0);
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function useUploads(): readonly UploadEntry[] {
  return useSyncExternalStore(subscribe, getUploads);
}
