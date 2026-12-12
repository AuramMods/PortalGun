[Portalix](README.en.md) · [Русский](../tests/README.md) · English

# Testing Portalix

## What to run

Run these commands from the repository root. Use JDK 25 for Gradle. Install JDK 21 as well if you are building or testing Minecraft 1.21.11. The matrix runner requires Python 3. Client scenes and benchmarks need a graphical session with support for the selected API (OpenGL or Vulkan).

| To check | Run |
| --- | --- |
| Mod logic without starting the game | `./gradlew :test` runs the common and client JUnit tests on both loaders. |
| Gameplay in a server world | `./gradlew :testServer` runs server GameTests on Fabric and NeoForge. |
| Camera, rendering, audio, or game input | `./gradlew :testClient` starts Minecraft and runs the scenes for the selected profile. |
| The mod on one loader | `./gradlew :testProfile` runs JUnit and GameTests for that loader, followed by the client scenes for the selected profile. |
| Launch setup and report validation | `./gradlew :testInfrastructure` runs the Gradle test infrastructure checks. |
| The contents of the release JARs | `./gradlew build` builds both loaders for all versions and runs the checks, including JUnit. To target one version, run `./gradlew build -PmcVersion=26.3`. |

Individual test tasks and the matrix both default to Minecraft 26.3. To use 1.21.11, 26.1.2, or 26.2, set `-PmcVersion` in Gradle or `--mc-version` in the matrix runner.

### Run a single check

Use Gradle's `--tests` filter on a loader's JUnit task. For client logic, use `:fabric:clientTest` or `:neoforge:clientTest`.

```sh
./gradlew :fabric:test --tests '*PortalRaycastTest'
```

Use `-PserverTest` to select a GameTest group. This example checks carrying objects on NeoForge for Minecraft 1.21.11. Use the same filter with `:testServer` to run the group on both loaders.

```sh
./gradlew :neoforge:testServer -PmcVersion=1.21.11 -PserverTest=carry
```

Use `-PclientTest` to select a client scene. Here, `portal_views` checks the view through a portal with Sodium and active Iris shaders. Without a `-PtestProfile` argument, Gradle uses `fabric-native-opengl`.

```sh
./gradlew :testClient -PtestProfile=fabric-sodium-iris-opengl -PclientTest=portal_views
```

## Test the release JARs

For a single scene, add `-PtestPackaged=true` to the Gradle command. To run the standard scenes on all supported profiles and Minecraft versions, use the matrix runner.

```sh
python3 tests/test_matrix.py --all-versions --packaged
```

For each Minecraft version, the matrix also runs JUnit and GameTests with the first profile of each loader. Once that profile passes, the remaining profiles for that loader run client scenes only.

With `--packaged`, the game loads the built Portalix JAR. On Fabric for Minecraft 1.21.11, both Portalix and the test mod run in the production Intermediary namespace.

### Graphics profiles

A profile picks a loader, graphics mods, and an API. For example, `neoforge-sodium-vulkan` runs NeoForge with Sodium on Vulkan. The `native` profiles use Minecraft's own renderer.

| Minecraft | OpenGL on Fabric and NeoForge | Vulkan on Fabric and NeoForge |
| --- | --- | --- |
| 1.21.11 and 26.1.2 | Minecraft, Sodium, Sodium + Iris | - |
| 26.2 | Minecraft, Sodium, Sodium + Iris | Minecraft, Sodium |
| 26.3 | Minecraft, Sodium, Sodium + Iris | Minecraft, Sodium, Sodium + Iris |

Iris profiles use Complementary Unbound at the HIGH preset. The shader pack is r5.8.1 on 1.21.11 and 26.1.2, and r5.9.3 on 26.2 and 26.3.

Run `./gradlew :listTestProfiles -PmcVersion=26.3` to see the profiles for that version. To see which profiles the standard matrix runs, use `python3 tests/test_matrix.py --all-versions --list`. Use `--profiles` to run specific profiles. For Iris on Vulkan on Minecraft 26.2, `--compatibility` checks that Gradle marks the profile as `unsupported` before the game starts.

### Transparency in Minecraft 26.3

Use `--transparency` to select classic transparency (`classic`) or order-independent transparency (`oit`). In Gradle, use `-PtestTransparency`. Iris profiles are available in `classic` mode. The active mode is recorded in `results.json`.

```sh
python3 tests/test_matrix.py --mc-version=26.3 --packaged --profiles fabric-native-opengl --client-test portal_views --transparency classic
python3 tests/test_matrix.py --mc-version=26.3 --packaged --profiles fabric-native-opengl --client-test portal_views --transparency oit
```

To check the portal marker and closing wave, use `--client-test world_updates` in the OIT command. The scene checks that the marker is visible through an opaque wall while the player holds the gun and that a nearer portal covers it. It compares pixels before and after drawing the wave and checks that the wave refracts a translucent layer behind it while preserving a layer in front.

### AsyncParticles

Run both optional scenes on OpenGL to check compatibility. The runner loads AsyncParticles for these scenes and writes a separate report for each.

```sh
python3 tests/test_matrix.py --all-versions --packaged --profiles fabric-native-opengl --client-test async_particles_gpu
python3 tests/test_matrix.py --all-versions --packaged --profiles fabric-native-opengl --client-test async_particles_cpu
```

## Find and read the reports

