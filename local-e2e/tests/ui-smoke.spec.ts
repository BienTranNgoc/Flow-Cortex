import fs from 'node:fs';
import path from 'node:path';
import { expect, test } from '@playwright/test';

test.describe('Flow-Cortex UI Smoke Test', () => {
  test('loads landing/login page, inventories interactive elements, captures screenshot, and has no console errors', async ({
    page,
  }) => {
    const consoleErrors: string[] = [];
    const pageErrors: string[] = [];

    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        const text = msg.text();
        if (!text.includes('status of 401')) {
          consoleErrors.push(text);
        }
      }
    });
    page.on('pageerror', (err) => {
      pageErrors.push(err.message);
    });

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.locator('button, a, input').first().waitFor({ state: 'visible', timeout: 10000 });
    await page.waitForTimeout(1000);

    const inventory = await page.evaluate(() => {
      const isVisible = (el: Element): boolean => {
        const style = window.getComputedStyle(el);
        const rect = el.getBoundingClientRect();
        return (
          style.display !== 'none' &&
          style.visibility !== 'hidden' &&
          rect.width > 0 &&
          rect.height > 0
        );
      };

      const buttons = Array.from(document.querySelectorAll('button'))
        .filter(isVisible)
        .map((el) => ({
          text: el.innerText.trim() || el.getAttribute('aria-label') || '(no-label)',
          type: el.getAttribute('type') || 'button',
          disabled: el.disabled,
        }));

      const links = Array.from(document.querySelectorAll('a'))
        .filter(isVisible)
        .map((el) => ({
          text: el.innerText.trim() || el.getAttribute('aria-label') || '(no-label)',
          href: el.getAttribute('href') || '',
        }));

      const inputs = Array.from(document.querySelectorAll('input'))
        .filter(isVisible)
        .map((el) => ({
          type: el.getAttribute('type') || 'text',
          name: el.getAttribute('name') || '',
          id: el.getAttribute('id') || '',
          placeholder: el.getAttribute('placeholder') || '',
        }));

      return { url: window.location.href, title: document.title, buttons, links, inputs };
    });

    console.log('=== Page Inventory ===');
    console.log(`URL: ${inventory.url}`);
    console.log(`Title: ${inventory.title}`);
    console.log(`Buttons (${inventory.buttons.length}):`, JSON.stringify(inventory.buttons, null, 2));
    console.log(`Links (${inventory.links.length}):`, JSON.stringify(inventory.links, null, 2));
    console.log(`Inputs (${inventory.inputs.length}):`, JSON.stringify(inventory.inputs, null, 2));

    const screenshotPath = path.resolve(__dirname, '../screenshots/landing.png');
    fs.mkdirSync(path.dirname(screenshotPath), { recursive: true });
    await page.screenshot({ path: screenshotPath, fullPage: true });

    expect(pageErrors, `Uncaught page errors: ${pageErrors.join(' | ')}`).toEqual([]);
    expect(consoleErrors, `Console errors detected: ${consoleErrors.join(' | ')}`).toEqual([]);
  });
});
