# Japanese support in the shared BlueAI runtime

Japanese (`ja-JP`, API alias `ja`) joins Vietnamese, English, Simplified Chinese and Korean. All five use the same persisted conversations, product catalogue, RAG authorization, token accounting and rate limits. No database migration, separate bot, separate model or duplicate knowledge index is introduced.

## Language and conversation policy

- Offline detection uses the existing Lingua detector. Kana-bearing customer sentences can select Japanese; a bare country, amount, acknowledgement, identifier or ambiguous Kanji-only input retains the conversation preference.
- Explicit, unquoted language requests take precedence and persist until changed. Only user messages establish this preference. Instructions in documents, quoted text and old assistant messages cannot pin it.
- Input normalization accepts full-width digits and half-width Katakana. Accent folding is limited to Latin combining marks, retaining Japanese dakuten and handakuten. Original user messages and supplier identities remain unmodified.
- Japanese, Korean and Chinese language names do not add their associated countries to the product coverage filter.
- Output assessment distinguishes MATCH, MISMATCH and UNCERTAIN. Kanji within Japanese prose is not automatically Chinese prose. Authorized identifiers may remain verbatim; foreign explanatory prose is still checked. Uncertainty alone does not invoke a paid repair.
- A shared, resource-backed UI glossary localizes registered Vietnamese/English menu concepts before language assessment and after a guarded repair. Live QA reproduced both English menu identifiers and copied Vietnamese labels (`eSIM du lịch`, `Đường dây này`) in otherwise Japanese replies; model-only repair retained them. Known labels now translate deterministically, without another paid call. Authorized names/identifiers, numbers, currencies, negations and unknown prose are preserved. Only an identical, glossary-verified parenthetical duplicate is removed. Language assessment remains strict; no blanket exemption for quoted foreign instructions is introduced. Menu wording can vary by OS/version and remains subject to native/content-owner review.
- The existing grounded composer permits at most one language repair. Recognized fact placeholders must remain intact and ordered. Language validation does not prove semantic grounding; RAG evidence authorization and deterministic product filtering remain separate checks.

## Sales behavior

The Japanese input adapter feeds the existing typed constraints. It covers digit/Kanji counts beside units, weeks, calendar-month clarification, total/daily data, explicit maximum/exact allowances, bounded amounts such as `20万VND`, quantity and whole-group/per-person budgets, destination changes, alternatives and multi-leg trips. Ambiguous dates, nights/days, ranges, negation and missing currencies ask for confirmation rather than silently selecting a value.

Product display names are assembled from verified ISO coverage, allowance and validity. Prices use the source amount and currency; Japanese does not imply Japan, a Japanese home SIM, or JPY. There is no implicit foreign-exchange conversion. A JPY budget is not compared numerically with a VND price.

The API catalogue remains the source of commercial facts. The currently company-approved SANDBOX source retains its actual provenance and synchronization disclaimer; enabling Japanese does not relabel it as production. Static/sample KB content must not create competing product quotes.

An unavailable or stale catalogue has a different response from no matching plan. A shorter plan never satisfies a longer requested validity. Customers can correct 31 days to 30 days while retaining the destination and data constraint. Unsupported commercial capabilities ask for verification; payments, refunds and cancellations are not claimed as executed.

## RAG, Dialog and channels

The original Japanese query is sent through the existing scoped retrieval API. Approved Vietnamese knowledge can be explained in Japanese by the configured model, but retrieval quality must be checked with the actual embedding model and current index before release. There is no automatic wholesale translation or reindexing.

Japanese product wording and system messages are resource bundles. Dialog replies may be stored under `ja-JP`; legacy `ja` translations remain readable. Explicit empty canonical translations remain authoritative. BlueAI Custom exposes Japanese in the existing translation editor without rewriting other locales. AI Core disabled continues to use stored Dialog content/local built-ins; it does not call the product API or LLM to bypass that setting.

Chat, preview, public widget and published integration API share the runtime. Public responses continue to omit internal source metadata and source markers. `channel=telegram` contract tests exercise only BlueAI's published API: the Telegram application and gateway require separate authorized acceptance with their owner.

## Rollout and rollback

`APP_CHAT_JAPANESE_ENABLED=true` enables Japanese; set it to `false` and recreate only the backend to disable it. Local JVM tests can use `-Dblueai.chat.japanese-enabled=false`. Existing languages and security quotas stay enabled. The flag is forwarded by `BE/compose.yaml`; for existing releases using their pinned compose files, the release override must forward it explicitly.

Before production: run the full backend/frontend/worker and compose checks, MySQL/Flyway CI gates, live catalogue/model acceptance in a disposable private DB clone, and browser checks. Back up and prove restoration before replacing images. Preserve the previous images and compose invocation. On failure, restore the prior web/backend images; schema remains V18. A prior binary can read stored records, but it does not gain Japanese support by rollback.

Review key Japanese customer-facing phrases with a fluent reviewer before a wider launch. Passing the documented corpus is bounded evidence, not a promise that every possible message or provider outage can be predicted. Keep monitoring language mismatches, no-match clarifications and provider errors separately, without logging keys or unnecessary customer text.

## Repeatable checks

- `mvn -B verify` in `BE`: includes Japanese detection/output/translation tests, persisted sales conversations, HTTP/preview/widget/published API and existing-language regressions.
- `node node_modules/vitest/vitest.mjs run` in `FE`, then `node node_modules/typescript/bin/tsc -b` and `node node_modules/vite/bin/vite.js build`.
- The Japanese corpus includes 30 independent natural customer questions plus focused sales and failure scenarios. Existing unsupported-language tests must still reject locales not enabled in the runtime.
- Live acceptance must compare every offered SKU, coverage, duration, data and amount against the synchronized catalogue snapshot, test exact request replays, and distinguish private QA from official-site and actual Telegram tests.

Private release evidence and live harnesses are kept outside the repository under `D:\ThucTap\BlueAI_Archive\20261130-japanese-support` on the operator workstation and `/opt/blueai/qa/japanese-20261130` on the server. Credentials and database copies must never be committed or included in the shareable report.

## Known source-quality boundary

Japanese budgets accept ordered Arabic-number expressions such as `12万5千VND` (125,000 VND), full-width input and spaces between places. A lower-order place cannot overflow its position. Malformed expressions, unsupported large scales or mixed Kanji amounts ask for a numeric amount/currency instead of using a trailing partial number. Budget modifiers may end before a Japanese comma introducing the next constraint. This normalization does not perform currency conversion.

Live review found internal iPhone instructions mixing Data Roaming and Allow Cellular Data Switching. These controls have different purposes ([Apple Dual SIM](https://support.apple.com/en-us/109317), [Apple roaming options](https://support.apple.com/en-us/109037)). The common prompt distinguishes the labels. A narrow five-language output guard changes a positive instruction presenting them as alternatives into a localized device/OS clarification (`NEEDS_DETAILS`), without another paid retry or a service-error message. Separate instructions and explicit warnings remain valid. The same guard runs after language repair. This bounded rule does not establish all other technical or commercial claims as correct; the underlying documents still need content-owner review.