| Check | Report |
| --- | --- |
| JUnit | `<loader>/build/<version>/reports/tests/test/index.html` and `reports/tests/clientTest/index.html` under the same build directory |
| Server GameTests | `<loader>/build/<version>/reports/gametest/results.xml`. The server log is at `run/gametest/logs/latest.log` under the same build directory. |
| Client scenes | A subdirectory for the profile under `tests/build/<version>/reports/regression/`. The path includes the scene name for a single scene, starts with `packaged/` for a JAR run, and puts an explicit `classic/` or `oit/` selection before the profile. |
| Matrix | `matrix.json` next to the profile directories. Each profile directory contains `gradle.log` and `gradle-error.log`. |

For example, the Fabric report for `portal_views` with a release JAR and OIT is in `tests/build/26.3/reports/regression/packaged/portal_views/oit/fabric-native-opengl/`.

- If a scene fails, `results.json` contains the exception and failure context. A status of `incomplete` means a check was skipped. Both `results.json` and `TEST-regression.xml` give the reason. In either case, the command exits with an error.
- If the client exits before it writes a result, start with `launch-diagnostics.json` and `game.log` if present. For matrix runs, also check the Gradle output in the profile directory.
- Screenshots and data from visual checks are in `evidence/<scene>/`. Minecraft sets the window size, and `results.json` records the actual framebuffer resolution. To review the scene as it ran, rerun it with `-PtestDiagnostics=full` in Gradle or `--diagnostics full` in the matrix, then open `evidence/<scene>/timeline.html`.

If the Minecraft 26.2 client hangs under Xwayland, use this command from a Wayland session to run it with the native Wayland window backend.

```sh
JDK_JAVA_OPTIONS='-DMC_DEBUG_ENABLED=true -DMC_DEBUG_PREFER_WAYLAND=true' python3 tests/test_matrix.py --mc-version=26.2 --packaged
```

## In-game scenarios

Select a server group with `-PserverTest`.

| Group | What it checks |
| --- | --- |
| `placement` | Portal placement on different surfaces, firing, loss of support, and reset. |
| `traversal` | Entity movement, passengers, leashes, and save/load behavior. |
| `player_traversal` | Player movement through wall, floor, and ceiling portals. |
| `projectiles` | Snowballs, arrows, and tridents traveling through portals and hitting their targets. |
| `combat` | Attacks and shield defense through a portal. |
| `carry` | Picking up objects, carrying them through portals, dropping them, and throwing them. |
| `chunks` | Delivery of remote chunks and sounds, then unloading and reloading. |
| `content` | Recipes, gun variants, and mineshaft loot. |

Client scenes run in a separate Minecraft instance. They can send game input, wait for world updates, or check pixels from a rendered frame. Use a scene name from the table with `-PclientTest` or `--client-test`.

| Scene | What it checks |
| --- | --- |
| `camera` | First- and third-person views during traversal through wall and floor portals. |
| `portal_views` | Image orientation, parallax, and translucent materials seen through a portal. |
| `gun` | Equipping gun variants, both fire modes, effects, and portal reset. |
| `player_traversal` | Walking, jumping, and falling through portals. |
| `carry` | Picking up an item or entity, moving with it, releasing it, and throwing it. |
| `combat` | Attacks and defense through a portal. |
| `entity_traversal` | Items, creatures, and projectiles traveling through portals. |
| `vehicles` | Vehicles and passengers. |
| `world_updates` | Changes to blocks, lighting, and entities on the other side of a portal. |
| `audio` | Positional audio, pausing, portal closure, and stopping playback. |
| `resources` | Reloading resources and displaying block changes after the reload. |
| `lifecycle` | Leaving and rejoining the world. |

## Where to add a test

- **JUnit.** Common logic tests live under [`common/src/test`](../common/src/test), client logic tests under [`common/src/clientTest`](../common/src/clientTest), and JVM compatibility checks under [`common/src/compatTest`](../common/src/compatTest). For a ray geometry case, start with `PortalRaycastTest`. It lets you set portal and obstacle positions without loading a world.
- **GameTest.** Find the group in [`ServerRegressionSuite`](../tests/src/main/dev/portalix/test/ServerRegressionSuite.java) and add the check to its scenario. For a new group, add a JSON file under `test_instance` with the same ID, as in [`carry.json`](../tests/src/main/resources/data/portalix_regression/test_instance/carry.json). Both loaders register test functions from the group list.
- **Client.** For a check that depends on rendering, audio, or input, start with the closest existing [scene](../tests/src/client/dev/portalix/test/client). Register new scenes in [`ClientSystemScenes`](../tests/src/client/dev/portalix/test/client/ClientSystemScenes.java) and in the [scene catalog](../tests/src/client/resources/portalix-regression-scenes.json). For a visual check, set up the world, wait for the relevant frame, and check the part of the capture where the effect should appear.

Version-specific tests live under [`versions/`](../versions) alongside the other code for that Minecraft version.

## Benchmark frame times

`benchmarkClient` measures frame times during firing, the first and repeat trips to a remote area, and a return trip through the same portal pair. The task records measurements without applying an FPS threshold.

```sh
./gradlew :benchmarkClient -PtestProfile=fabric-native-opengl -PbenchmarkRenderDistance=32
```

The default render distance is 16 chunks. Measurements are in `tests/build/<version>/reports/benchmarks/performance/<profile>/evidence/performance/performance.json`. The file contains the median (`p50Ms`), the 95th and 99th percentiles (`p95Ms`, `p99Ms`), and frame counts above 50 and 100 ms. Compare runs with the same profile, render distance, and framebuffer resolution.
