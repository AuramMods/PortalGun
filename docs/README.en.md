<p align="center">
  <a href="../README.md">Русский</a> · <strong>English ✓</strong>
</p>

<p align="center">
  <img src="media/Portalix-banner.webp" width="640" alt="Portalix">
</p>

<p align="center">
  A mod that adds a portal gun to Minecraft, like the one in <a href="https://store.steampowered.com/app/620/Portal_2/">Portal®</a>.
</p>
<p align="center">
  Right now this mod has the best portal system in Minecraft, from the view you get through a portal to the physics of moving through it and how seamless that feels.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.21.11%20%2F%2026.1.2%20%2F%2026.2%20%2F%2026.3-0aa8e8?style=flat-square" alt="Minecraft 1.21.11 / 26.1.2 / 26.2 / 26.3">
  <img src="https://img.shields.io/badge/Fabric%20%2B%20NeoForge-ff6a00?style=flat-square" alt="Fabric + NeoForge">
  <img src="https://img.shields.io/badge/Status-Release-34C924?style=flat-square" alt="Release">
</p>

<p align="center">
  <a href="#installation">Installation</a> · <a href="#controls">Controls</a> · <a href="#building">Building</a> · <a href="TESTING.en.md">Tests</a> · <a href="#plans">Plans</a>
</p>

<p align="center">
  <img src="media/portals.webp" width="640" alt="First-person view of a player opening two portals and walking through them">
</p>

---

> [!WARNING]
>
> FPS drops and/or freezes are likely on lower-end computers, especially in the following situations:
>
> - Using Iris shaders, especially when going through portals
> - Having many active portals in view

**Why does this happen?** Every frame, Minecraft renders the main view, and Portalix renders a separate view through each visible portal. The perspective changes as you move or turn. Seeing another portal through the first adds another scene to render. With shaders enabled, Iris processes each of these scenes.

For each portal view, Portalix prepares chunks around the exit for rendering. A larger view distance can mean more chunks to prepare, and this work can span several frames. To reduce the load, lower the portal view distance or the recursive rendering depth in [Portalix settings](#settings).

## Compatibility

Portalix already supports the most popular optimization mods, but because it modifies many of Minecraft's subsystems, I can't guarantee compatibility with every optimization mod. If you encounter a bug or an incompatibility with another mod, open an issue in the Portalix GitHub repository.

For now, I strongly advise against using mods that render distant chunks with Level of Detail (LoD) techniques. If you need those mods, play without portal gun mods.

## Installation

Choose the JAR for your Minecraft version and mod loader. [Portalix releases](https://github.com/Yan4ik000/Portalix/releases)

| Minecraft | Fabric Loader | Fabric API (minimum) | NeoForge |
| --- | --- | --- | --- |
| 1.21.11 | 0.19.5+ | 0.141.1+1.21.11 | 21.11.48+ |
| 26.1.2 | 0.19.5+ | 0.153.0+26.1.2 | 26.1.2.129+ |
| 26.2 | 0.19.5+ | 0.156.0+26.2 | 26.2.0.93+ |
| 26.3 | 0.20.1+ | 0.163.0+26.3 | 26.3.0.115+ |

Put the JAR in `mods` on both the client and server. On Fabric, add Fabric API too. The Portalix version must match on the client and server.

## Controls

| Key | Action |
| --- | --- |
| Left mouse button | Create the first portal / throw object |
| Right mouse button | Create the second portal / release object |
| F | Pick up / release object |
| R | Reset portals |

## Settings

On Fabric, open Mods → Portalix → Configure through [Mod Menu](https://modrinth.com/mod/modmenu). On NeoForge, use the built-in mod list. You can turn off the Portalix crosshair and ambient portal sound, and set separate view distances for your own portals and other players' portals. Your own portals support a radius of 4 to 32 chunks, and other players' portals support 2 to 16. Both default to 8 chunks. The effective distance is capped by Minecraft's render distance, taking server settings into account. The menu shows the current limit for both sliders. You can also set the recursive rendering depth, which controls how many layers of active portals you can see through a portal. It ranges from 0 to 3 and defaults to 1.

By default, every player may use the gun. Operators and the server console can change the policy and allowlist.

| Command | Action |
| --- | --- |
| `/portalix access mode restricted` | Allow operators and allowlisted players to use the gun |
| `/portalix access mode all` | Allow all players to use the gun |
| `/portalix access add <player>` | Add a player to the allowlist |
| `/portalix access remove <name or UUID>` | Remove a player from the allowlist |
| `/portalix access list` | Show the allowlist |

Rules are stored in `portalix-access.json` in the world folder. Every player can pass through open portals.

## Media

| Grabbing and throwing objects | Riding through a portal |
| --- | --- |
| <img src="media/carry.webp" width="384" alt="A player picks up a creeper with the portal gun and launches it into the air"> | <img src="media/rails.webp" width="384" alt="A minecart ride through portals seen from the rider's perspective and from above"> |

<h3 align="center">Well, have fun)</h3>

<p align="center">
  The portal gun is useful in many different scenarios, so use your imagination and do whatever you want.
</p>

<p align="center">
  <img src="media/have-fun.webp" width="640" alt="A day and night cycle at a portal in the desert">
</p>

## Building

Run Gradle with JDK 25. Minecraft 1.21.11 also requires JDK 21. Use `gradlew.bat` on Windows.

Run `./gradlew build` to build and check the mod for all supported Minecraft versions on Fabric and NeoForge. Use `-PmcVersion` to build a single version.

```sh
./gradlew build
./gradlew build -PmcVersion=26.3
./gradlew build -PmcVersion=26.2
./gradlew build -PmcVersion=26.1.2
./gradlew build -PmcVersion=1.21.11
```

JARs go to `common/build/libs/`. Use `:fabric:build` or `:neoforge:build` to build for one loader. These tasks and `clean` target one Minecraft version, defaulting to 26.3. Pass `-PmcVersion=26.2` or another version number to change it.

## Plans

- Simplify the code to make updates and ports to other Minecraft versions easier
- Improve compatibility with other mods
- Port the mod to other Minecraft versions

## License

The project's original code is licensed under [PolyForm Perimeter 1.0.1](../LICENSE.md).
