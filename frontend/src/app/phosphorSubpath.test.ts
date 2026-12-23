import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const appRoot = process.cwd();

const GUARDED_FILES = [
  'src/features/auth/PasswordRevealButton.tsx',
  'src/features/chat/RowMenu.tsx',
  'src/features/chat/memory/FactRow.tsx',
  'src/features/chat/memory/MemoryPage.tsx',
  'src/features/dashboard/SearchBar.tsx',
  'src/features/onboarding/JourneyDialog.tsx',
  'src/features/support/RequestForm.tsx',
  'src/features/support/SupportPanel.tsx',
  'src/features/workflow/RunEvalBar.tsx',
  'src/features/workflow/StoredOutputDownload.tsx',
  'src/features/workflow/WorkflowsListPage.tsx',
] as const;

const PHOSPHOR_IMPORT = /from\s+['"](@phosphor-icons\/react[^'"]*)['"]/g;
const CSR_SUBPATH = /^@phosphor-icons\/react\/dist\/csr\/[A-Z][A-Za-z0-9]*$/;

function phosphorViolations(file: string, source: string): string[] {
  const violations: string[] = [];
  for (const match of source.matchAll(PHOSPHOR_IMPORT)) {
    const specifier = match[1];
    if (specifier && !CSR_SUBPATH.test(specifier)) {
      violations.push(`${file}: ${specifier}`);
    }
  }
  return violations;
}

describe('phosphor subpath import guard', () => {
  it('flags barrel imports and accepts CSR subpath imports', () => {
    expect(
      phosphorViolations('src/a.tsx', "import { X } from '@phosphor-icons/react';"),
    ).toEqual(['src/a.tsx: @phosphor-icons/react']);
    expect(
      phosphorViolations('src/b.tsx', "import { X } from '@phosphor-icons/react/dist/csr/X';"),
    ).toEqual([]);
  });

  it('imports Phosphor icons via CSR subpaths instead of the root barrel', () => {
    const violations = GUARDED_FILES.flatMap((file) => {
      const source = readFileSync(resolve(appRoot, file), 'utf8');
      return phosphorViolations(file, source);
    });
    expect(violations).toEqual([]);
  });
});
