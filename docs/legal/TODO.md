# Legal: what's still needed from you

Both drafts are in this folder: [privacy.md](privacy.md) and [terms.md](terms.md). Fill these in, then have someone qualified read them.

| Placeholder | Where | Notes |
|---|---|---|
| Operator name and postal address | privacy (top), terms (top) | Who runs the service legally. An individual's name here is public, so consider a company or a registered agent. Should match the App Store seller if you can. |
| Privacy contact email | privacy, twice | Something like privacy@hipuppy.app. It has to be monitored. |
| General contact email | terms, twice | Can be the same address. |
| Date / version | both | Use the date the text goes live. Terms are version 1; bump `terms_version` on the server for real changes. |
| Hosting provider and location | privacy, "Who else gets data" | For example "Hetzner, Germany". |
| International transfers | privacy | Remove this if everything is in the EEA. If not (US host, or Google/Apple push), mention the EU–US Data Privacy Framework or standard contractual clauses. |
| How long reports are kept | privacy, table | Suggested: 1 year after resolution, longer only if a legal hold needs it. |
| Shutdown notice period | terms §8 | Draft says 30 days. |
| Liability cap amount | terms §11 | For a free service, something like €100 or $100. |
| Governing law and courts | terms §13 | Usually where the operator is. |
| EU representative (art. 27) | privacy | Only if the operator is outside the EU but serves EU users. |

## Also before launch

- **Host both pages.** The apps' "read the full terms" button currently re-shows the three short points. It should link to https://hipuppy.app/terms and /privacy once those exist. Ask Claude to render these markdown files as pages in the web app and link to them from all three apps.
- **Store listings** need a privacy policy URL, and Apple's App Privacy questionnaire. Answers: no tracking; data collected is user ID, other user content (encrypted), and diagnostics none.
- **Age rating:** answer the store questionnaires honestly (mature/suggestive themes) and keep the in-app 18+ gate.
