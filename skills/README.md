# Installed skills

Agent skills vendored into this repository at the user's request, applied as working rules for development sessions. Each folder carries a `SOURCE.txt` with the upstream repository and commit it was copied from.

| Skill | Source | Path | Applies to |
|---|---|---|---|
| Ponytail | [dietrichgebert/ponytail](https://github.com/dietrichgebert/ponytail) | `ponytail/` (main: `ponytail/SKILL.md`) | All coding tasks: smallest complete change, reuse before adding, one small test for non-trivial logic |
| Humanizer | [blader/humanizer](https://github.com/blader/humanizer) | `humanizer/SKILL.md` | Editing or reviewing English prose: remove AI writing patterns, keep meaning and facts |
| Anti-slop | [miqdadbadjuber/anti-slop](https://github.com/miqdadbadjuber/anti-slop) | `antislop/` (core: `antislop/antislop.md`) | UI, web copy, and code comments: filter generic AI output; direction stays in project docs |
| Security audit | [cloudflare/security-audit-skill](https://github.com/cloudflare/security-audit-skill) | `security-audit/` | Security questions, focused reviews, and diff reviews of changes; full audits only on explicit request |

How they are wired in: [`WORKING_RULES.md`](../WORKING_RULES.md) at the repository root. Read the applicable skill before the task it covers; for UI work follow the pointer block in `WORKING_RULES.md` (anti-slop core, then the sub-skill for the concern).

Scope limits that stay in force regardless of skill: no network upload of user-selected files, no root/injection/anti-cheat-bypass behavior, treat all input files as untrusted, and never claim a formal audit or byte-identical output without running reference fixtures.

To update a skill: re-copy from the upstream repository and update `SOURCE.txt`.
