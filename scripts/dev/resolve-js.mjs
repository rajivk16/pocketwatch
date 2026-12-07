// MCU 0.4.0 has one extensionless relative import (color_spec_2025.js -> './dynamic_color'), which Node's ESM
// resolver refuses. This hook retries such imports with '.js'. Used only by `npm run themes`.
import { register } from 'node:module';
register('data:text/javascript,' + encodeURIComponent(`
export async function resolve(spec, ctx, next) {
  try { return await next(spec, ctx); }
  catch (e) { if (spec.startsWith('.') && !spec.endsWith('.js')) return next(spec + '.js', ctx); throw e; }
}`));
