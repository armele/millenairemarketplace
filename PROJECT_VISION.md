# Millenaire Marketplace: Future Work

The implemented, player-facing feature set is documented in [README.md](README.md). This file contains only work that remains prospective; items are directions rather than commitments.

## Reliability and Recovery

- Add automated and in-game coverage for restarts and chunk unloads at every transaction boundary.
- Exercise broken routes, removed markets and stations, changed construction projects, full storage, duplicate callbacks, delayed retries, and endpoint withdrawal with transactions in flight.
- Audit persistent transaction tombstones and retention so old retries remain harmless without unbounded save growth.
- Verify currency and inventory mutations against partial failures, denomination changes, integer limits, and simultaneous village activity.

## Trade Semantics

- Define and enforce a deliberate allocation policy when several connected stations compete for limited village demand or surplus.
- Extend item identity support where data components matter; current automated village analysis is centered on ordinary item identities.
- Decide how tag-based Millenaire shortages should become concrete, stable import offers rather than diagnostic-only entries.
- Refine pricing and rounding through playtesting, including culture-specific policies and safeguards against conversion arbitrage.
- Review protected-stock rules with additional Millenaire integrations so no village-critical inventory can be exported.

## Connection and Player Controls

- Give the Entrepot an explicit facing and a predictable adjacent route-search position instead of searching from the block position.
- Add player controls for enabling trade directions, choosing eligible stations or goods, setting limits, and governing autonomous versus controlled villages.
- Expand diagnostics to expose overflow contents, active reservations, recent failures, and actionable route details.
- Finalize configuration names, descriptions, validation, localization, and upgrade behavior.

## Broader Opportunities

- Make village reputation affect access, limits, or prices.
- Let successful trade influence village prosperity or development.
- Represent route disruption in village availability and planning.
- Add military, emergency, or seasonal supply requests.
- Explore regional market hubs and richer status views shared with Trade Post.

Future work should preserve the architectural boundary: Millenaire owns village state and deniers, while Trade Post owns routes, native station configuration, Trade Coins, and shipment transport. The compatibility mod should translate between them rather than introduce a parallel economy or shipment engine.
