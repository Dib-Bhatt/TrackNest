/// <reference types="vitest" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Served from https://<user>.github.io/TrackNest/ in production.
export default defineConfig(({ command }) => ({
  base: command === 'build' ? '/TrackNest/' : '/',
  plugins: [react()],
  test: { environment: 'node' },
}));
