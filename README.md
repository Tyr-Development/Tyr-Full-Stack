# Tyr Mod Template

By heatwaveqc, ChatGPT, and the Tyr contributors. A buildable starter for independently versioned Tyr Minecraft mods. Java 21, Minecraft 1.21.1, NeoForge 21.1.265, Gradle 9.2.1, ModDevGradle 2.0.148. The neutral starter has no gameplay, no bundled game assets, and no production dependency on other Tyr mods.

## Create a product
1. Use this repository as a GitHub template (owner must enable the template flag).
2. Follow [product onboarding](docs/ONBOARDING.md): give the new repo a native identity and local governance; create its own owner dispatch console; use the existing central provisioning generator for actual CI/release/dispatch callers. Do not publish the neutral template or copy a console issue number from another repo.
3. Run the exact reviewed product candidate through real compilation, tests, JAR and rehearsal. Separate runtime acceptance and release authorization.

Local check: with JDK 21 and Gradle 9.2.1, `gradle --no-daemon --rerun-tasks check jar`. CI uses the centrally pinned module workflow. Starter release caller is rehearsal-only until product initialization. No public JAR or game launch is triggered by ordinary CI.

Original software is MIT; see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Preserve component-specific and upstream obligations. See [Development Standards](https://github.com/heatwaveqc/Tyr-Development-Standards) for canonical engineering policy.
