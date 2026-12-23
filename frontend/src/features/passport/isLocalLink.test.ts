import { isLocalLink } from './isLocalLink';

describe('isLocalLink', () => {
  it.each([
    'http://localhost:5173/p/x',
    'http://127.0.0.1/p/x',
    'http://[::1]:5173/p/x',
    'http://[fd00::1]/p/x',
    'http://192.168.1.5/p/x',
    'http://10.0.0.8/p/x',
    'http://172.16.0.1/p/x',
    'http://172.31.255.1/p/x',
    'http://laptop.local/p/x',
    'http://laptop/p/x',
  ])('warns about %s', (url) => {
    expect(isLocalLink(url)).toBe(true);
  });

  it.each([
    'https://calm-river.trycloudflare.com/p/x',
    'https://10.example.com/p/x',
    'http://172.32.0.1/p/x',
    'http://8.8.8.8/p/x',
    'http://[2606:4700::1111]/p/x',
  ])('stays quiet about %s', (url) => {
    expect(isLocalLink(url)).toBe(false);
  });
});
