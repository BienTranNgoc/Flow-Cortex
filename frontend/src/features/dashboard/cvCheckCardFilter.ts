import type { WorkflowResponse } from '@flow-cortex/api-client';
import type { CategoryFilter } from './FilterBar';

const BUILTIN_CV_WORKFLOW_NAMES = new Set([
  'cv checker (evaluate & recommend jobs)',
  'cv checker',
]);

export function isBuiltinCvCheckWorkflow(
  workflow: Pick<WorkflowResponse, 'name' | 'visibility' | 'owned'>,
): boolean {
  if (workflow.visibility !== 'public' || workflow.owned) return false;
  const normalized = workflow.name?.trim().toLowerCase() ?? '';
  return BUILTIN_CV_WORKFLOW_NAMES.has(normalized);
}

export function isBuiltinCvWorkflowName(name: string | null | undefined): boolean {
  if (!name) return false;
  return BUILTIN_CV_WORKFLOW_NAMES.has(name.trim().toLowerCase());
}

export function normalizeBuiltinCvWorkflowName(name: string | null | undefined): string {
  if (!name) return '';
  return isBuiltinCvWorkflowName(name) ? 'CV Checker' : name;
}

const SEARCH_TERMS = [
  'cv',
  'cv checker',
  'kiểm tra cv',
  'resume',
  'pdf',
  'ats',
  'star',
  'hồ sơ',
  'việc làm',
  'jobs',
];

export function matchesCvCheckCard(query: string, category: CategoryFilter): boolean {
  if (category !== 'all' && category !== 'production') return false;
  const needle = query.trim().toLowerCase();
  if (needle === '') return true;
  return SEARCH_TERMS.some((term) => term.includes(needle));
}
