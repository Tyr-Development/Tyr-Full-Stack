# Declarative producer recipe matching (#3)

Seventh source slice: retained positional hybrid input predicates (empty, exact item, item tag, exact fluid with minimum amount), explicit modifier and tool predicates, deterministic priority, ambiguous equal-priority match fails closed, ordered outcome-to-logical-output mapping. Native item/fluid identity snapshots are defensive copies. This is the same catalog for runtime and future neutral JEI/EMI projection, not two manually curated recipe lists. Server reload listener reads data/<namespace>/tyr_full_stack/producer_recipes/<name>.json; builds complete catalog before publishing; clears on server stop. Exact registered data and matching tests, not a vanilla RecipeManager recipe type or client sync. Missing optional item/fluid IDs do not match; output resolution already fails closed. Native item tag matching occurs against live stack, not a stale cached tag expansion. Fluid tag/component-specific input predicates, unordered pairs, consumed internal reagent transactions and native tool/work quotes remain future extensions. No production recipes are shipped by this slice; test fixtures are illustrative, not balanced or enabled content. Concrete environment must bind recipe ID/revision, matched native inputs/components, tool and work/cost fingerprint, player gates and loaded providers; only then may a match become an executable Job. Add validated topology loader and explicit definition-to-topology cross-validation before activation.

Example format (not shipped):
```json
{"topology":"tyr_full_stack:geomantic_font",
 "sockets":[{"kind":"fluid","id":"minecraft:lava","amount":1000},{"kind":"fluid","id":"minecraft:water","amount":1000}],
 "modifier":{"kind":"empty"},"tool":{"kind":"item","id":"minecraft:wooden_pickaxe","amount":1},
 "priority":0,"production":{"outputs":[{"item":"minecraft:cobblestone","weight":1}],
 "payment_options":[{"requirements":[]}]}}
```

Hard safety ceiling: one production-unit attempt per actual cycle tick, maximum 6000 in five minutes at 20 TPS, across all channels. Includes pending settlement attempts, never banks throttled units, rotates first channel and persists cursor. Unit = one roll, not individual count within a configured outcome. Ordinary cadence/output balance remains separate. No game boot or release.

## Adversarial review gates (owner direction 2026-12-09)

1. After concrete block/recipe wiring, before enabling positive native external payments: review exact integrated source for payment/output conservation, replay/partial effects, stale sources, aliasing, save/reload/chunk rollback, reentry, permissions, destructive removal/drop, randomized output bias, extreme inputs and time/budget bounds. Fault-injection and regression tests; resolve critical issues or keep affected execution disabled. Do not claim cross-provider disk atomicity from NBT.
2. Before first playable release candidate: review complete provider adapters, recipes/balance and EMC/gating, construction identity and render sync/performance, UI/buckets, native logistics/optional mods, JEI/EMI discoverability/reload, data-only extension fixture and exact downstream integration. Record reviewed SHA, findings by severity, fixes/tests, remaining risks and authorized gameplay QA. Routine slice reviews continue; neither gate authorizes full build/boot/publication.
