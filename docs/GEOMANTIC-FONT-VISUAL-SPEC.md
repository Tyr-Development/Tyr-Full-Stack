# Geomantic Font — visual specification

Owner-approved art direction, 2026-12-09. Acceptance and implementation ledger: [Full Stack #3](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3). This is the consolidated model/render handoff for Codex and the Geomancy workstream; it supersedes earlier ambiguous face/miniature-display proposals. It does not authorize a build, release, new recipes, or a gameplay balance change.

## Design goals and silhouette

A compact, symmetrical magical automation apparatus with a thick, grounded lower base, four outward-facing reaction panels and a clear upper central pillar. The four lower extensions and central column recall the broad silhouette of older magical mana-distribution blocks, but use original geometry and presentation, not a copied model. Keep the machine readable from normal player viewpoints. It should communicate its construction tradition, inputs, target designators, installed tool, buffered products and productive activity without opening a menu.

## Persistent construction appearance

The crafting recipe determines two independent cosmetic properties:

- **Construction stone:** default material for the base, upper shoulders, structural frames and connectors.
- **Signature reagent:** permanent flat inset/emblem beneath the clear upper pillar, corresponding to the original crafting reagent.

For example, a Botania-crafted Font uses Livingrock and a Rune of Earth inlay. The inlay is independent of either channel's runtime modifier. Construction style is cosmetic, never a restriction on energy, tools or production recipes. Persist both validated appearance identities through crafting, placement, saving, breaking/drops and replacement. Prefer registry-keyed item/component and block-entity data rather than a registry-sized blockstate variant enum. Reuse native atlas sprites/model-derived textures when supported; do not copy external texture or model assets into this project.

## Fixed geometry and directional material assignments

The upper base, panel frames and connectors retain construction stone. On EACH cardinal side, the lower three quarters of the lower-base face use the target-designator block texture for the channel owning that face, when a designator exists. Otherwise use construction stone. This is four independently addressed faces, with two shared channel assignments, not two arbitrary halves or a global material replacement.

| Face | Input panel | Lower-base modifier region |
| --- | --- | --- |
| North | North socket | N–S designator or construction stone |
| South | South socket | N–S designator or construction stone |
| East | East socket | E–W designator or construction stone |
| West | West socket | E–W designator or construction stone |

The permanent signature reagent inlay below the pillar never changes as a consequence of production or modifier changes.

### Input panels

Four fixed-geometry surfaces extend outward from the lower base, one per cardinal input socket. These surfaces borrow the relevant input's texture/material:

- Empty: clear glass / empty appearance.
- Block input: corresponding native block texture.
- Fluid input: native fluid sprite and tint, including atlas-native animation where applicable.
- Non-block item: proposed flat inset item sprite/icon treatment; no miniature object render.

**Do not render input contents as separate items, miniature blocks, or fluid volumes.** The panels do not represent fluid levels or stack counts. Only their appearance identity changes. Preserve fixed geometry across input states.

## Clear central pillar and tool

A glass/crystalline/translucent upper column is the visual focus. Display the actual equipped Resonance Core harvesting tool within it, using its native item representation. An empty core is an empty display, not an invented virtual tool model. A valid running channel contributes to column glow and tool bob: zero = no glow/stationary, one = dim glow/gentle bob, two = bright glow/faster bob. The runtime distinguishes internal readiness from the last cycle result. A ready channel that completed no paid attempts because of insufficient funding triggers a red flash for half the following cycle; the glow intensity and bob rate still reflect readiness. Missing harvest eligibility is output-specific, and is not an energy warning. Actual input changes immediately refresh the internal readiness snapshot and reset/start the clock; no continuous polling. A newly loaded machine initializes readiness at its first loaded observation. Optional restrained pillar shimmer is an embellishment, not a requirement. No particle spam. Activity reflects valid running configuration, not a guarantee of successful payment or production.

## Buffered product displays

Each nonempty logical product buffer contributes one representative item, regardless of its count. The Geomantic Font has six output buffers (three per channel). Render at most six products:

| Nonempty output buffers | Arrangement |
| --- | --- |
| 0 | No displayed products |
| 1 | Centered above the pillar |
| 2–6 | Distributed around the pillar, in stable positions |

All displayed products rotate slowly and bob gently up and down, including while production is idle. Prefer stable logical slot ordering, evenly spaced positions for multiple products, and restrained motion rather than chaotic orbiting. The display is a projection of current buffer identities; it does not predict future output or guarantee that a large queue is distinguishable from a small one. No real dropped-item entities. With automatic export, a fully drained buffer appropriately has no display.

## Canonical directional example

Construction appearance: Livingrock, permanent Rune of Earth inlay. Installed tool: Manasteel Pickaxe in the clear pillar.

| Channel | Inputs | Target designator | Illustrative output |
| --- | --- | --- | --- |
| N–S | North lava, South water | Astral Marble | Marble |
| E–W | East lava, West liquid starlight | None | Sand / Aquamarine Shale |

| Face | Panel texture | Lower three quarters of lower-base face |
| --- | --- | --- |
| North | Lava | Marble |
| South | Water | Marble |
| East | Lava | Livingrock |
| West | Liquid Starlight | Livingrock |

Upper base, connectors and frame remain Livingrock; the Rune of Earth remains beneath the pillar. Actual nonempty buffered products hover above/around it. This is the owner-confirmed **visual mapping fixture**, not approval of these recipes, resource prices or Astral gating.

## Rendering and performance contract

Prefer a static baked/cached model for neutral geometry and fixed surfaces, with a narrowly scoped client dynamic render layer for tool, products and pillar glow. At most seven separately animated objects (one tool, six product representatives). No per-frame texture synthesis or repeated registry/texture resolution; cache appropriate native sprite/model/material references and geometry where supported. Resolve textures and tints with the actual pinned Minecraft 1.21.1 / NeoForge 21.1.265 client APIs. Rendering is client-only; dedicated server code must not link client classes.

Separate authoritative inventory/persistence updates from compact visual state updates:

| Visual element | Invalidate only on |
| --- | --- |
| Construction stone / signature inlay | Placement or cosmetic identity change |
| Lower-base regions | Relevant channel designator appearance change |
| Input panels | Empty/nonempty transition or relevant input appearance change |
| Tool / product displays | Empty/nonempty transition or item identity/relevant component change |
| Pillar glow and tool activity | Ready-channel count or warning transition |

Changing a product count from 200 to 201, or changing a fluid amount without changing its identity, must not rebuild visuals or send a visual-state packet. Coalesce meaningful changes; provide initial chunk/tracking synchronization and update only tracking clients as needed. Animate locally using client time/partial ticks without server animation packets. Do not trigger chunk geometry rebuilds for per-frame animation. Invalidate cached resources on client resource reload; use a deterministic neutral fallback for missing/unavailable texture assets or unsupported model/material cases. Use bounded render extents, frustum/distance culling and stable rendering order, particularly for translucency. Profile many visible Fonts before claiming performance acceptance.

## Scope and handoff

This is a Font-specific presentation, not a universal machine shape or GUI. Other producer topologies may need different models, slot mappings, interfaces or client renderer implementations. Keep appearance projection, native inventory and generic production logic separate. The current approved Font topology is documented in [PRODUCER-INVENTORY.md](PRODUCER-INVENTORY.md) and the packaged [topology definition](../src/main/resources/data/tyr_full_stack/producer_topologies/geomantic_font.json).

Implementation priority: silhouette; correct panels; correct lower-face assignments; tool visibility; product displays; active animation/glow; optional embellishments. Exact voxel proportions, UV treatment for unusual native models/non-block modifiers, multi-output anchor coordinates, bob/rotation speeds and fallback materials are implementation details to propose/verify, not additional approved aesthetic choices. Produce original model/texture assets with previews for review. Codex may use local Blockbench/Blender to prepare assets; neither application is a runtime dependency.

## Acceptance checklist (not yet executed)

- Verify the canonical Livingrock/Marble example from all four sides, including correct face-to-channel mapping.
- Swap/remove either designator; only its two lower faces change. Swap inputs independently; only respective panel appearance changes. Empty inputs show glass; never display separate input objects.
- Craft or place two tradition variants, save/reload and break/replace; construction stone and signature reagent persist independently of runtime slots.
- Insert/remove/change the tool; verify clear pillar visibility and correct active/idle feedback.
- Exercise 0 through 6 occupied output buffers, including equal item identities in different slots and immediate export; confirm bob/rotation, centered singleton, stable multi-output placement and no ghost products after drain.
- Repeated nonzero count changes and same-fluid amount changes do not generate visual invalidations or animation packets. Inspect resource reload, chunk tracking/unload, dedicated server safety, missing sprites and translucency/culling.
- Compare client render/frame cost and packet/update counts for a representative dense production facility; no FPS target claimed before profiling.

Source decisions: [initial art direction](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3#issuecomment-7568006866), [fixed panel clarification](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3#issuecomment-7568059502), [construction appearance](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3#issuecomment-7568199345), [final directional mapping](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3#issuecomment-7568313653).

### Interface diagnostic contract

Visually separate the two channels and direct arrows toward their dedicated outputs. A red X marks an invalid configuration; a distinct rift icon marks each output whose harvesting requirement cannot be met. Show energy shortage, blocked output and payment failure separately with explanatory hover text. Use compact cached status and client-local warning countdown; no per-tick animation packets or repeated server matching. Do not label unknown post-reset state as an invalid recipe. Native renderer/menu synchronization and presentation remain implementation acceptance cases.
