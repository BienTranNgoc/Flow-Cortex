import { referenceText } from './referenceText';

describe('referenceText', () => {
  it('writes the name when it is unique', () => {
    expect(referenceText(2, [{ name: 'Intro' }, { name: 'Script' }])).toBe('{step:Script}');
  });

  it('writes the order when another step has the same name', () => {
    const steps = [{ name: 'Clip' }, { name: 'Voice' }, { name: 'Clip' }];
    expect(referenceText(1, steps)).toBe('{step:1}');
    expect(referenceText(3, steps)).toBe('{step:3}');
  });

  it('writes the order when the name holds a dot', () => {
    expect(referenceText(2, [{ name: 'a' }, { name: 'v1.2 script' }])).toBe('{step:2}');
  });

  it('writes the order for an unnamed step', () => {
    expect(referenceText(2, [{ name: 'a' }, {}])).toBe('{step:2}');
    expect(referenceText(2, [{ name: 'a' }, { name: '  ' }])).toBe('{step:2}');
  });

  it('writes the order when the name is digits only, which the server reads as an order', () => {
    expect(referenceText(3, [{ name: 'a' }, { name: 'b' }, { name: '1' }])).toBe('{step:3}');
    expect(referenceText(2, [{ name: 'a' }, { name: '007' }])).toBe('{step:2}');
    expect(referenceText(2, [{ name: 'a' }, { name: 'v1' }])).toBe('{step:v1}');
  });

  it('writes the name while the whole text is at most 255 characters, the order past that', () => {
    const textFor = (total: number) => {
      const name = 'a'.repeat(total - '{step:}'.length);
      return referenceText(2, [{}, { name }]);
    };
    expect(textFor(254)).toHaveLength(254);
    expect(textFor(254)).toMatch(/^\{step:a+\}$/);
    expect(textFor(255)).toHaveLength(255);
    expect(textFor(255)).toMatch(/^\{step:a+\}$/);
    expect(textFor(256)).toBe('{step:2}');
  });

  it('writes the order when the name holds a brace', () => {
    expect(referenceText(2, [{}, { name: 'a}b' }])).toBe('{step:2}');
    expect(referenceText(2, [{}, { name: 'a{b' }])).toBe('{step:2}');
  });
});
