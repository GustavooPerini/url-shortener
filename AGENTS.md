## Repository layout

Monorepo: the Java/Spring Boot backend intentionally lives in `url-shortener/` to leave room for a sibling frontend folder later. Shared docs (`DESIGN.md`, `GLOSSARY.md`, `docs/adr/`) and local Docker Compose live at the repo root.

## Agent skills

### Issue tracker

Issues and specs are tracked as local markdown files under `.scratch/`. See `docs/agents/issue-tracker.md`.

### Triage labels

Default canonical triage labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout (`GLOSSARY.md` and `docs/adr/` at the repo root). See `docs/agents/domain.md`.
