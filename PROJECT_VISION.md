# Millenaire Marketplace: Project Vision

## Purpose

Millenaire Marketplace is a NeoForge 1.21.1 compatibility mod connecting Millenaire village economies to MC Trade Post's physical trade network.

The compatibility mod should translate between the two mods' concepts rather than reproduce either mod's simulation. Millenaire remains authoritative for its villages, buildings, inventories, construction needs, shops, goods, and denier economy. Trade Post remains authoritative for Trade Stations, configured imports and exports, physical routes, shipment queues, vehicles, Trade Coin handling, and shipment recovery.

The first deliverable is a reliable economic bridge between an existing Millenaire market and one Trade Post Trade Station. The design should leave room for broader integration later without expanding the initial implementation prematurely.

## Player Experience

Trade must require an intentional player-created physical connection.

The player places a **Entrepôt** compatibility block at an existing Millenaire market and constructs a valid Trade Post route between it and a native Trade Station. Merely having both mods' buildings nearby must not enable trade.

The Entrepôt is an adapter attached to a Millenaire market. It is not a replacement market, a separate simulated colony, or a second trade engine.

For the initial scope:

- A Entrepôt binds to one Millenaire village and one operational market building.
- It supports at most one connected Trade Station.
- Autonomous and player-controlled Millenaire villages are eligible.
- Connection and binding failures should be visible and understandable to the player.

## Millenaire Market Assumption

Millenaire already has market buildings defined by its cultures and village plans. This project should detect and augment those existing markets instead of introducing a new Millenaire-planned marketplace.

The Entrepôt block may be placed inside the market footprint or within a small configurable margin. Binding must be deterministic and persisted using stable village and building identities rather than display names alone. An ambiguous placement must fail safely instead of selecting a market arbitrarily. If a bound market later disappears, the block must not silently rebind to another one.

The block's facing should define a predictable adjacent route-search position so players can understand where track must connect.

## Architectural Boundary

### Responsibilities of this compatibility mod

- Locate and bind to Millenaire villages and operational markets.
- Allocate and persist external Trade Post endpoint identities.
- Translate Millenaire construction and shop state into trade demand.
- Eventually translate eligible Millenaire stock or surplus into supply offers.
- Own Millenaire-side cargo reservations, delivery records, currency reservations, settlement records, and idempotency tombstones.
- Convert between Trade Coin prices and Millenaire deniers.
- Insert arriving goods into appropriate Millenaire storage and preserve overflow safely.
- Provide player-facing status and diagnostics for the bridge.

### Responsibilities of Trade Post

- Discover registered external endpoints.
- Validate player-built physical connections.
- Match external offers with native Trade Station configuration.
- Persist shipments and transaction progress.
- Reserve, commit, or refund native Trade Coin.
- Dispatch and animate shipments through its existing lifecycle.
- Recover native shipment state after restarts, unloading, and route interruption.
- Insert external-source cargo at native Trade Stations.

The compatibility mod must not directly mutate Trade Post's internal export modules, simulate Trade Post carts, or maintain a parallel route and shipment engine.

## Trade Post External Endpoint API

Step 1 of the implementation sequence is considered complete against the in-progress Trade Post source at:

`C:\Programming\mctradepost-retro`

The authoritative design documentation is currently:

`C:\Programming\mctradepost-retro\docs\trade-endpoint-api.md`

The development API supports stable negative endpoint identity, registration, route discovery, connection admission and notifications, endpoint display, offer publication, shipment destination callbacks, and external-source shipments.

Adapter endpoint IDs must be durable and at or below `-2`. Native colony IDs remain nonnegative, and `-1` remains reserved for an empty or unknown identity.

Temporary endpoint unloading and permanent endpoint withdrawal have different meanings. Temporary unload suspends activity while retaining attachments and durable state. Permanent withdrawal must cooperate with Trade Post and may be refused while an irreversible transaction still requires settlement.

### Trade Station selling to Millenaire

The Millenaire endpoint acts as buyer and shipment destination:

1. The endpoint publishes `TradeEndpointImportOffer` snapshots.
2. A connected Trade Station configures or selects a matching export.
3. The endpoint revalidates demand and idempotently reserves Millenaire payment.
4. Trade Post transports the cargo using its normal lifecycle.
5. The endpoint accepts the shipment idempotently.
6. The endpoint commits its payment reservation.
7. Trade Post credits the native seller with Trade Coin.
8. Delivery completion is acknowledged idempotently.

### Millenaire selling to a Trade Station

The Millenaire endpoint acts as seller and shipment source:

1. The endpoint publishes `TradeEndpointExportOffer` snapshots.
2. Trade Post matches them against the connected Trade Station's existing configured imports.
3. The endpoint authoritatively validates the offer UUID, revision, item, batch quantity, and price.
4. The endpoint idempotently reserves and then commits the exact Millenaire cargo.
5. The native Trade Station idempotently reserves Trade Coin as buyer.
6. Trade Post persists and transports an `EXTERNAL_SOURCE_PURCHASE` shipment through its existing route lifecycle.
7. Trade Post inserts cargo at the native station and commits native payment.
8. `settleExportPayment` tells the endpoint the whole-Trade-Coin value earned.
9. The endpoint converts and credits that value as Millenaire deniers exactly once.

The explicit submission API is available for retries or a future player-selected flow, but the preferred ordinary behavior is Trade Post's automatic matching against native station imports.

## Demand Model

Initial Millenaire import demand has two sources:

1. **Construction shortages**: materials still required by active village construction after subtracting resources already available to the village.
2. **Shop target shortages**: applicable target quantities for legitimate Millenaire shop goods after subtracting available stock.

