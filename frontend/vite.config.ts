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
  optimizeDeps: {
    exclude: ['pdfjs-dist'],
  },
  server: {
    // Reference machine already runs another Vite app on 5173; Vite will fall
    // back to the next free port automatically if this one is taken.
    port: 5173,
    fs: {
      allow: ['..'],
    },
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
    // nwsapi (jsdom's selector engine) caches 1000 selectors. A page whose stylesheets hold more
    // recompiles them on every getByRole, about 6 times slower, and whole-form tests pass 5 s on CI.
    // The files left out only decorate, so no test reads them.
    css: {
      include: /.+/,
      exclude: /\/(AudiencePanel|PassportCard|WordingCard|DubResult|DubStart|SegmentReview)\.css/,
    },
    testTimeout: 15_000,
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
