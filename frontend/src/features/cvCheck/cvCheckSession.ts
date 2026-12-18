export interface CvCheckSession {
  readonly cvFile: File | null;
  readonly cvText: string;
  readonly jobDescription: string;
  readonly runId: number;
}

let activeSession: CvCheckSession | null = null;
let nextRunId = 1;

export function saveCvCheckSession(
  input: Omit<CvCheckSession, 'runId'>,
): CvCheckSession {
  activeSession = { ...input, runId: nextRunId++ };
  return activeSession;
}

export function getCvCheckSession(): CvCheckSession | null {
  return activeSession;
}

export function clearCvCheckSession(): void {
  activeSession = null;
}
