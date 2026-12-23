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

## Font Changer (0.4.0, 2026-12-10)
- Card `fontchanger`: own screen with one font dropdown per category (chat, inventory, menu, tooltip, scoreboard, tab list, title/action bar, boss bar), size, drag-and-drop import. Fonts: `.minecraft/khoatools/fonts` (ttf/otf/ttc/otc/woff). Missing characters fall back to the default font.
- Mixins `Font*` in `khoa.additional.mixin`; a category context is set around each part and only text using the default font is replaced.
- Checked in the dev client with comic.ttf: chat, Font Changer screen, creative inventory + tooltip. NOT checked: scoreboard, tab list, titles, boss bar, otf/woff files, drag-and-drop, resource reload.

## 0.5.0 (2026-12-10): features moved from KhoaTools 1.13.0
- `moved/{locator,pw,playlist,oregen,blocktext,movementrecorder,lightplanner}`; same ids except the new `lightplanner`. Needs khoatools >= 1.13.0 (`libs/khoatools-1.13.0.jar`).
- Verified: `gradlew build`, static jar checks. NOT run in game.

## Block Texture Guide (2026-12-12)
- Card `blockguide` (`khoa.additional.blockguide`, command `/khoatoolsclient blockguide`): one dropdown "Property" (16 modes: spider climbable face, climbable block, glowing, transparent, conductive, suffocating, sturdy face, signal source, receiving power, piston pushable, mob spawn surface, hostile spawn spot (block light 0), blocks mob jumping, walk-through, replaceable, fluid, special movement), Range slider 2-24, "Mark the others red", "See through walls".
- Scans the cube around the player in 3 ms slices per tick, rescans after 2 blocks of movement or 20 ticks; max 12000 faces; draws only faces turned towards the eye as gizmo rects.
- Verified: `gradlew.bat build` OK (javap-checked BlockState/EntityTypes/LightLayer APIs on 26.3). NOT run in game. Yes/no colours are fixed (Setting.color is missing in libs/khoatools-1.13.0.jar).
- Limits: spider climb is approximate (free cell + collision shape plane); hostile spawn spot ignores sky light and mob-specific rules.

## TPS Meter (2026-12-12)
- Card `tpsmeter` (`khoa.additional.tpsmeter`, mixin `TpsTimePacketMixin`, `/khoatoolsclient tpsmeter [now]`): passive. Server sends `ClientboundSetTimePacket` every 20 server ticks (verified in MinecraftServer bytecode: `tickCount % 20 == 0` -> `forceGameTimeSynchronization`). Mixin timestamps the packet on the network thread (first of the two `handleSetTime` runs); TPS = game time delta / real seconds over the window (default 10 s). HUD top left (green >= 19, yellow >= 15, red below), chat print.
- Verified: `gradlew.bat build` OK. NOT run in game (accuracy, HUD position, behaviour on servers that alter the packet unchecked).

