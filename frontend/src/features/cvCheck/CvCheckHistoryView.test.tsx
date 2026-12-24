import { setToken, type RunResponse, type RunStepResponse } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute, stubApi, type Handler, type RecordedCall } from '../../test/fakeApi';
import { CvCheckHistoryView } from './CvCheckHistoryView';
import type { CvCheckReport } from './cvCheckTypes';

const JOBS_PATH = '/api/v1/cv-check/jobs';
const TRANSLATE_PATH = '/api/v1/cv-check/translate';

function report(overrides: Partial<CvCheckReport> = {}): CvCheckReport {
  return {
    overallScore: 88,
    dimensions: {
      hardSkills: 90,
      experienceImpact: 85,
      softSkills: 84,
      atsCompliance: 92,
      domainRelevance: 86,
    },
    strengths: ['Strong Java backend architecture'],
    weaknesses: ['Add more latency metrics'],
    missingKeywords: [],
    rewrittenBullets: [],
    interviewQuestions: [],
    ...overrides,
  };
}

const ENGLISH_REPORT = report({
  strengths: ['Graduated with honours from Đại học Bách Khoa with a strong backend background'],
  weaknesses: ['Add measurable latency and throughput figures to each project you describe'],
});

const VIETNAMESE_REPORT = report({
  strengths: ['Kiến trúc backend Java vững chắc'],
  weaknesses: ['Cần bổ sung số liệu về độ trễ'],
});

function renderView(
  stepOverrides: Partial<RunStepResponse>,
  routes: Record<string, Handler> = {},
  runOverrides: Partial<RunResponse> = {},
): RecordedCall[] {
  const calls = stubApi(routes);
  const step: RunStepResponse = {
    id: 'r1',
    stepOrder: 1,
    type: 'evaluate_cv',
    mode: 'inline',
    status: 'completed',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    ...stepOverrides,
  };
  const run: RunResponse = {
    id: 'r1',
    status: 'completed',
    input: 'CV_Nguyen_An.pdf',
    steps: [step],
    insightPending: false,
    ...runOverrides,
  };
  renderRoute('/runs/:runId', '/runs/r1', <CvCheckHistoryView run={run} step={step} />);
  return calls;
}

function requestsTo(calls: RecordedCall[], path: string): RecordedCall[] {
  return calls.filter((call) => call.path === path);
}

describe('CvCheckHistoryView', () => {
  beforeEach(() => {
    setToken('t', true);
  });

  afterEach(async () => {
    setToken(null);
    vi.unstubAllGlobals();
    await act(() => i18n.changeLanguage('en'));
  });

  it('searches jobs only when the member asks, and once for a double click', async () => {
    const user = userEvent.setup();
    const calls = renderView(
      {
        output: JSON.stringify(
          report({
            jobProfile: {
              primaryRole: 'Java Backend Developer',
              seniority: 'Middle',
              topSkills: ['Java'],
              location: 'Hà Nội',
            },
          }),
        ),
      },
      { [`POST ${JOBS_PATH}`]: { status: 200, body: { jobs: [], searchLinks: [] } } },
    );

    await user.click(screen.getByRole('button', { name: 'Matching Jobs' }));
    const search = screen.getByRole('button', { name: 'Find matching jobs' });
    expect(
      screen.getByText('Job matches are not saved with the report. Each search uses credits.'),
    ).toBeInTheDocument();
    expect(requestsTo(calls, JOBS_PATH)).toHaveLength(0);

    fireEvent.click(search);
    fireEvent.click(search);

    expect(await screen.findByText(/No direct listings found/)).toBeInTheDocument();
    expect(requestsTo(calls, JOBS_PATH)).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Find matching jobs' })).not.toBeInTheDocument();
  });

  it.each([
    ['unavailable', /AI service is temporarily unavailable/],
    ['busy', /analysis service is overloaded/],
    ['blocked', /An error occurred while evaluating the CV/],
  ])('explains a run that failed with "%s" instead of showing the code', (code, copy) => {
    renderView(
      { status: 'error', errorCode: code, errorMessage: code },
      {},
      { status: 'error', errorMessage: code },
    );

    expect(screen.getByRole('alert')).toHaveTextContent(copy);
    expect(screen.queryByText(code)).not.toBeInTheDocument();
  });

  it('keeps an English report that quotes a Vietnamese name untranslated in English', async () => {
    const calls = renderView({ output: JSON.stringify(ENGLISH_REPORT) });

    expect(await screen.findByText(/Đại học Bách Khoa/)).toBeInTheDocument();
    expect(requestsTo(calls, TRANSLATE_PATH)).toHaveLength(0);
  });

  it('translates that English report when the interface is Vietnamese', async () => {
    await i18n.changeLanguage('vi');
    const calls = renderView(
      { output: JSON.stringify(ENGLISH_REPORT) },
      { [`POST ${TRANSLATE_PATH}`]: { status: 200, body: VIETNAMESE_REPORT } },
    );

    expect(await screen.findByText('Kiến trúc backend Java vững chắc')).toBeInTheDocument();
    expect(requestsTo(calls, TRANSLATE_PATH)).toHaveLength(1);
  });

  it('translates a Vietnamese report when the interface is English', async () => {
    const calls = renderView(
      { output: JSON.stringify(VIETNAMESE_REPORT) },
      { [`POST ${TRANSLATE_PATH}`]: { status: 200, body: report() } },
    );

    expect(await screen.findByText('Strong Java backend architecture')).toBeInTheDocument();
    await waitFor(() => expect(requestsTo(calls, TRANSLATE_PATH)).toHaveLength(1));
    expect(requestsTo(calls, TRANSLATE_PATH)[0]?.body).toMatchObject({ lang: 'en' });
  });
});
