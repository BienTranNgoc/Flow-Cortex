/** Runs inside the page, so it may use nothing from outside its own body. */
export function probe() {
  const visible = (el) => {
    const style = getComputedStyle(el);
    const box = el.getBoundingClientRect();
    return (
      style.display !== 'none' && style.visibility !== 'hidden' && box.width > 1 && box.height > 1
    );
  };
  const name = (el) => `${el.tagName.toLowerCase()}.${String(el.className).slice(0, 40)}`;
  const hasOwnText = (el) =>
    [...el.childNodes].some((node) => node.nodeType === Node.TEXT_NODE && node.data.trim());
  const main = document.querySelector('main') || document.body;
  const everything = [...document.querySelectorAll('body *')].filter(visible);

  const insideScroller = (el) => {
    for (let parent = el.parentElement; parent; parent = parent.parentElement) {
      if (/(auto|scroll|hidden|clip)/.test(getComputedStyle(parent).overflowX)) return true;
    }
    return false;
  };
  const offscreen = everything
    .filter((el) => el.getBoundingClientRect().right > innerWidth + 1 && !insideScroller(el))
    .slice(0, 5)
    .map(name);

  const clipped = [...main.querySelectorAll('button,a,h1,h2,h3,label,th')]
    .filter(
      (el) =>
        visible(el) &&
        !el.classList.contains('sr-only') &&
        el.clientWidth > 8 &&
        el.scrollWidth > el.clientWidth + 2 &&
        getComputedStyle(el).overflowX !== 'visible',
    )
    .slice(0, 6)
    .map((el) => (el.innerText || el.getAttribute('aria-label') || name(el)).trim().slice(0, 40));

  const channels = (color) => (color.match(/[\d.]+/g) || []).map(Number);
  const luminance = ([r, g, b]) => {
    const linear = (value) => {
      const part = value / 255;
      return part <= 0.03928 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4;
    };
    return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
  };
  const isRgb = (color) => /^rgba?\(/.test(color);
  // Null when the background cannot be told from one opaque colour (image, wide-gamut, translucent).
  const backgroundOf = (el) => {
    for (let node = el; node; node = node.parentElement) {
      const style = getComputedStyle(node);
      if (style.backgroundImage !== 'none' || !isRgb(style.backgroundColor)) return null;
      const color = channels(style.backgroundColor);
      if (color.length === 3 || color[3] > 0.95) return color;
      if (color[3] > 0) return null;
    }
    return null;
  };
  const lowContrast = new Set();
  for (const el of everything) {
    if (!hasOwnText(el) || el.closest('[disabled],[aria-disabled=true]')) continue;
    const foreground = getComputedStyle(el).color;
    const text = channels(foreground);
    const background = backgroundOf(el);
    if (!background || !isRgb(foreground) || (text[3] ?? 1) < 1) continue;
    const [a, b] = [luminance(text), luminance(background)];
    const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    if (ratio < 4.5) {
      lowContrast.add(`${ratio.toFixed(2)} ${name(el)} "${el.textContent.trim().slice(0, 18)}"`);
    }
  }

  const headings = [...document.querySelectorAll('h1')].filter(visible);
  const h1 = headings[0];
  const h1Style = h1 && getComputedStyle(h1);
  const h1Box = h1 && h1.getBoundingClientRect();
  const signature = (el) => {
    const style = getComputedStyle(el);
    const height = Math.round(el.getBoundingClientRect().height);
    return [height, style.borderRadius, style.fontSize, style.fontWeight, style.paddingLeft].join('|');
  };
  const text = document.body.innerText;

  return {
    overflow: document.documentElement.scrollWidth - innerWidth,
    offscreen,
    clipped,
    lowContrast: [...lowContrast].slice(0, 8),
    h1Count: headings.length,
    h1: h1
      ? {
          text: h1.innerText.slice(0, 50),
          size: h1Style.fontSize,
          weight: h1Style.fontWeight,
          x: Math.round(h1Box.x),
          y: Math.round(h1Box.y),
        }
      : null,
    rawKeys: [
      ...new Set(
        text.match(/\b(undefined|NaN)\b|\[object Object\]|\b[a-z]+(?:\.[a-zA-Z]+){2,}\b/g) || [],
      ),
    ].slice(0, 5),
    buttons: [...main.querySelectorAll('button,a[class*="btn"],a[class*="button"]')]
      .filter(visible)
      .map(signature),
    smallTargets: everything.filter(
      (el) =>
        el.matches('button,a,input,select') &&
        getComputedStyle(el).display !== 'inline' &&
        el.getBoundingClientRect().height < 24,
    ).length,
    brokenImages: [...document.images].filter(
      (image) => image.complete && !image.naturalWidth && visible(image),
    ).length,
    fontSizes: [
      ...new Set(
        [...main.querySelectorAll('*')]
          .filter((el) => visible(el) && hasOwnText(el))
          .map((el) => getComputedStyle(el).fontSize),
      ),
    ],
    textLength: text.length,
  };
}
