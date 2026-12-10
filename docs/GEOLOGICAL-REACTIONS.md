# Geological reactions — first shared world/Font pilot (#3)

Owner-approved direction: declare custom geology once, adapt to native world contacts and the existing Font recipe catalog. No fake Level, native registry introspection, new producer scheduler, or global fluid scan. Existing native world behavior remains authoritative for mirrored reactions.

Server datapacks may define records at `data/<namespace>/tyr_full_stack/geological_reactions/<path>.json`. The existing producer reload publishes the geometry and generated producer recipes together in one immutable snapshot, cleared at server stop. IDs are the datapack resource IDs; reversed distinct fluid pairs receive a generated /reversed ID. The current Font projection uses two full 1000mB sockets (retained except the explicit source solidification debit) and a retained exact-item substrate modifier (or empty modifier), one deterministic outcome and no base payment; normal installed tool wear remains separately quoted.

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
| Lava/water obsidian | native_side_source | none | native | 1000mB lava consumed, water retained, explicit Font selector |
| Lava downward onto water, stone | native_down | none | native | deferred: eligible Silk Touch vs cobbled drop |
| Lava/lava netherrack | custom_side_flow | gravel | shared native adapter | retained/free |

For the native variants set first_fluid=minecraft:lava, second_fluid=minecraft:water and result=minecraft:cobblestone, minecraft:obsidian or minecraft:stone respectively. These are source-audited mirrors, not interception of existing vanilla definitions. Source solidification projects only with an explicit `font_modifier` item ID to distinguish it from the free flow recipe; this is a machine selector, not a world substrate. Example selector `minecraft:obsidian` is a test fixture only, not an approved gameplay choice. The first fluid is consumed directly from its socket, including in reversed arrangements. No external energy reservoir substitutes for that input. Directional stone remains unprojected until native eligible Silk Touch result selection is implemented. No weighted custom outcomes, generic non-lava registration, third output topology, price changes or public content in this slice. These are follow-ups, not new parallel systems.

Type A: fixtures check directional geometry separation, exact shared output, modifier and socket matching, free retained projection and rejection of overlapping custom pairs. Type B/C later: flowing lava over gravel beside lava produces netherrack and retains neighboring source/substrate; source lava is not transformed by the custom rule; native water/lava and basalt precedence unchanged outside setup; empty/unloaded/reloaded data, cancellation or mutation by other placement hooks, both Font orientations and harvesting/consumption acceptance. Do not claim native game verification from isolated unit tests. No assembly, boot, release or public activation authorized.
