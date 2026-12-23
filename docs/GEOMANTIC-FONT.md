# Geomantic Font

[Acceptance and design history](https://github.com/Tyr-Development/Tyr-Full-Stack/issues/3) · [Visual specification](GEOMANTIC-FONT-VISUAL-SPEC.md) · [Test pack](../src/main/resources/font_test)

This implementation is for opt-in gameplay testing. The block and item are registered, but crafting, ticking and the supplied world interactions require the optional server datapack. Enabling it changes fluid contacts throughout that world. Use a test save. The module is not part of the current TMM build.

## First run

1. With the module installed, select **Geomantic Font • test** when creating a test world. On an existing test server, an operator can check `/datapack list available` and enable `/datapack enable "mod/tyr_full_stack:font_test"`. Verify it appears in the enabled list. These commands still need in-game verification.
2. Craft a Font using a row from the table below. For a vanilla-only test, an operator can use `/give @s tyr_full_stack:geomantic_font`. The unstyled test item uses smooth stone.
3. Place the block. Fill opposite panels with one water bucket and one lava bucket. Either order works. Leave the target and tool empty. Collect cobblestone after the first five-second cycle. The machine returns empty buckets and retains the two fluids.
4. Open the screen with an empty hand. The top track runs north–south. The other runs east–west. Each has its own target and three dedicated outputs. Click a product for a stack, right-click for one, or shift-click to collect. Place a chest above for automatic export.
5. With an empty cursor, press **?** to browse available reactions. Use **<** and **>** to page. Hover over the results for relative weights, harvested variants and external costs. Press **?** again to return. Guide icons cannot be transferred.
6. To dismantle, remove the tool and items in the screen and drain sockets with empty containers. Remove the products, then break the empty machine. The dropped Font retains its construction stone and central inlay. Pistons cannot move it. Command replacement and destructive third-party world editing can still lose contents.

## Crafting traditions

All routes use four matching stones in the corners, three matching glass blocks at the top center and sides, a center reagent and a hopper at the bottom center. Each [shaped recipe](../src/main/resources/font_test/data/tyr_full_stack/recipe/geomantic_font) checks that its optional ingredients exist. Construction changes appearance only. These are trial ingredients for balance review. Registry identity alone does not establish acquisition difficulty.

| Route | Corners | Glass | Center |
|---|---|---|---|
| Ars | Sourcestone | Glass | Conjure Terrain glyph |
| Botania | Livingrock | Mana Glass | Rune of Earth |
| Primal Magick | Runed Marble | Glass | Earth Rune |
| Malum | Twisted Rock | Earthen Spirited Glass | Earthen Spirit |
| Astral Sorcery | Runed Marble | Glass | Rock Crystal |
| Theurgy | Stone Bricks | Glass | Abundant Earthen Matters Niter |
| Forbidden & Arcanus | Arcane Polished Darkstone | Runic Glass | Rune |
| Roots Classic | Mossy Stone Bricks | Glass | Attuned Standing Stone |
| Witchery | Mossy Stone Bricks | Glass | Attuned Stone |
| Aura Cascade | Fortified Stone | Fortified Glass | Arcane Orange Ingot |
| Psi | White Psimetal Plate | Glass | Psigem |
| Occultism | Otherstone Bricks | Glass | Spirit Attuned Gem |
| Goety | Shade Stone | Glass | Earth Punch Focus |
| Neo Vitae | Bloodstone | Blood Stained Glass | Earth Ritual Stone |
| Pastel | Tuff | Topaz Glass | Topaz Shard |
| Arcane Archives | Stone Bricks | Glass | Material Interface |

## Reactions and power

The two input sockets and the target are retained on each track. Right-click an empty panel with a block or fluid container. The bottom three quarters of each lower face accept the shared target for that pair of faces. The menu accepts other items and provides container transfer and removal. Filling an occupied panel directly cannot replace or top up the contents. Partial fluids need a compatible container.

| Inputs | Target | Result and external charge |
|---|---|---|
| Water and lava | Empty | Cobblestone, or stone with eligible Silk Touch |
| Water and lava | Obsidian | Obsidian for 1,000 mB of external lava per attempt |
| Lava and blue ice | Soul soil | Basalt |
| Lava and lava | Gravel | Netherrack |
| Liquid starlight and lava | Empty | Sand 799/800, aquamarine shale block 1/800 |
| Liquid starlight and water | Calcite | Astral raw marble |
| Ether and lava | Voidstone | Voidstone, after obtaining a local sample |

The free wooden baseline has no enchantments. Install a tool for native speed, harvest eligibility and enchantments. A failed harvest can spend wear without producing a block. A red X indicates an invalid configuration. A violet rift marks an inaccessible outcome. Hover the center indicator for the most recent cycle status. Dim or bright glow indicates one or two ready channels. Red indicates that a ready channel could not fund any attempts during the last cycle.

The [price table](../src/main/resources/font_test/data/tyr_full_stack/tyr_full_stack/font.json) accepts a cycle of 1–6,000 loaded ticks and positive decimal repair rates with up to six fractional digits. The default is 100 ticks. The Font selects one affordable repair currency for an attempt after reserving mandatory costs. Each actual point after Unbreaking costs 256 FE, 120 Botania Mana, 8 Ars Source, 5 mB EvilCraft blood or Neo Vitae Essentia Vitae, 1 Goety soul energy, 1 Mahou or 0.12 mB liquid mana. Liquid mana rounds up across both channels for that cycle only. An incomplete payment earns no rounding credit. The supplied topology disables physical wear fallback.

**Multiplayer.** Loaded providers within two blocks horizontally on each axis and one vertically are eligible automatically, including diagonals. This is a 5×5×3 box excluding the Font. A claim can restrict placement. A Font outside the claim can still draw across its boundary if a provider allows extraction. Only provider-native restrictions apply to supply, including the placer identity where supported. Standard capability positions are local endpoints. Multiple faces of one endpoint share an identity. Machine costs cannot pool partial balances across positions. Different ports of a network may still expose the same supply. Exact extraction is checked on every debit.

## Recipe viewers

With the Library 0.3.0 adapter and the test datapack enabled, use the Font item to look up its processes. Both sockets and the optional target are marked as retained. A charged fluid appears separately as a consumed input. Obsidian, for example, requires a retained lava socket and an additional 1,000 mB of lava per attempt. Hover a result for weight, harvest and payment details. Stone and cobblestone are alternative harvests of one reaction. A process page cannot fill or operate the machine.

EMI handles the pages when both viewers are present. With only JEI installed, its own category handles them. The built-in guide stays available without a viewer. Login and datapack reload replace the server-selected pages for that connection.

## Evidence and remaining tests

The [shared contact definitions](../src/main/resources/font_test/data/tyr_full_stack/tyr_full_stack/geological_reactions) use the existing server reload. Native mirrors leave world behavior intact. New contacts replace the first flowing fluid beside the second fluid or block. A substrate, when specified, is directly below the first fluid. Native water/lava cobble uses the placement event for seed overrides only. Other new contacts use NeoForge's ordered registry. Native callbacks can win first. A matching Font recipe alone does not prove world contact order.

The test set uses the [TMM registry snapshot](https://github.com/Tyr-Development/Too-Much-Magic-Modpack/blob/a4dc74202f38b566aa23b012f60d677ce5c4111b/docs/registry/2026-11-29-2fb5d1cf/indexes/manifest.json), the [natural stone audit](https://github.com/Tyr-Development/Too-Much-Magic-Modpack/blob/a4dc74202f38b566aa23b012f60d677ce5c4111b/docs/NATURAL-STONE-GALORE-RECIPES.md) and the pinned provider investigations on #3. The registry is historical. Individual output and ingredient IDs were checked against runtime rows. Native collision evidence includes Astral 2.0.3.59, Pastel 1.1.5.5, Goety 3.2.3 and Alex’s Caves 1.1.2. The added thematic contacts are new Full Stack behavior. No copied models or textures. Held for further verification are progression crystals, special terrain and byproducts, uncertain source variants and interactions that duplicate a progression route.

Before public activation, test the following in an authorized build.

- Compare both input orders to actual world contacts, including mixtures with competing native reactions. Test source preservation, repeated generation, local seeds, substrate removal and Silk Touch. Review all craft costs and progression. Check third-party worlds with and without each provider.
- Verify containers and remainders, simultaneous menu users, automation, full outputs, source exhaustion, partial payments, indestructible tools, reloading the pack, tracking clients, unload/restart and removal. Profile idle and busy arrays. Verify dedicated server startup.
- Check the four directional surfaces, texture and language reload, staircase of zero through six displayed products, construction identity after replacement and warning timing. Confirm the in-game recipe guide and creative search across reloads.
- Verify native acquisition for the 16 crafting traditions. With neither viewer, each individually and both together with EMIsemble, check uses of lava, the Font, soul soil and blue ice. Check sources of basalt, stone and cobblestone. Expect one process per configuration and no transfer button. Confirm the 799/800 and 1/800 weights on the starlight reaction. Disable the test datapack and reload, then connect to a different server. Old pages must disappear. Verify the guide works with Library 0.2.1 or without Library.
