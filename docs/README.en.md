# Portalix for Forge 1.20.1

Portalix adds eight portal gun variants, crafting components and a carry beam. Linked views use Optics Portals.

Install the Portalix release jar and Optics Portals 0.1.15 on the client and server. This branch targets Minecraft 1.20.1, Forge 47.4.10 and Java 17. The previous Fabric and NeoForge versions are on the [26.3 branch](https://github.com/AuramMods/PortalGun/tree/26.3). [Portalix releases](https://github.com/AuramMods/PortalGun/releases) · [Optics Portals releases](https://github.com/AuramMods/Optics/releases)

| Control | Action |
| --- | --- |
| Left click | Fire the primary portal, or throw a held object |
| Right click | Fire the secondary portal, or release a held object |
| F | Grab or release an object |
| R | Clear this gun's portals |

Aim at a supported wall, floor or ceiling. The first shot marks the opening. Place the other color in the same dimension to link the pair. Firing a color again moves that end. Each gun keeps its own pair, including when upgraded in a crafting grid. Immersing the muzzle clears the portals and the gun takes ten seconds to dry.

Operators can run `/portalix access mode restricted` to limit gun use to operators and allowlisted players. Use `/portalix access add <player>`, `remove <name or UUID>` and `list` to manage the list. `/portalix access mode all` restores the default. Rules are saved to the world's `portalix-access.json`. Players can pass through an open portal independently of gun access.

The client settings in `config/portalix-client.toml` control the gun crosshair and ambient portal sound.

## Build

With a Java 17 JDK, run `./gradlew clean build` from the repository root. ForgeGradle downloads and remaps the pinned release of Optics for development. The reobfuscated production jar is in `build/libs/`. Install Optics as a separate mod. [Test instructions](TESTING.en.md)

Original Portalix code by Yan4ik000 is licensed under [PolyForm Perimeter 1.0.1](../LICENSE.md).
