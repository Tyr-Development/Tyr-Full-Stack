# Geological reactions — first shared world/Font pilot (#3)

> Historical implementation notes. See the [current opt-in Font guide](GEOMANTIC-FONT.md) for activation, interaction types, content and remaining QA.

Owner-approved direction: declare custom geology once, adapt to native world contacts and the existing Font recipe catalog. No fake Level, native registry introspection, new producer scheduler, or global fluid scan. Existing native world behavior remains authoritative for mirrored reactions.

Server datapacks may define records at `data/<namespace>/tyr_full_stack/geological_reactions/<path>.json`. The existing producer reload publishes the geometry and generated producer recipes together in one immutable snapshot, cleared at server stop. IDs are the datapack resource IDs; reversed distinct fluid pairs receive a generated /reversed ID. The current Font projection uses two retained full 1000mB sockets and a retained exact-item substrate or automatically derived source-product indicator (or empty modifier), one to three mutually exclusive weighted generated block outcomes and configurable external base payment; normal installed tool wear remains separately quoted.

Example (not bundled or enabled):
```json
{"geometry":"custom_side_flow","first_fluid":"minecraft:lava",
 "second_fluid":"minecraft:lava","substrate":"minecraft:gravel",
 "result":"minecraft:netherrack"}
```

The custom pilot registers one native lava interaction during common setup using FluidInteractionRegistry. It matches a flowing lava position with a neighboring lava fluid and the configured substrate immediately below, resolves the shared result and invokes the native placement event, block update and fluid effect. No source lava is replaced by this custom rule, no substrate is consumed, and an empty catalog causes no world lookup. Native first-match precedence is unchanged. Source and direction are explicit, but native callback scheduling, neighboring orientation, interference and exact world regeneration must be demonstrated in a later authorized gameplay test. No global scan. Data does not override native reactions by default. The pilot deliberately accepts only two lava inputs for custom contact, avoiding unreviewed native overlaps.

| Pilot | Geometry | Substrate | World | Font projection |
| --- | --- | --- | --- | --- |
| Lava/water cobble | native_side_flow | none | native | retained/free |
| Lava/water obsidian | native_side_source | none | native | 1000mB external lava or configured magical alternative; both sockets and obsidian indicator retained |
| Lava downward onto water, stone | native_down | none | native | eligible installed Silk Touch yields stone; otherwise cobblestone |
| Lava/lava netherrack | custom_side_flow | gravel | shared native adapter | retained/free |

For the native variants set first_fluid=minecraft:lava, second_fluid=minecraft:water and result=minecraft:cobblestone, minecraft:obsidian or minecraft:stone respectively. These are source-audited mirrors, not interception of existing vanilla definitions. Owner decision 2026-12-11: source-block solidification always requires its resulting block as a retained Font target indicator, derived from `result`, not a separately configurable field. This is an intentional exception to physical world parity; the world does not require the indicator. Price each replaced source block at 1000mB of its fluid in an external tank, with configurable magical alternative payment groups. All socket contents and the product indicator are retained. The current side-source geometry defaults to one external 1000mB payment of the first fluid; optional `payment_options` uses the existing producer schema and replaces the default with the configured alternatives. Every source alternative must have a certain positive debit. No automatic currency exchange or invented magical rates. The configured payment is independent of installed tool wear; the native world interaction remains unchanged. Direct socket consumption from PR32 is removed by owner clarification 2026-12-11. Directional stone projects the same retained water/lava configuration at priority 1 over the side-flow cobble mirror (priority 0); native world precedence is unchanged. Both normal and Silk Touch drops use the generated stone as the mining target. The six-output topology supports three generated outcomes per channel. No generic non-lava world registration, final price changes or public content in this slice. These are follow-ups, not new parallel systems.

Type A: fixtures check directional geometry separation, exact shared output, modifier and socket matching, free retained projection and rejection of overlapping custom pairs. Type B/C later: flowing lava over gravel beside lava produces netherrack and retains neighboring source/substrate; source lava is not transformed by the custom rule; native water/lava and basalt precedence unchanged outside setup; empty/unloaded/reloaded data, cancellation or mutation by other placement hooks, both Font orientations and harvesting/consumption acceptance. Do not claim native game verification from isolated unit tests. No assembly, boot, release or public activation authorized.

Source price example (physical option only; add approved magical alternatives as separate requirements groups):
```json
{"geometry":"native_side_source","first_fluid":"minecraft:lava","second_fluid":"minecraft:water","result":"minecraft:obsidian","payment_options":[{"requirements":[{"resource":"fluid:minecraft:lava","amount":1000}]}]}
```

## Weighted generated blocks and harvesting (2026-12-11)

Use either a single `result` block ID or `outputs` (the existing item/weight schema, one block per outcome, maximum three and total weight within a positive Java int). In geology the outcome ID is the generated block, not the final mined item. Custom world placement draws the same weighted block distribution once in its execution callback, never during matching. Native mirrored reactions remain native and their declared weights must be audited against the provider. Source reactions remain deterministic because their retained indicator is the product; weighted source selection needs a separately approved design if discovered.

Example of weighted schema (test illustration only, not a gameplay reaction):
```json
{"geometry":"custom_side_flow","first_fluid":"minecraft:lava","second_fluid":"minecraft:lava","substrate":"minecraft:gravel","outputs":[{"item":"minecraft:sand","weight":799},{"item":"minecraft:deepslate","weight":1},{"item":"minecraft:stone","weight":1}]}
```

Stone and deepslate default to cobblestone and cobbled deepslate. Optional `normal_drops` maps generated block IDs to normal harvested item IDs; the eligible selected installed Silk Touch tool preserves the generated block, while virtual baselines never inherit enchantments. Unharvestable attempts still yield nothing. Each generated outcome keeps its original weight, payment rules, mining reference and stable logical output slot; only its final item identity changes. The same actual item is checked for output capacity and appended after payment. No general loot simulation, Fortune or random multi-item drops in this slice. Three outputs per channel use stable primary, secondary, tertiary IDs; actual GUI and renderer still pending. Source recipes continue to retain all socket inputs and price creation externally. Actual native world callback and full pack parity remain QA obligations.
