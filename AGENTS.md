# Working in ouro-ui-android

- Trunk-based: `main` is the only long-lived branch. Small pull requests, auto-merge on, merged green within about 30 minutes.
- No AI attribution anywhere: no `Co-Authored-By` lines, no "Generated with" footers. The one exception is the exact credit line Copilot's cloud requires on commits made there: leave it as it is.
- What comes from core is vendored by release tag and SHA-256 and never edited. Change core, then bump the pin.
- Builds, tests and the emulator run on GitHub's free `ubuntu-latest` runners only; no paid runners or services.
- The maintainer has no Android device. Never claim something works on a device; say "on the CI emulator".
- **"Ouro UI" means the whole family:** `ouro-ui-core`, `ouro-ui` (web), `ouro-ui-apple`, `ouro-ui-windows`, `ouro-ui-android` and `flow-review`, never one repository of it. When an Ouro UI requirement belongs in a different one of these repositories than the one you are in, route it there and ship it there (open the pull request or issue in that repository and link it); never mark it skipped, dropped or out of scope because it doesn't fit here.
