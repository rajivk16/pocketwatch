// @ts-check
import { defineConfig } from 'astro/config';
import sitemap from '@astrojs/sitemap';

// SITE_URL is set for the production build (the Vercel domain); the fallback keeps local builds working.
export default defineConfig({
  site: process.env.SITE_URL ?? 'https://getpocketwatch.vercel.app',
  integrations: [sitemap()],
  build: { inlineStylesheets: 'always' },
  prefetch: true,
});
