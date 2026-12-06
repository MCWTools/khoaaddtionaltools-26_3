# KhoaAdditionalTools status

- Addon for KhoaTools (Minecraft 26.3, Fabric Loader 0.19.5, Loom 1.18-SNAPSHOT, Java 25). Mod id `khoaadditionaltools`, depends on `khoatools >= 1.8.0`.
- Loads through the KhoaTools entrypoint `khoatools-addon` (`khoa.additional.AdditionalAddon`). KhoaTools 1.8.0 added `KhoaFeatureRegistry.register(feature, category)` and `ensureCategory(name)`; the category placement happens only the first time a feature id is seen, so user moves are kept.
- `libs/khoatools-1.8.0.jar` and `libs/KhoaAPILibs-1.4.0.jar` are copies used to compile/run; refresh them when KhoaTools changes its API.

## Calculator (first tool, category "Math")
- Engine: `khoa.additional.calc` (pure Java, no Minecraft): exact rationals, BigDecimal for irrational values, equations, systems, inequalities, sigma/prod, limits (max digits, time, sigma terms).
- Card + commands: `/khoaadditionaltool calculator <expression>`, `/khoatoolsclient calculator <expression>`; GUI `CalculatorScreen` (click a card or run the command without arguments). Click any answer to copy it.
- Conventions: `//` and `%` are remainder, `-2^2 = -4`, `i` is a plain identifier, `xy` is one identifier (write `x*y`).

## Verified
- `gradlew.bat calcTest`: PASS 1520/1520 (engine self test), 2026-12-06.
- `gradlew.bat build`: successful, `build/libs/khoaadditionaltools-0.1.0.jar`.
## Not verified
- In-game run (`gradlew.bat runClient -Paddontest`, log `run/config/khoaadditionaltools-test.log`) did not finish: the dev client stopped while loading atlases when the machine ran low on memory. Card, category "Math", commands, screen rendering and chat click-to-copy are therefore UNVERIFIED in game.
