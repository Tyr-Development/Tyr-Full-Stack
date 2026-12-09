# Production core — first Geomancy implementation slice (#3)

This is the reusable **payment/output and mining-math core**, not yet an in-world generator. See the dated owner decisions on #3 and the design philosophy. The Java model is immutable and uses native resource identities; the decoder is a JSON entry point, not yet a registered Minecraft recipe type or reload listener.

Example payment/output data (illustrative; no active recipe, registry bindings or final balance approved):

```json
{
  "outputs": [
    {"item":"minecraft:sand","count":1,"weight":98},
    {"item":"astralsorcery:aquamarine_shale","count":1,"weight":2}
  ],
  "payment_options": [
    {"requirements":[
      {"resource":"fluid:minecraft:lava","amount":6,"consumption_chance":0.15,
       "outcome_chances":{"astralsorcery:aquamarine_shale":0.5}},
      {"resource":"fluid:astralsorcery:liquid_starlight","amount":6,"consumption_chance":0.15,
       "outcome_chances":{"astralsorcery:aquamarine_shale":0.5}}
    ]},
    {"requirements":[{"resource":"botania:mana","amount":1000}]}
  ]
}
```

- Options are OR; each requirements array is AND. An explicitly empty requirements array is free base production. Missing options, unknown fields, duplicates, nonpositive amounts/weights, and invalid probabilities fail closed. Chance defaults to 1, precision is exact millionths, amounts are positive integral native units (fractional resource adapters will need a declared exact scale). Output override keys name outcomes in that recipe.
- Plan exactly one output unit/roll: preflight capacity for every possible outcome (conservative backpressure), select first feasible configured option, then nearest eligible reservoir per resource (stable backing identity tie-break). This first-option policy is a provisional engineering default, not a final balance choice. The caller supplies loaded, permitted, deduplicated, typed extractable snapshots and excludes catalysts/self. No world search is implemented yet.
- An individual resource requirement is funded whole by one reservoir. Replan after every completed roll to exhaust nearest providers before moving outward; never combine remainders into a partial payment. Separate deterministic tool operating quote can use different resources; identical resource costs are added before checking availability, not double counted. No repair waiver is assumed for a free base group.
- Each output and resource consumption roll is bound to one immutable plan; require full presence even at 0% chance. Output-capacity or unfunded preflight consumes no randomness. Revalidation never rolls again. The planner does not debit, reserve or grant output, and cannot guarantee cross-provider atomicity. Runtime must persist pending plans and recover exact partial debits, including restart and invalidation behavior, before enabling any production. Failed settlement must not resample or generate output.
- MiningWork uses effective native item speed supplied by a future stack adapter; Efficiency applies only above speed 1. Negative hardness/incorrect harvest eligibility are nonproductive; zero hardness takes one tick. Expected standard wear is rational damage/(Unbreaking+1); no actual item damage, player abilities or area mining. Integer/fractional surcharge settlement, exact vanilla boundary tests and powered-item charging remain future runtime work.
- Tests include independent probabilistic rolls, output bias prevention, group fallback, nearest whole-unit selection, duplicated backing identity, overflow, blocked/no-payment cases, free base plus wear, and an alternative data-only manufacturing example without engine changes.

Next: registered data/recipe and catalyst matching, persistent channel work and payment journal, generic fluid/FE adapters with simulated/verified commits, minimal Font block/menu, optional native provider/tool adapters, authored assets, JEI/EMI and TMM configuration/QA. No new dependencies or distribution. No assertion of gameplay acceptance.
