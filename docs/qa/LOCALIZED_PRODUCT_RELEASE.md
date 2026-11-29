# Localized catalogue release — VI / EN / Simplified Chinese

Supplier SKU and original name remain unchanged in the catalogue. Customer answers use a localized label derived from verified coverage, allowance, total/daily period and validity. Product amounts and currency never pass through the chat model. Only exact integer MB/1024 equivalents are shortened to GB, following the partner's documented 10240 MB / Total 10GB example; other quantities retain their source units.

## Quality and routing

- Explicit DEMO, TEST, sample, draft and equivalent Vietnamese/Chinese test records are excluded from advice.
- Explicit name-versus-field conflicts in duration, amount or total/daily basis are excluded, without rewriting supplier records. Admin product views expose `adviceEligible` and `adviceExclusionReasons` for investigation.
- Advice scans beyond excluded cheapest records, with a maximum of 16 pages of 64 candidates and six returned plans. A bounded scan finding no verified match does not assert that the supplier has no products.
- Set `BLUECOM_PRODUCTS_REQUIRE_VERIFIED_CATALOG=true` for business use. Missing/unapproved catalogue configuration returns a localized unavailable answer for sales questions instead of quoting demo or stale knowledge-base plans. Legacy installations can explicitly retain the old optional-catalogue route with `false`; production Compose defaults to `true`.
- Installation-only requests retain scoped RAG. Mixed recommendation/installation requests use verified catalogue facts and request phone details for the installation follow-up.
- A calendar month is clarified as travel dates or exact day count. Exact week expressions such as `一周`, `one week` and `một tuần` resolve to seven days, including a duration-only follow-up; conflicting week/day values are clarified. Exact SKU lookup does not inherit unrelated destination/duration constraints from earlier questions.
- Answers, copy and export keep source markers and document names hidden. Recoverable errors retain the draft and focus instead of being labeled as missing knowledge.

## Production configuration

The release operator must validate the company-approved endpoint and key before activation. Never relabel sandbox records as production.

On 2026-11-29 the project owner explicitly approved using the existing 2,913-record sandbox catalogue for the current limited rollout, after confirming with company management that its products represent the intended offering. This supersedes the earlier requirement to wait for a separate production endpoint for this rollout. Keep `BLUECOM_PRODUCTS_SOURCE_ENVIRONMENT=SANDBOX`, retain sandbox provenance in answers, and load credentials only from `/opt/blueai/secrets/products.approved-sandbox.env` on the server. Public advice, confirmed retail currency, verified-catalogue mode and the 15-minute scheduled sync are enabled after acceptance. `BLUECOM_PRODUCTS_PRODUCTION_APPROVED` remains false because the source is still sandbox. A later move to a production API requires separate source validation.

Private server file: `/opt/blueai/secrets/products.production.env`, permissions `0600`, outside the Git checkout. Never put credentials in `VITE_*`, chat messages or reports.

Required configuration:

```dotenv
BLUECOM_PRODUCTS_BASE_URL=
BLUECOM_PRODUCTS_API_KEY=
BLUECOM_PRODUCTS_SOURCE_ENVIRONMENT=PRODUCTION
BLUECOM_PRODUCTS_PRODUCTION_APPROVED=false
BLUECOM_PRODUCTS_REQUIRE_VERIFIED_CATALOG=true
BLUECOM_PRODUCTS_PUBLIC_ADVICE_ENABLED=false
BLUECOM_PRODUCTS_SELLING_PRICE_CURRENCY_CONFIRMED=true
BLUECOM_PRODUCTS_AUTO_SYNC_ENABLED=false
```

The operator supplies the approved endpoint/key privately, checks the server's outbound IP allowlist, then verifies API pagination and retail currency semantics. Approval/public-advice/automatic-refresh flags are enabled only after production-source acceptance. The environment file must be loaded explicitly by the deployment process; creating it does not automatically configure the running application. Default sync interval is 15 minutes and maximum accepted catalogue age is 30 minutes: responses reflect a synchronized snapshot, not a per-message live lookup.

## Acceptance gates

1. Backend verify, separate MySQL 8.4/Redis gates, frontend tests/build, Python RAG tests/audit and production configuration checks pass on the exact candidate commit.
2. A fresh isolated production database copy upgrades from V17 to V18 and the prior production image can still read it and newly written history.
3. Actual sandbox catalogue sync verifies integration and provenance. For the explicitly approved limited rollout above, accept that source without waiting for a separate production URL. Any later production-source sync must be accepted separately with its approved credentials.
4. VI/EN/zh-CN questions, explicit language switches, ambiguous month, daily/total/unlimited/unknown data, unknown SKU, mixed installation, multi-destination and safe failure paths are checked. Supplier name never appears as the foreign-language display label; SKU/price/validity/coverage remain equivalent.
5. Published widget output and exact request replay are checked independently of authenticated chat. Telegram gateway code is owned by the integration team and remains outside this change; final text is produced by the shared backend.
6. Chrome rendering at desktop/tablet/mobile sizes, long SKU wrapping, light/dark, draft retention, keyboard and source hiding are checked. Report unverified native IME/zoom/provider cases explicitly.
7. Fresh encrypted backup, original images and scoped rollback commands are retained. Deployment waits for the above gates and the approved source credentials; no real customer accounts or documents are used as disposable test fixtures.