## 0.6.0 (2026-12-13): structure detector + Xray
- Seed Cracker now finds structures itself: `moved/seedcracker/scx` holds the structure finders of SeedcrackerX 2.16.0 (MIT, Copyright (c) 2020 KaptainWutax; block patterns for desert temple, jungle temple, igloo, swamp hut, pillager outpost, ocean monument, shipwreck, end city, trial chambers). `StructureDetector` checks each chunk once when it and its 8 neighbours are loaded (5 ms budget per tick, finders built once and moved with `retarget`), and sends hits to `SeedCrackerFeature.addObservation`. Settings: "Detect structures automatically" (default on), "Rescan", "Detector" status. Runs only while the cheat switch is on.
- Limits: the outermost chunk ring of the render distance is not checked; trial chambers are recognised only by their entrance room (the start piece), other rooms do not give the start chunk; end city uses the 1.19+ rule; biome is only checked for the monument.
- Xray (`khoa.additional.xray.XrayFeature`, id `xray`, cheat): block picker, Only exposed, Max depth behind a wall (0-6), Min / Max vein size, radius, limit, transparency, FinderMode. Veins = picked blocks touching (26 neighbours); exposed = a face touches a see-through block after crossing at most N solid layers.
- Verified: `gradlew.bat build` OK (khoaadditionaltools-0.6.0.jar). NOT run in game (Khoa's game was open, memory low). Jar not copied to the mods folder.

## 0.7.0 (2026-12-13): Auto Enchant
- Card `autoenchant` (cheat, `khoa.additional.autoenchant`): first start asks "Click an enchant table", then "Click a grindstone" (UseBlockCallback swallows those two clicks; saved per server + dimension in config section `autoenchant`, key `spots`). Later starts check both blocks are in reach, then "Click on the item you want to enchant": `AutoEnchantSlotClickMixin` (+ creative variant) swallows the slot click so no packet goes out; an already enchanted item shows a ConfirmScreen ("Confirm your item already have enchant, proceed?").
- Picker (`AutoEnchantScreen`, Config > Enchantment picker): only enchantments of tag `in_enchanting_table` (no Mending, Wind Burst...). Mode Ignore / Want (min..max level) / Exclude, stored as `id|min|max|W/X`.
- `BookshelfPlanner`: Monte Carlo (3000 rolls per count 0-15, fixed seeds) with the real `EnchantmentHelper.getEnchantmentCost/selectEnchantment`; config line "Calculated best bookshelves amount:"; the run needs exactly that many bookshelves (`EnchantingTableBlock.isValidBookShelf`).
- Run (tick state machine in `AutoEnchantFeature`): `CameraAim` (curved path, random timing curve, tremor, optional overshoot) -> `MultiPlayerGameMode.useItemOn` -> PICKUP clicks put the item in, QUICK_MOVE puts lapis in -> reads `EnchantmentMenu.enchantClue/levelClue/costs` -> top slot whose shown enchantment is wanted (level in range) first, slot 1 only to reroll -> returns the item -> grindstone (item in, result out, back to the same inventory slot) -> repeat until the rules hold, lapis (<3) / XP / max rerolls (default 200) run out.
- Limits: only the ONE enchantment shown per slot is known (as in the vanilla GUI); the local swing animation is not played; creative inventory screen untested.

## 0.8.0 (2026-12-14): Better Locator Bar
- Card `betterlocator` (`khoa.additional.betterlocator.BetterLocatorFeature`, command `/khoatoolsclient betterlocator`, state saved in config key `enabled`). Mixin `LocatorBarMixin` wraps the dot `blitSprite(RenderPipeline, Identifier, int x5)` inside `LocatorBar.lambda$extractRenderState$1` (javap-checked on 26.3) and draws the skin head (`PlayerFaceExtractor`) for waypoints whose UUID is in the tab list; others keep the dot.
- Name: while Shift is held (setting "Name only while holding Shift", default on) the player whose bar position is closest to the crosshair, within "Aim tolerance" (default 8 deg), gets a small (0.65 scale) name above the head, drawn at the end of the bar render.
- Verified: `gradlew.bat build` OK (khoaadditionaltools-0.8.0.jar); `runClient -Paddontest` 37/37 PASS incl. "LocatorBar loads with the mixin applied" and mixin export shows `beginFrame/drawHead/drawLabel` calls in LocatorBar. NOT verified: how it looks (head size/position, name position/readability) and behaviour with real waypoints (needs a server with 2+ players). Jar not copied to any mods folder.
- 0.8.1 (2026-12-14): the name is now a movable HUD text by default (KhoaAPILibs `KhoaHud` panel `khoaadditionaltools.betterlocator`, object `name`, default x 0.45 y 0.80, "Edit HUD" button in the card). Setting "Name position": HUD text / Above the head (the old bar label; XP number and health cover it). Build OK, addontest 37/37. HUD look NOT seen in game. Jar copied to the Modrinth 26.3 profile; the OneClient copy failed while the game was running.
