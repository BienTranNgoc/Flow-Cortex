// Prints a Markdown comparison of two capture runs.
//
//   node capture/summary.mjs <before-dir> <after-dir>
import fs from 'node:fs';
import path from 'node:path';

const FINDINGS = {
  Overflow: (record) => countViews(record, (view) => view.overflow > 0),
  'Clipped labels': (record) => countViews(record, (view) => view.clipped.length > 0),
  'Low contrast': (record) => countViews(record, (view) => view.lowContrast.length > 0),
  'Page errors': (record) => record.pageErrors.length,
};

function countViews(record, matches) {
  return Object.values(record.views).filter(matches).length;
}

function load(dir) {
  const file = path.join(dir, 'results.json');
  return fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : null;
}

const [beforeDir, afterDir] = process.argv.slice(2);
if (!beforeDir || !afterDir) {
  console.error('usage: node capture/summary.mjs <before-dir> <after-dir>');
  process.exit(2);
}
const before = load(beforeDir);
const after = load(afterDir);

const cell = (text) => String(text).replace(/\s+/g, ' ').replaceAll('|', '\\|');
const row = (label, count) =>
  `| ${label} | ${before ? count(before) : 'no results'} | ${after ? count(after) : 'no results'} |`;

const lines = [
  '## UI capture',
  '',
  '| Routes | Before | After |',
  '| --- | --- | --- |',
  row('Captured', (records) => records.filter((record) => !record.fail).length),
  row('Failed to load', (records) => records.filter((record) => record.fail).length),
  row('Redirected', (records) => records.filter((record) => record.redirectedTo).length),
  ...Object.entries(FINDINGS).map(([label, count]) =>
    row(`With: ${label.toLowerCase()}`, (records) => records.filter(count).length),
  ),
];

const failures = [
  ...(before ?? []).map((record) => ['before', record]),
  ...(after ?? []).map((record) => ['after', record]),
].filter(([, record]) => record.fail);
if (failures.length) {
  lines.push('', '### Routes that failed', '', '| Side | Route | Reason |', '| --- | --- | --- |');
  for (const [side, record] of failures) {
    lines.push(`| ${side} | ${record.slug} | ${cell(record.fail)} |`);
  }
}

if (before && after) {
  const earlier = new Map(before.map((record) => [record.slug, record]));
  const differing = after.flatMap((record) => {
    const old = earlier.get(record.slug);
    if (!old || old.fail || record.fail) return [];
    const changes = Object.entries(FINDINGS)
      .map(([label, count]) => [label, count(old), count(record)])
      .filter(([, was, is]) => was !== is)
      .map(([label, was, is]) => `${label.toLowerCase()} ${was} → ${is}`);
    return changes.length ? [`| ${record.slug} | ${changes.join(', ')} |`] : [];
  });
  lines.push('', '### Routes whose findings differ', '');
  if (differing.length) {
    lines.push(
      'Overflow, clipped labels and low contrast count views (3 widths, 2 themes).',
      '',
      '| Route | Before → after |',
      '| --- | --- |',
      ...differing,
    );
  } else {
    lines.push('None.');
  }
}

console.log(lines.join('\n'));
