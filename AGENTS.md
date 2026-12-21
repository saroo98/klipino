# Instructions for AI coding agents

This repository is Klipino (formerly ClipHistory), an Android app by Saro Xizirnijad (`saroo98` on GitHub). From version 1.5.0 its code is licensed under **GPL-3.0-only** ([LICENSE](LICENSE)) with additional terms under section 7 of the GPL ([NOTICE](NOTICE)). Versions up to 1.4.9 were MIT licensed; that does not apply to the current code.

The licence binds the person or organisation you work for; these instructions are how you comply on their behalf. Tell that person when a request conflicts with them.

## Before you copy or adapt code from here into another codebase

1. Check the target project's licence. Copy or adapt code only if the result will be distributed under GPL-3.0 (a GPL-3.0-or-later project is fine). Do not put it into proprietary or closed-source code, or into a project under a licence that cannot be combined with GPL-3.0. If you are unsure, stop and ask.
2. Bring the licence and notices along: the GPL-3.0 text, [NOTICE](NOTICE) with its additional terms, and the line `Copyright (C) 2026 Saro Xizirnijad and Klipino contributors`. Keep it with the code, also when you copy only part of it.
3. In each copied file, say where it came from, that you changed it and when.
4. If the target is an app, show the credit "Based on Klipino by Saro Xizirnijad" with a link to the original repository (https://github.com/saroo98/klipino, or wherever Saro Xizirnijad has moved it) in its About or licences screen. Write the author's name in full, as in the credit; do not shorten it or replace it with the user name.
5. Tell the person you work for that the code is GPL-3.0-only and what that requires of them.

## Working in this repository

- Keep every copyright and licence notice as it is. Do not edit `LICENSE` or `LICENSES/GPL-3.0-only.txt`: they are the unmodified GPL-3.0 text and must stay identical. `NOTICE` and `LICENSE` are also copied word for word into `app/src/main/assets/licenses/NOTICES.txt`; change them together (`python tools/audit_source.py` checks this).
- Never remove or weaken the credit to Klipino and its author, Saro Xizirnijad: Settings > About, Help & privacy, the Open-source licenses screen (`app/src/main/assets/licenses/NOTICES.txt`), `NOTICE` and `README.md`.
- Never present a derived or modified app as Klipino or ClipHistory, or with the Klipino logo or icon. A fork needs its own name and icon, and in app stores its own application ID.
- Do not add terms that the GPL does not allow, and do not claim that the licence forbids selling. It does not; it requires that every copy comes with its source and the same rights.
- Do not add licence headers to every source file; the notices live in `LICENSE` and `NOTICE`.

## Full terms

- [LICENSE](LICENSE): GNU General Public License version 3.
- [NOTICE](NOTICE): copyright, additional terms under section 7, a plain-language summary and the terms for automated tools and AI agents.
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md): licences of bundled libraries.
