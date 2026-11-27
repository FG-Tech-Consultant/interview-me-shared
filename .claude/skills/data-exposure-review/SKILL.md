---
name: data-exposure-review
description: Audit what this repo would reveal to someone who gains read access — third-party personal data (LGPD), secrets, and infrastructure detail — before granting repo access, making the repo public, publishing an artifact, sharing a doc, or opening a PR to a fork. Use whenever the answer to "who will be able to read this?" is about to change. Triggers - "vou dar acesso pro fulano", "posso tornar público", "revisar antes de publicar", "isso pode vazar?", "data review", "LGPD", "antes de compartilhar".
---

# Data exposure review

Run this **before** the audience of this repository (or of a document produced from it)
gets bigger. "Private" is not a control once you hand out read access — a collaborator
sees the entire history, not just the current tree.

## Why this exists

`interview-me` stores and analyses **chat transcripts from real visitors** of the public
profile. Those transcripts carry names, employers, job titles and whatever the person
chose to type. That is third-party personal data under LGPD: the visitor consented to
talk to the profile chatbot, **not** to have their words committed to a source
repository that gets shared with other people. Analysis of that data is legitimate and
valuable — the constraint is that it must be **aggregated or pseudonymised** before it
lands in git.

## Scope — the four questions

Answer all four. Report per finding: file, line, what is exposed, whose it is, whether
it is in the current tree or only in history, and the concrete risk.

### 1. Third-party personal data (the one this repo actually gets wrong)

Search the committed tree and the history for data about people who are **not** the repo
owner:

- real names + employer + job title together (the identifying triple)
- verbatim messages typed by visitors
- emails, phone numbers, CPF, LinkedIn URLs, IP addresses
- database dumps, `results.jsonl`-style eval output, exported transcripts

Not a finding: the owner's own profile data (public by design), and clearly synthetic
fixtures (`John Doe`, `@example.com`, values built by `uniqueEmail()`).

Rule of thumb: **a first name plus an employer is already identifying.** "<first name>, <college>,
student" identifies one person.

### 2. Secrets and credentials

Keys, tokens, passwords, JWT secrets, private keys, DB and SMTP credentials, OAuth
client secrets, webhook URLs, base64 master keys. Check `.env` files really are ignored
**and were never committed**.

### 3. Infrastructure detail

Server IPs, internal hostnames, non-public ports, host filesystem paths, systemd units,
container names, seeded admin accounts. Low severity alone; it is reconnaissance when
combined with a leaked secret.

### 4. History, not just HEAD

A secret or a transcript that was committed and then deleted is still readable. Always:

```bash
git log --diff-filter=D --name-only            # files added then removed
git log -p -S '<pattern>' -- <path>            # when a string entered/left the tree
git ls-files                                   # current tree only — ignores untracked
```

## Method

1. `git ls-files` for the current tree; the three history commands above for the rest.
2. Grep for the identifying triple, for `@`-addresses, for CPF/phone shapes, and for
   secret-looking assignments.
3. Read every hit — context decides. A name in a CHANGELOG is not the same as a name
   next to a verbatim quote.
4. **Fan out** when the surface is large: one agent for personal data, one for secrets,
   one for infrastructure. They do not overlap.

## Remediation ladder

Prefer the cheapest fix that actually removes the exposure:

1. **Aggregate** — replace the raw rows with counts, categories and anonymised examples.
   Almost always enough for analysis work, and it is what a paper would do anyway.
2. **Pseudonymise** — `Visitor A (student)`, `Visitor B (engineer, consultancy)`. Keep
   the analytic distinction, drop the identity. Never keep name + employer together.
3. **Move it out of git** — keep the raw data in the Obsidian vault or the database,
   where the audience is one person, and commit only the derived artefact.
4. **Rewrite history** (`git filter-repo`, or delete + force-push) — only when a real
   secret leaked. Rotate the secret regardless; assume it is already burned.

Deleting the file in a new commit does **not** remediate anything.

## Output

A short table ordered by severity, then the recommended action per finding, then one
explicit sentence: **is it safe to widen access right now, yes or no.** If the answer is
no, say exactly what must be fixed first.
