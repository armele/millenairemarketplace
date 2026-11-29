# Millenaire Marketplace: Next-Step Notes

This file records decisions and deferred work arising from the Entrepôt binding and read-only diagnostics stage. `PROJECT_VISION.md` remains authoritative for the overall architecture and implementation sequence.

## Decisions for the current stage

- Right-clicking the Entrepôt will display its current status and read-only economic diagnostics.
- This stage stops at proposed import needs and potential export surplus. It does not publish Trade Post offers, reserve goods or currency, create shipments, or settle transactions.
- An Entrepôt may bind to an operational Millénaire building carrying the `market` tag when placed inside its footprint or within a configurable four-block horizontal margin.
- Binding must fail safely when no market or more than one market qualifies. A persisted binding must not silently move to another market.
- The status output will label exports as **Potential surplus** so the list is not confused with active offers.
- Import diagnostics may retain tag-based needs. No culture-specific item preference is applied. A future concrete offer may use any item matching the requested tag, subject to authoritative revalidation of the remaining need.
- Recognized Millénaire goods are potential surplus only above active construction needs, shop targets or protected stock, and transaction reservations.
- Goods not recognized by Millénaire commerce rules are provisionally considered entirely available for export, less Entrepôt transaction reservations. This policy must be tested for village-critical items not represented by commerce rules before export publication is enabled.

## Rail connection follow-up

The Entrepôt block position itself is its Trade Post rail-start position. Trade ends at the block, allowing a cart or other route animation to appear to enter it.

Trade Post's track search deliberately permits the first and last route positions to be non-track blocks. From the Entrepôt position, it searches every horizontal neighbor at the same height and one block above or below for valid track. Consequently, rail may approach from any horizontal side without selecting or persisting a side and without changing the Trade Post endpoint API.

Right-click diagnostics should report that no adjacent track was found when applicable. Multiple adjacent tracks are valid and need not be treated as ambiguous; normal route search determines whether any branch reaches the selected Trade Station.

## Deferred import publication

- Convert read-only construction and shop shortages into immutable `TradeEndpointImportOffer` snapshots.
- Define stable logical offer UUIDs and increment revisions only when material terms change.
- Resolve tag-based demand to an exact item and component identity without advertising the full shortage more than once.
- Revalidate the exact item, quantity, price, and continuing village need immediately before dispatch.
- Add configurable denier-to-Trade-Coin conversion and deterministic rounding.
- Persist idempotent payment states keyed by Trade Post transaction UUID: reserved, committed, and released.
- Ensure changing construction plans or shop targets closes or revises offers without invalidating already accepted cargo.

## Deferred arrival and storage

- Insert accepted cargo through supported Millénaire inventory behavior.
- Persist overflow that cannot be inserted; never silently delete or duplicate cargo.
- Make acceptance, insertion, overflow recording, payment commitment, and delivery acknowledgement retry-safe.
- Add tombstones for completed transactions and exercise restart and chunk-unload boundaries.

## Deferred export publication

- Audit Millénaire stock-limit and availability APIs to ensure the read-only surplus calculation protects every village-critical reserve.
- Revisit the provisional policy for unrecognized goods after diagnostics have exposed real village inventories.
- Publish `TradeEndpointExportOffer` snapshots only after exact cargo reservation is available.
- Price the exact automatic Trade Post batch: the lesser of maximum stack size and currently available items.
- Persist exact transaction terms and implement idempotent validation, reservation, commit, release, and denier settlement.
- Remove reserved cargo from published availability immediately and prevent concurrent reservations from overselling stock.

## Deferred removal behavior and warning

The desired policy is that an Entrepôt with unresolved transactions remains destructible, but takes substantially longer to break and gives a visible warning. Forced destruction may cause the player to lose pending value but must never duplicate goods, refund committed value, or otherwise let the player profit.

Before transactions are enabled:

- Define unresolved states that trigger the warning and increased destroy time.
- Add a visible warning, such as warning particles plus a right-click/status message. Avoid relying on particles alone for accessibility.
- On forced destruction, discard or tombstone unresolved adapter claims conservatively; never restore committed cargo or committed payment.
- Coordinate with Trade Post withdrawal. Its current API can refuse permanent withdrawal after cargo commitment, so supporting forced destruction safely may require a Trade Post abandonment/tombstone API rather than simply bypassing `TradeEndpointRegistry.withdraw`.
- Test destruction at every reservation, cargo, delivery, and settlement boundary to demonstrate that no sequence creates goods or currency.

## Deferred production UX

- Replace development-oriented chat output with localized, concise right-click status text or a dedicated screen if lists become too long.
- Show separate Millénaire market and Trade Station connection states with actionable failure reasons.
- Paginate or summarize long import and potential-surplus lists.
- Consider block-state, particle, sound, or comparator indications only as supplements to the textual status.
