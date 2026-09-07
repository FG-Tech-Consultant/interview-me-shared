# Spec 035 — Local Job-Share Images (no LLM)

**Wave target:** 37 — distribution
**Status:** discussion + recommendation (not yet a build spec)
**Author:** Claude (drafted from Fernando's request 2026-05-06)
**Pairs with:** Spec 034 (LinkedIn post draft) — same dialog, second tab

---

## Problem

When a recruiter shares a job post on LinkedIn / Twitter / WhatsApp / a Telegram channel, the link generates an OpenGraph preview pulled from the public job page. That preview is small, generic, and competes against everyone else's similarly-generic Gupy / Greenhouse / Lever preview.

What recruiters actually want is a **branded, eye-catching share image** they can attach manually to a LinkedIn / IG / Twitter post, like the ones companies post for talks, events, hires:

```
+----------------------------------------------+
| [Company logo]  Acme Corp                    |
|                                              |
|         WE'RE HIRING                         |
|         Senior Backend Engineer              |
|                                              |
|    São Paulo · Remote · BRL R$25k–35k        |
|    Java · Kotlin · Postgres · AWS            |
|                                              |
|    [Brand-color corner accent]               |
|    apply: apps.fhgomes.com/.../senior-be     |
+----------------------------------------------+
```

Today we don't ship this. Manual designs in Canva take ~10 min per job and result drifts from brand. **Goal: 1-click, no design tool, brand-consistent.**

The original ask was *"is there a Canva-like lib that generates dynamic images locally without an LLM?"*. Yes — and the recommendation matters because LLM image gen (DALL-E, SDXL) is expensive (~3 cents/image), slow (15-40s), and aesthetically non-deterministic. We don't need creativity here — we need a clean template + dynamic text/colors/logos.

## Recommended approach: **Satori + Resvg** (server-side, JSX-driven)

[Satori](https://github.com/vercel/satori) is the engine Vercel built for OpenGraph image generation. It accepts JSX-shaped objects + a font, outputs **SVG**. [Resvg](https://github.com/yisibl/resvg-js) (or `sharp`) converts the SVG to PNG.

**Why it fits**:

| Property | Satori | DALL-E / SDXL | HTML→PNG (puppeteer) | Server-side Canvas |
|---|---|---|---|---|
| Cost per image | ~0 (CPU only) | ~$0.03 | ~0 (heavy) | ~0 |
| Latency | <500ms | 15-40s | 3-8s | <300ms |
| Determinism | ✅ same input → same output | ❌ stochastic | ✅ | ✅ |
| Brand control | ✅ (template = JSX, full Tailwind subset) | ❌ | ✅ | ⚠️ low-level |
| Memory footprint | ~30 MB (Node) | N/A (API) | ~300 MB (Chromium) | ~10 MB |
| Skill required | React/JSX | prompt eng. | DOM + CSS | imperative draw API |
| Headless dep | none | external API | bundled Chromium | none |

Satori wins on every axis we care about. It's open-source (MPL-2.0), maintained by Vercel, and has Node + Edge runtime support. Its only quirk: **subset of CSS** — flexbox-only layout (no grid), limited filter effects, manual font loading. For our template that's a feature (forces simplicity).

### Alternative: **HTML5 Canvas API directly (browser-side)**

If we don't want a Node-side dep at all, the same template can be drawn in the browser with `<canvas>` + `OffscreenCanvas`. Pro: zero backend cost. Con: fonts and image-loading are async + finicky cross-origin. Acceptable for v1 if Satori turns out to be 100KB of node_modules we don't want.

### Not recommended

- **`html-to-image` / `dom-to-image`** — works but font/CORS issues; output quality varies per browser.
- **`puppeteer` / `playwright` headless** — overkill, 300 MB Chromium + slow boot.
- **SVG-only** — LinkedIn / Instagram don't render SVG previews, you need PNG/JPG.
- **DALL-E 3 / SDXL** — wrong tool. We have a deterministic template, not a creative ask.

### Decision

**Ship Satori + Resvg (server-side) for v1**. If memory/footprint concerns appear in PROD telemetry, fall back to client-side Canvas in a v2.

## ICP fit

- Same as spec 034 (C5 + C8). The image and the post are bundled — recruiter clicks once, gets text + image, posts both.
- Wedge 1 anti-Gupy: candidate-facing companies look more polished than Gupy users.

## User stories

| ID | Priority | Story |
|---|---|---|
| US-1 | P1 | As a recruiter on a published job, I see "Download share image" alongside the LinkedIn draft button. |
| US-2 | P1 | I click it; <2s later a 1200×630 PNG (LinkedIn / Twitter standard) downloads. |
| US-3 | P1 | The image uses the company brandColor, logo (if present), tagline, role title, role family chip, location, salary range (if disclosed), top 4 skills. |
| US-4 | P2 | I can pick from 3 layouts (default / minimal / data-rich). Aspect-ratio toggle: 1200×630 LinkedIn-OG / 1080×1080 Instagram-square / 1080×1920 Instagram-story. |
| US-5 | P2 | The image is also exposed as `<meta property="og:image">` on the public job page (auto-generated, cached). |
| US-6 | P3 | I can preview the image inline before downloading; "Regenerate" is free (server cache by job-version + layout key). |
| US-7 | P3 | If brandColor fails WCAG AA against white text, the layout flips to dark-text mode (already handled by `pickReadableTextColor`). |

## Acceptance criteria

| # | Given | When | Then |
|---|---|---|---|
| AC-1 | Job is `ACTIVE` with brandColor + tagline + 4 skills | Recruiter clicks Download | PNG downloaded, 1200×630, <250 KB, brand-coherent |
| AC-2 | Job is `DRAFT` | The CTA renders | Disabled, tooltip "publish first" |
| AC-3 | Brand color fails WCAG AA | (default layout) | Layout switches to dark-text variant; verified via golden-image hash |
| AC-4 | The `og:image` meta tag is hit by a LinkedIn crawler | (first hit) | Image generated on-demand, cached for 24h, served from `Cache-Control: public, max-age=86400` |
| AC-5 | Logo URL is invalid (404 or CORS-blocked) | Generate clicked | Falls back to brand-color circle with company initials (same as today's chat-widget avatar) |
| AC-6 | Cross-tenant attempt | Recruiter A tries to download image for tenant B | 404 |
| AC-7 | Job is updated (title / brand / skills) | Cached image is invalidated | Next hit regenerates |
| AC-8 | Server CPU spike (template loop) | (load test) | <500ms p50, <1.5s p99 at 50 RPS |

## Surface area

### Backend

- New service `JobShareImageService` — accepts `(jobId, layout, aspect)`, returns `byte[]` (PNG).
- Internally: build a Satori-friendly JSX-like tree (or use a small templating layer), pass to Satori → SVG → Resvg → PNG.
- Cache: Caffeine in-memory, key = `(tenantId, jobId, lastUpdatedAt epoch, layout, aspect)`. TTL 24h or until `JobPosting.updatedAt` advances.
- New endpoint: `GET /api/public/jobs/{companySlug}/{jobSlug}/share-image.png?layout=default&aspect=og` — public (no auth), tenant-scoped via slug, content-type `image/png`.
- Use it as the canonical `og:image` in the public job page meta (replace the current generic preview).
- Free for the recruiter (no coin debit; this is a *distribution* asset, not an LLM call).
- Liquibase: none (no persistence).

### Backend deps

- `@vercel/satori` — Node lib (~150 KB)
- `@resvg/resvg-js` — native SVG→PNG (~5 MB binary, includes WOFF/TTF support)
- 1 bundled font (Inter + Inter-Bold WOFF2) shipped under `src/sboot/src/main/resources/fonts/`
- Total footprint: <10 MB on the server image.

### Backend service stack note

Spring Boot is Java; the Satori path is Node. Two options:

1. **Sidecar**: tiny Node Express server (`mcp/` already runs Node) — Spring backend POSTs the JSON template to `localhost:7777/render-share-image`, gets PNG back. Pros: clean isolation; cons: an extra container.
2. **Subprocess**: shell out to a Node CLI from Java per-render. Pros: no extra container; cons: subprocess fork cost ~50ms per call.

Recommendation: **Option 1 (sidecar)** — same `mcp/` repo can host a `share-image-renderer` worker. If the sidecar is down, fall back to a static placeholder.

### Frontend

- "Download share image" button in `LinkedInPostDraftDialog` (spec 034) and on the admin job detail page.
- Optional: inline preview `<img>` showing what they'll get.
- Layout/aspect toggles.

### E2E

- POM `e2e/src/pages/JobShareImagePanel.ts`.
- 4 tests: download triggers, PNG mime + size assertions, layout toggle changes hash, og:image tag is the canonical URL.

## Out of scope (v1.0)

- ❌ Animated formats (GIF / video / Lottie).
- ❌ Custom layouts uploaded by tenants.
- ❌ Multi-image carousels (LinkedIn carousels need 1080×1080 × N — defer).
- ❌ Direct upload to LinkedIn / IG via API.
- ❌ Image editing UI (cropping, text resize, etc.) — pick a template, that's it.

## Success metrics

- **Adoption**: % of jobs with ≥1 share-image download in first 7 days post-publish.
- **OG performance**: click-through rate from social → public job page (vs jobs that don't trigger the og:image regeneration — measurable via the analytics CTA snippet on Wave 0+10 surfaces).
- **Server cost**: p50 + p99 render latency. If p99 > 2s, switch to client-side Canvas fallback.

## Open questions

1. **Sidecar vs subprocess**: Fernando prefer to add another container or take the subprocess hit? (My rec: sidecar.)
2. **Canva-style branding flexibility**: do we ship just 3 layouts in v1 or open it to admin-uploaded background images? (My rec: 3 fixed layouts; admin-upload in v2.)
3. **Non-English typography**: `<lang>` Inter font supports Latin/Cyrillic/Greek but not Asian scripts. Ship Inter only? Or bundle Noto Sans for ASCII-fallback safety?
4. **Compression**: PNG quality target — ≤250KB at 1200×630? Or accept up to 600KB for higher fidelity?
5. **WhatsApp share**: WhatsApp scrapes the og:image at low res (320×170). Should we also expose a `&aspect=whatsapp` thumbnail variant? (My rec: skip for v1.)

## Deps + sequencing

- Pairs naturally with Spec 034 (LinkedIn draft). Build them together = single dialog with both outputs.
- Independent of Spec 033 (no LLM = no prompt to customize).
- Independent of Wave 28 (no audit trail needed for asset generation).

---

**Estimated scope**: ~18h (backend sidecar + service ~9h, frontend ~5h, e2e ~4h). Could squeeze to 12h if we ship subprocess instead of sidecar.
