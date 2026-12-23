/// <reference types="vitest" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath, URL } from 'node:url';

// https://vitejs.dev/config/
export default defineConfig({
  plugins: [tailwindcss(), react()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    // Reference machine already runs another Vite app on 5173; Vite will fall
    // back to the next free port automatically if this one is taken.
    port: 5173,
    // Same-origin like the nginx image: the backend sends no CORS headers.
    proxy: {
      '/api': 'http://localhost:8080',
      '/.well-known/oauth-authorization-server': 'http://localhost:8080',
    },
  },
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    // jsdom's selector engine remembers 1000 selectors; past that every style lookup compiles them all
    // again and the run page's tests time out. These files only decorate, so no test reads them.
    css: {
      include: /.+/,
      exclude: /\/(AudiencePanel|PassportCard|WordingCard|DubResult|DubStart|SegmentReview)\.css/,
    },
    include: ['src/**/*.{test,spec}.{ts,tsx}'],
    coverage: {
      provider: 'v8',
      reporter: ['text-summary', 'html', 'lcov'],
      reportsDirectory: './coverage',
      all: true,
      include: ['src/**/*.{ts,tsx}'],
      exclude: [
        'src/**/*.{test,spec}.{ts,tsx}',
        'src/test/**',
        'src/**/*.d.ts',
        'src/main.tsx',
      ],
      // Measures only — add thresholds once you know the real number.
    },
  },
});
