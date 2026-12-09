# Tyr Full Stack — design philosophy

Owner-approved design direction, 2026-12-07. Work ledger: [#1](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/1).

## Purpose

Tyr Full Stack is a reusable, declarative engine for complete systems of material and world interaction. It is not inherently technological, magical, biological, psionic, or otherwise tied to a setting. A **stack** is a coherent content paradigm with enough breadth and depth to serve as a player's primary way of developing their equipment, resources, infrastructure and civilization. Different stacks achieve comparable functional ends through genuinely different mechanics and aesthetics, not merely renamed or retextured copies.

Too Much Tech (TMT) is the intended flagship environment for the initial technological interpretation; it is not a required dependency or a restriction on other stacks or consumers. Magic, hybrid and other thematic stacks must be expressible using the same infrastructure. The initial design lineage is the [Three Paths document](https://docs.google.com/document/d/114mTRzlr-N-jcOa_HwOSjn_9UBTLcpY7y81KRCilI8U/edit): Greenbond, NecroTech and Master Psionic, subsequently expanded with a fourth biotechnology concept. These are initial content directions, not an exhaustive roster or a frozen name, tier, balance or exclusivity contract.

## Definition of complete

Adopt the eleven-domain editorial capability rubric from TMM's Mod Capability Atlas (not its separate 29-axis factual research inventory). The original scale is:

| Score | Meaning relative to vanilla |
| --- | --- |
| 0 | Absent |
| 1 | Some assistance |
| 2 | Significant assistance |
| 3 | Independent |
| 4 | Superior |
| 5 | Transformative |

TMM's Major Magic classification requires 9–11 independent domains and both personal and base-development breadth. Full Stack sets a higher bar: **each complete stack must score 4 or 5 in every one of the eleven domains**, independently. Minimum total 44/55 is necessary but not sufficient; no average, other stack, or outside mod can compensate for a deficient domain. Partial stacks may be developed and tested incrementally but must not be called complete. Unverified capability is unknown, not an assumed score.

| Domain (TMM terminology) | Illustrative Full Stack scope |
| --- | --- |
| Combat | Weapons, offensive equipment, defenses that attack, combat constructs |
| Protection | Armor, shields, defensive infrastructure |
| Survival | Nutrition, healing, environmental protection |
| Gathering | Harvesting, extraction, renewable resources |
| Industry | Processing, energy/resource generation, manufacturing, automation |
| Construction | Assisted placement, excavation, building and terrain manipulation |
| Transportation | Equipment, vehicles, travel and teleportation infrastructure |
| Logistics & storage | Resource storage, transport, routing, filtering, remote access |
| Life & agriculture | Growth, harvesting, breeding, mob and crop management |
| Death & recovery | Equipment/infrastructure-mediated death prevention, resurrection and recovery |
| Advancement | Coherent unlocks, research, upgrades and technological or thematic tiers |

Track energy/resource generation, buffering, distribution and consumption explicitly within industry/logistics. Energy need not mean FE: growth, mana, biomass or other resources are legitimate when their accounting and interfaces are defined. The examples are illustrative, not mandated implementations or prescriptions for every stack.

For a completion review, document each domain's concrete survival-obtainable features, entry and advanced capabilities, inputs/outputs, limitations, unlocks, and rationale for a score of 4 or 5. Distinguish source evidence, shipped configuration, asset completeness and actual runtime acceptance. A generic handler, creative-only item, external mod capability or merely planned feature does not establish a score. Associated Progression powers may be recorded as complementary integration, not used to conceal a gap in Full Stack's own equipment/infrastructure. Demonstrate actual relevant behavior, including meaningful negative and lifecycle cases, before claiming first-party gameplay completion. Maintain an independently reviewable stack-by-domain matrix; no implementation scores are assigned by this design record.

Rubric provenance, pinned TMM integration snapshot `4c9d42c41eecd28c705d16633314257faac93071`:
- [11-domain scale and classification](https://github.com/heatwaveqc/Too-Much-Magic-Modpack/blob/4c9d42c41eecd28c705d16633314257faac93071/docs/mod-capabilities/mods/advanced-magic-evaluations.md)
- [Botania family example, 54/55](https://github.com/heatwaveqc/Too-Much-Magic-Modpack/blob/4c9d42c41eecd28c705d16633314257faac93071/docs/mod-capabilities/mods/botania-family-evaluation.md)
- [Atlas research framework and distinction from editorial evaluation](https://github.com/heatwaveqc/Too-Much-Magic-Modpack/blob/4c9d42c41eecd28c705d16633314257faac93071/docs/mod-capabilities/README.md)

## One engine, many stacks

All Java implements generalizable capabilities and shared plumbing. Actual content implementations belong almost entirely in declarative configs/data definitions and separately authored assets. Prefer composable typed capabilities, registry-backed definitions, data-driven recipes, tags, predicates, resource types, costs, triggers, progression gates, and parameterized behavior. Do not hard-code stack identity or create parallel implementations of the same mechanics for different themes. A genuinely new mechanism may require Java, but its contract, validation and behavior must be reusable by other stacks. Follow the shared Tyr modular extension contract; avoid speculative abstractions and implement the minimum sufficient reusable machinery for actual content needs.

Illustrative capability families (not a fixed schema or class catalog): producers, processors, reservoirs, networks, growing structures, equipment, world manipulators, autonomous agents, multiblocks and dimensional infrastructure. An oreberry tree, ore digester and psionic materializer may compose the same underlying production/processing capabilities with different triggers, costs, spatial rules and presentation. This is mechanical diversity through composition, not cosmetic reskinning.

Assets are content, not a substitute for mechanics. Models, textures, animation, sounds, localization, guide material and other presentation assets must be authored for the stack and their rights verified. Data-driven does not imply that every new block/item/entity or asset can be hot-reloaded: respect Minecraft/NeoForge registration and lifecycle constraints; distinguish startup registry definitions from reloadable data and runtime state. Define validation, failure semantics, persistence, server authority, multiplayer isolation, bounded world operations and resource conservation/intentional conversion rules as capabilities are implemented.

### Fifth Stack Test

A pack author or addon author must be able to define an entirely new complete stack in a different thematic paradigm using configuration/data and original assets, without writing Java or editing existing engine code, provided the underlying mechanics already exist. The test covers resource/energy types supported by the engine, producers, processing recipes, gear, storage/logistics, structures, tiers/gates and optional Progression integration. Prove representative executable data-only compositions and negative validation cases; ultimately demonstrate eleven-domain breadth for a new stack. New genuinely missing mechanisms are implemented once as generalized extensions, then exercised across content. The test is an architectural acceptance target, not a claim of current support.

## Recipe and item discoverability

Owner direction, 2026-12-09: **if a Full Stack capability crafts, processes, grows, harvests or produces resources, its public recipes must be discoverable in both JEI and EMI.** This is part of feature acceptance, not an optional post-release enhancement. Apply the existing [Tyr Minecraft discoverability contract](https://github.com/heatwaveqc/Tyr-Development-Standards/blob/main/profiles/minecraft-discoverability.md) ([Standards #8](https://github.com/heatwaveqc/Tyr-Development-Standards/issues/8)) to every stack and data-defined machine.

- Expose public items and blocks through valid searchable creative-tab entries; ordinary supported crafting recipes use native viewer discovery. Respect intentional hidden/progression/technical exclusions under the shared contract.
- Custom production and processing types require acquisition and usage views in both viewers. Derive them from the actual loaded, validated machine and recipe definitions, using stable recipe/category IDs and a common neutral display projection rather than separate manually curated recipe lists. New data-defined producers and recipes using existing capabilities must inherit discoverability without per-recipe Java or duplicate viewer registrations.
- Show the machine, inputs, retained catalysts/designators versus consumed reagents, relevant tools, required energy/payment alternatives (OR groups and AND requirements), possible outputs, counts/weights or probabilities, and applicable timing/conditions when supported. Distinguish output chance from resource consumption chance, and configured rates from tool- or state-dependent estimates. Never advertise unsupported recipes, hidden content, guaranteed random byproducts, or misleading autofill.
- JEI and EMI integrations are optional client adapters: neither viewer is a mandatory gameplay dependency, and a dedicated server must not load viewer/client classes. Reuse Tyr Library's reviewed neutral display and viewer adapter contracts as available; coordinate genuinely missing shared capabilities upstream. Do not add or upgrade a dependency without the applicable artifact review.
- Verify coverage against actual registered items and loaded recipe definitions, including reload, absent optional providers, gates, representative recipe input/output parity, and both acquisition and usage searches. Test JEI only, EMI only, neither, and both with applicable bridges and no duplicate pages, at separately authorized runtime QA. Record pending integration explicitly; source slices may precede adapters, but public production capability acceptance requires discoverability or an explicit justified exception under the shared standard.

Geomancy is the first Full Stack consumer: its construction variants must be searchable and its production recipes must expose both channel requirements, tool/payment rules, weighted products and alternatives. The reusable producer display contract should also cover future agricultural and other data-driven producers. This requirement does not authorize a new dependency, build or release, nor change approved gameplay balance.

## Ownership and integration

**Progression owns what the player can become and do innately; Full Stack owns gear, blocks, machines, resources and infrastructure.** Full Stack may associate a stack with a Progression Path or consume configured skill/form entitlements, and verified player-attributed infrastructure operations may feed Progression awards via a supported API. Neither duplicates the other's ledger, unlock authority or runtime. Item/equipment-owned effects and block-mediated effects remain Full Stack domain behavior; intrinsic player powers and permanent player-owned skill effects remain Progression behavior.

| Progression | Full Stack |
| --- | --- |
| Innate flight | Jetpack or vehicle |
| Personal regeneration | Healing or regeneration chamber |
| Unarmed harvesting | Powered mining tool |
| Intrinsic defenses | Armor or shield |
| Innate teleport | Teleportation network |
| Innate resurrection | Cloning/recovery chamber |
| Personal growth power | Automated growth accelerator |
| Player skill trees, XP, permanent unlocks | Infrastructure, equipment, recipes, upgrades |

A stack need not correspond one-to-one to a character Path. Association, exclusivity, construction/use gates and progression reward rules should be configurable where supported; no mandatory character enrollment or default restriction is established by this philosophy. Specific balance, eligibility, dependency requirements and APIs must be agreed and verified before implementation. Keep native provider authority, avoid duplicate rewards, and do not assume an external API exists solely because it is desirable.

Tyr Library supplies neutral reusable services where justified by consumer needs. Tyr Progression supplies character advancement; Tyr Economy owns valuation and matter exchange policies; Full Stack owns its content and infrastructure mechanics; packs own their own balance, overrides, roster and narrative. No reverse/circular dependency or duplicated shared service. Follow [Tyr engineering standards](https://github.com/heatwaveqc/Tyr-Development-Standards/blob/main/standards/engineering.md) and [upstream/downstream workflow](https://github.com/heatwaveqc/Tyr-Development-Standards/blob/main/workflows/upstream-downstream.md).

## Delivery principles

Develop coherent vertical capabilities with cross-stack reuse rather than four isolated Java implementations. Preserve multiple ways to accomplish tasks, meaningful differences in operation, and early labor-intensive to advanced efficient/automatable progression where appropriate. Functional parity is breadth, not identical throughput, recipes or costs. Establish each stack's intended identity and distinguish mandatory shared behavior from its own thematic tradeoffs. Reuse existing Tyr/platform mechanisms before creating new ones.

This design record approves philosophy, scope boundaries and completion criteria only. It does not authorize gameplay implementation, specific schemas/classes, asset production, dependency pins, runtime integration, release, or product onboarding changes. Current product governance is defined by the repository's main AGENTS.md and integration operations; feature-specific authorization remains separate from this design record.