CI crash-recovery harness keeps a referenced timer until bounded probes finish, preventing an unresolved startup await from silently terminating Node with exit code 13. A failing fixture now emits its own container diagnostics before cleanup. This does not change the backend's recovery implementation.

## Trip clarification regression

Catalogue routing folds the retained current-conversation USER turns instead of inspecting only the immediately preceding message. It preserves destination and budget across vague-date clarification, full dates, availability questions and a later explicit duration correction. Assistant refusals are never authoritative trip facts. A new destination sales request or exact SKU lookup resets unrelated trip constraints; installation and unrelated topics retain their separate route.

Calendar date tokens are removed before parsing day/week durations: `2026年12月1日` is not a one-day request. Supported complete date forms include ISO, explicit Chinese dates, English month names and unambiguous day/month/year dates. Invalid, partial, reversed and ambiguous dates request clarification. Date pairs disclose elapsed days versus inclusive calendar days; a subsequent explicit data-use duration overrides the date ambiguity. A 30-day plan is not silently claimed to cover a 31/32-day requirement.

If the minimum validity query finds no eligible plan, the same repeatable-read source snapshot is checked for shorter eligible options while preserving all destination and budget predicates. Those options are sorted by verified validity descending. The answer explains the longest verified shorter validity, retains a NEEDS_DETAILS status, and asks whether to view shorter options or consult support; it never invents extension, top-up or package-combination eligibility. This needs no schema change. Regression acceptance includes the reported US month → vague dates → 31/32-day dates → availability → revised dates → explicit 30-day sequence on authenticated chat, preview and published runtime in VI/EN/zh-CN.

## Complete clarification fields and displayed choices

Retained current-conversation turns are folded into separate pending fields for budget amount/currency, departure/return dates, duration and data allocation. A bare currency can complete a pending amount; an explicitly removed budget stops filtering price. Labelled departure and return dates may arrive in either order, and an otherwise unlabelled complete date fills only the one endpoint currently missing. Invalid or ambiguous dates still ask for clarification.

Versioned `ProductConversationState` persists these preferences and displayed SKU identities in the existing per-conversation/session context JSON, so trimming the AI transcript does not remove an active trip. Preview carries this optional validated object in its existing context; the frontend already preserves that context object. Old sessions/callers without the field still reconstruct from retained history. State contains no prices, supplier payloads, credentials or KB evidence, and all proposed plans are revalidated against the current permitted source snapshot. Unrelated/support/Dialog turns clear product state; release-context changes clear it as well. Existing JSON storage and constructor compatibility are retained, with no schema migration. Published customer output remains exactly message/fallback/answerStatus and does not expose the state.

English, Vietnamese and Chinese number words adjacent to day/week/data units are normalized before lookup. Range or fractional durations ask for exact days. Negated country names are removed from required travel destinations; a plan covering extra countries remains valid. GB following numeric or written quantities is a data unit, not the UK destination code. This is a bounded local parser: unsupported or ambiguous expressions should be clarified, never silently assigned a guessed duration, currency or data allocation.

Ordinal choices (for example “gói thứ hai”, “the second option”, “第二款”) resolve against SKU identity in the last displayed catalogue list for the retained current conversation. Every selected SKU is looked up again against the current allowed supplier snapshot and remaining constraints; old assistant prices and current result ordering have no authority. Missing/truncated lists, invalid ordinals and withdrawn products request clarification or report that a match could not be verified. Switching to an unrelated topic clears the choice context.

Data constraints are applied while scanning catalogue pages, before selecting the first six eligible records, and defensively checked again before rendering. Total, daily, unlimited and unknown allocations remain distinct; daily allowances are not silently multiplied into a total bundle. Shorter-validity alternatives preserve the data constraint too. Unknown or unsupported allocations cannot satisfy an explicit minimum. Currency conversion and extension/top-up/combination support are never inferred.

Regression acceptance covers missing currency → currency-only completion → budget removal → ordinal selection → written duration → negated destination → minimum total data → ordinal selection → data-constraint removal → departure-only → return-only → duration confirmation → unavailable longer duration → ambiguous range → corrected duration, independently on authenticated chat, preview and published widget in VI/EN/zh-CN. Vietnamese and English replies are also checked for accidental Chinese template fragments. No schema, frontend, authentication or quota configuration change is required.