Demand calculation must be read-only before offer publication is introduced. It should use supported Millenaire APIs and the same concepts Millenaire uses for plans, goods, and stock. Reflection, mixins, access transformers, and copied internal algorithms are last resorts and require a documented justification.

Equivalent items should be combined deterministically while retaining provenance for construction and shop demand. Minecraft 1.21.1 item data components are part of item identity where relevant.

Future import offers need stable logical identities and revisions. A changing quantity or price should revise an offer rather than accidentally create unrelated offers every calculation cycle.

## Future Supply Model

Bidirectional support is part of the long-term vision, but initial implementation prioritizes imports into Millenaire.

Before publishing Millenaire export offers, the project must define which stock is safe to sell. Export eligibility must not consume:

- active construction requirements;
- protected shop target stock;
- already reserved transaction cargo;
- other village-critical reserves identified during Millenaire integration.

Trade Post source offers express a total whole-Trade-Coin price for the automatically selected batch. The automatic batch is the lesser of the item's maximum stack size and the published available item count. The compatibility adapter must therefore calculate price for that exact batch, and native Trade Station import configuration must match the exact item, components, quantity, and price.

Automatic external-source matching currently occurs at most once per offer, Trade Station, and colony day. Source offers are not destination-specific; that is acceptable under the initial one-station-per-market constraint.

## Currency and Pricing

Trade Coin and Millenaire deniers remain separate currencies. Trade Post must not depend on Millenaire, and Trade Post should never manipulate denier items directly.

The conversion rate is configurable. The provisional default is:

**1 Trade Coin = 64 deniers**

This default is an initial balancing assumption, not a permanent economic claim. Playtesting should evaluate the relative value of both economies.

Both trade directions use the same configured conversion basis:

- When Millenaire buys, the endpoint reserves and deducts the denier equivalent while the Trade Station seller receives Trade Coin through Trade Post settlement.
- When Millenaire sells, the Trade Station buyer pays Trade Coin and the endpoint credits the corresponding denier value after `settleExportPayment`.

Rounding must be deterministic and must not allow repeated conversions to create currency. Payment and credit operations must be transactional and idempotent by Trade Post transaction UUID.

The external endpoint must durably distinguish reserved, committed, released, and settled transactions. Identical retries must be harmless, while reuse of a transaction UUID with different terms must be rejected.

## Storage and Delivery

Arriving Trade Station cargo should be inserted into appropriate Millenaire-controlled storage through supported Millenaire behavior.

If normal storage cannot accept the complete delivery, the compatibility mod must retain the remainder in a persistent overflow buffer. Cargo must not be silently deleted or duplicated. The buffer must survive restarts and unloading and should drain into village storage when capacity becomes available.

Arrival acceptance, storage insertion, overflow recording, payment commitment, and completion acknowledgement must be ordered so that retrying any interrupted step is safe.

## Persistence and Recovery Principles

Every material bridge identity and transaction transition must survive server restart and chunk unload.

At minimum, eventual persistent state includes:

- endpoint identity and negative ID;
- bound dimension, village, and market building;
- rail-search position and facing;
- selected Trade Station identity;
- import and export offer identities and revisions;
- payment reservations;
- external cargo reservations and commitments;
- accepted shipment transaction IDs;
- seller settlement records;
- overflow cargo;
- sufficient tombstones to make delayed retries harmless.

Recovery behavior must be tested for broken routes, unloaded endpoints, removed markets, destroyed Trade Stations, finished or changed construction projects, full storage, duplicate callbacks, duplicate submissions, and restarts at each transaction boundary.

## Implementation Sequence

1. **Trade Post extension — complete**
   External endpoint identity, registration, route discovery, connection lifecycle, shipment destination support, source offers, external-source shipment support, and settlement callbacks.
2. **Market binding**
   Add the Entrepôt block and robust Millenaire market/village detection.
3. **Read-only demand prototype**
   Calculate construction and shop shortages and expose them through development diagnostics without publishing or dispatching goods.
4. **Import publication**
   Convert calculated shortages into stable `TradeEndpointImportOffer` snapshots.
5. **Shipment integration**
   Revalidate demand, reserve deniers, and participate in Trade Post's existing shipment lifecycle.
6. **Arrival and storage**
   Insert deliveries into Millenaire inventory with a persistent overflow buffer.
7. **Recovery and edge cases**
   Exercise restart, route, removal, capacity, duplication, and unload behavior.
8. **Player-facing diagnostics**
   Add production status displays, actionable errors, and finalized configuration.

Millenaire export publication and external-source sales should follow after the import path is reliable. Their Trade Post API foundation is already present, so they do not require a parallel shipment design.

## Scope Discipline

Each implementation session should state which numbered step it is executing and stop at that boundary unless the user explicitly expands the scope.

Early phases may add minimal commands or logs needed to validate behavior, but production UI and broad balancing work belong in later phases. New integrations between Millenaire and Trade Post are welcome as long-term ideas, but they should not displace the initial market bridge.

## Long-Term Opportunities

Once the market bridge is stable, possible integrations include:

- culture-specific pricing and desired goods;
- village reputation affecting access, limits, or price;
- controlled export of genuine village surplus;
- trade-driven village prosperity or development;
- route disruption affecting village availability;
- military or emergency supply requests;
- player permissions for autonomous versus controlled villages;
- multiple stations or regional market hubs;
- richer status displays shared between Millenaire and Trade Post.

These are vision items rather than commitments. They should be evaluated against compatibility, performance, balance, and maintenance cost before entering the implementation sequence.
