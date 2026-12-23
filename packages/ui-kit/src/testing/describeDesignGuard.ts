import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { checkRecordFile, readAppSources, undeclaredTokens } from './designGuard';

/** Registers the guard for the app whose directory vitest runs from; `workspace` is its npm name. */
export function describeDesignGuard(workspace: string): void {
  const appRoot = process.cwd();
  const sources = readAppSources(appRoot);

  describe('design guard', () => {
    it('scans the stylesheets and components of the app', () => {
      expect(sources.some(({ file }) => file === 'src/styles/tokens.css')).toBe(true);
      expect(sources.some(({ file }) => file.endsWith('.tsx'))).toBe(true);
    });

    it('reads only tokens that are declared', () => {
      expect(undeclaredTokens(sources)).toEqual([]);
    });

    it('keeps every hand-written copy at its recorded count', () => {
      const differences = checkRecordFile({
        sources,
        recordPath: join(appRoot, 'src/app/designGuard.baseline.json'),
        updateCommand: `UPDATE_DESIGN_GUARD=1 npm test -w ${workspace} -- designGuard`,
        update: process.env.UPDATE_DESIGN_GUARD === '1',
      });
      expect(differences).toEqual([]);
    });
  });
}
