# Pocketwatch site

The landing page at the project's Vercel URL: Astro (static) with Anime.js 4. `DESIGN.md` holds the concept,
palette, type and motion brief.

```sh
npm ci
npm run dev       # http://localhost:4321
npm run build     # static output in dist/
npm run check     # type-check
```

Content lives in `src/data/site.ts`. The checksums and APK certificate come from `src/data/release.json`, which
`scripts/release.sh` rewrites for every release; the Claude Code prompts on `/setup` are read from
`../docs/SETUP-WITH-CLAUDE.md` at build time.

Deploying: import the repository in Vercel with **Root Directory** set to `site`. `vercel.json` sets the build and
the security headers.

Live at https://getpocketwatch.vercel.app.

Fonts: Google Sans Flex and Google Sans Code (SIL Open Font License, see `public/fonts/`), subset to Latin.
