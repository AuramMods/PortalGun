# Testing Portalix on Forge 1.20.1

Run `./gradlew clean build` for the placement, orientation and access-rule tests and the reobfuscated production jar. Use a separate world when testing the runtime jar with Optics Portals 0.1.15.

1. Start a Forge 47.4.10 server with both mods and connect two clients. Give the first player a `portalix:portal_gun`. Fire one color at a wall. Both players should see a filled mark in that gun’s color, even with particles set to Minimal. Fire the other color at a second wall. Check that each mark becomes a colored, moving rim with a clear view through its center. Repeat with the secondary color first and a different gun variant. Both clients should see the linked views. Put different brightly colored blocks beyond each exit and move sideways to check the perspective.
2. Walk through each end and fire again to move one opening. Repeat with a floor and a ceiling. Check direction, speed and whether each passage moves the player exactly once. Shoot an arrow and roll a minecart through an opening.
3. Have the second player create a separate pair. Save and reopen the world, reconnect, and use R to clear the first gun. Check the second pair and an ordinary Optics portal independently. Breaking a supporting surface should invalidate that opening.
4. Test F with a carryable entity, release with right click and throw with left click. Check a block interaction and a melee hit through the linked pair. Upgrade a gun and verify the upgraded item still controls its pair.

For scripted clients, `./gradlew reobfQaJar` builds a separate QA jar with the `qa` classifier. Install it only in disposable test clients alongside the production mods. Write one command to `portalix-qa.input` in the client game directory. The probe processes it on the client thread and writes `portalix-qa.status`. Commands include `primary`, `secondary`, `grab`, `reset`, `forward true`, `forward false`, `status` and `capture <label>`. Captures go to `portalix-qa-<label>.png`.
