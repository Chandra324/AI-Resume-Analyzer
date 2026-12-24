# AI-Resume-Analyzer

Upload your resume once. The AI extracts your skills, searches LinkedIn, Adzuna (Naukri/Indeed aggregator) and
company career portals, scores every job against your profile (0–100%), and writes a tailored cover letter per job.
The final "apply" click stays manual.

## Stack
Spring Boot 3.5 · Spring AI (OpenAI) · Jsoup · PDFBox · plain HTML/JS frontend (no build step)

## Run
Requirements: Java 21, Maven 3.9+.

```
set OPENAI_API_KEY=sk-...          (PowerShell: $env:OPENAI_API_KEY="sk-...")
mvn spring-boot:run
```
Open http://localhost:8080 (or run `run.cmd`).

Optional env vars: `ADZUNA_APP_ID`, `ADZUNA_APP_KEY` (free at https://developer.adzuna.com/) for real job listings.
Defaults (role, experience, location) are in `src/main/resources/application.properties`.

## Using it
1. **Resume** tab: paste text or choose a PDF / DOCX / TXT file → "Extract profile".
2. **Job search** tab: search jobs or company career portals; results are ranked by match score.
   "Cover letter" generates a tailored letter for a job.
3. **Analyze vs JD** tab: compare your resume with a pasted job description.

## API (`/api/v1/resume`)
| Method | Path | Purpose |
|---|---|---|
| POST | `/upload` | `{ "resumeText": "..." }` → profile |
| POST | `/upload-file` | multipart `file` (PDF/DOCX/TXT) → profile |
| POST | `/search` | `{ "platform": "both\|linkedin\|adzuna" }` → ranked jobs |
| POST | `/career-portals` | ranked jobs from company career pages |
| POST | `/cover-letter` | job JSON → `{ "coverLetter": "..." }` |
| POST | `/analyze` | `{ "resumeText", "jobDescription" }` → ATS-style analysis |
| GET | `/profile` | stored profile |

## How the search works (all driven by your resume, fresh every time)
- Queries are built from the resume: every target role plus skill titles ("Java Spring Boot Developer"…), run against
  your city, India-wide and other hubs. Skills decide relevance, seniority decides ranking.
- Sources: LinkedIn jobs (read by the server only; the browser never opens linkedin.com), Adzuna (with keys), ~57 company
  career boards (Greenhouse/Lever/Ashby/SmartRecruiters/Workable/Recruitee), Remotive, Himalayas, Remote OK,
  We Work Remotely, Hacker News "Who is hiring", and LinkedIn "we are hiring" posts (best effort).
- Every job is tagged GCC / MNC / Services / Product / Startup / Staffing / Other (heuristic from the company name) and can
  be filtered. Small and unknown companies are kept, not dropped.
- Boards are re-fetched on each search (`boards.cache-seconds`, default 60). If a source is throttled or blocked, the
  page says so under the search button.

## Known limitations
- LinkedIn throttles bursts (HTTP 429): a heavy run may return fewer jobs; wait a minute and search again.
- LinkedIn "we are hiring" posts come from a public search engine that often blocks automated requests; a Google
  link is provided as a fallback.
- The profile is stored in memory under a single session (one user; lost on restart).
- Scanned/image PDFs are not supported (no OCR).
- Many career sites render with JavaScript, so scraping often falls back to "View openings" links.
- Auto-apply is intentionally not implemented (`/auto-apply` returns 501).

## Dashboard: upload → Analyze → results (stored jobs + background sync)
Open http://localhost:8080 → **Dashboard** tab → choose a resume → **Analyze**. The older tabs still work.

- **Resumes** are stored in an embedded H2 file database (`./data`, git-ignored), keyed by a hash of their text. The AI
  extracts the profile only when a resume is new or changed; the same resume is reused instantly.
- **Jobs** are synchronised in the background (first run ~20 s after start, then hourly) into the same database:
  upserted without duplicates, changed postings updated, closed postings detected, last sync time shown on the page.
  Providers: company boards (Greenhouse/Lever/Ashby/SmartRecruiters/Workable/Recruitee, no key), Adzuna
  (`ADZUNA_APP_ID`/`ADZUNA_APP_KEY`), JSearch (`JSEARCH_API_KEY`, RapidAPI), Jooble (`JOOBLE_API_KEY`). A provider
  without a key is skipped. LinkedIn scraping is **not** part of the scheduled sync (use the old Job search tab).
- **Matching** = skill + alias matching, experience, location, remote eligibility and job type, plus embedding similarity
  (`ollama pull nomic-embed-text`; optional, scores fall back to rule-based without it). Every result is cached per
  resume/job and recomputed only when the resume, the job, the scoring version or the embedding model changes.

| Method | Path | Purpose |
|---|---|---|
| POST | `/api/v1/app/analyze` | multipart `file` (or `resumeText`, or `resumeId`; none = last resume) + optional `minScore`, `workMode`, `location`, `company`, `postedWithinDays`, `page`, `size` |
| GET | `/api/v1/app/resumes` | stored resumes |
| GET | `/api/v1/app/resumes/{id}/matches` | another page / other filters (no re-extraction) |
| POST | `/api/v1/app/sync?force=false&provider=` | manual sync (409 if one is running; quota-limited APIs keep their interval) |
| GET | `/api/v1/app/sync/status` | last sync time, per-provider state, job counts |

Tuning (all in `application.properties`, overridable by environment variables): `sync.interval-ms`,
`sync.<provider>.min-interval-minutes`, `sync.expire-days`, `match.max-new-embeddings`, `DB_URL`, `SYNC_ENABLED=false`.
Schema is created/updated by Hibernate (`ddl-auto=update`); delete `./data` to start from scratch.
