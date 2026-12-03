import postcss from 'postcss';

/**
 * The declarations of the top-level rule(s) whose selector list names `selector` exactly, joined as
 * `prop: value;`. Rules nested in an at-rule (media queries) are left out. Throws when none match,
 * so a renamed class fails the test instead of passing on an empty string.
 */
export function ruleOf(cssText: string, selector: string): string {
  const declarations: string[] = [];
  postcss.parse(cssText).each((node) => {
    if (node.type !== 'rule' || !node.selectors.includes(selector)) return;
    node.each((child) => {
      if (child.type === 'decl') declarations.push(`${child.prop}: ${child.value};`);
    });
  });
  if (declarations.length === 0) throw new Error(`No rule for selector ${selector}`);
  return declarations.join(' ');
}
