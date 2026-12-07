# Translations

Languages: English (base), Spanish (`values-es`), Brazilian Portuguese (`values-pt`), German (`values-de`), French (`values-fr`), Japanese (`values-ja`).

## How each string was chosen

Every string has several independent candidates. A reviewer compares them and picks or writes the final text.

1. Candidates per string: two independent LLM drafts, Google Translate, the human text of the web app (German and Spanish), and Google's own term from the AndroidX and Material libraries where the English is the same.
2. A reviewer per language decides the terms first (glossary with evidence), then each string.
3. A second translator translates the final text back to English without the source. A QA pass compares it with the source and corrects real differences.
4. Strings the reviewers could not settle are in `native-check.md` for a native speaker.

`<lang>.json` holds the result per string: final text `t`, where it came from `src` (`web`, `a`, `b`, `a=b`, `merged`, `own`, `platform`, `mt`, `qa-fix`), the reason `why` for a choice that was not obvious, and `flag` for the native check. It also holds the glossary and the form of address.

## Rules for new or changed strings

- English text goes in `app/src/<source set>/res/values/strings*.xml`. No display text in Kotlin; non-Compose code uses `UiText`.
- A new or changed string gets the same process: several candidates, a reviewed choice, the glossary terms of `<lang>.json`.
- Names that stay English carry `translatable="false"`. All audio mode names stay English, as the visualization names and the Cast receiver labels do.
- The "What's New" bullet lists (`WhatsNewContent.kt`) stay hardcoded English. Release notes get no translation run.
- A link is `&lt;a href=\"%1$s\">text&lt;/a>` with the URL as a format argument.
- Android Lint fails the build on a missing or extra translation and on a placeholder mismatch.
- The candidate files and the tools are in the untracked `local-tools/l10n/`.
