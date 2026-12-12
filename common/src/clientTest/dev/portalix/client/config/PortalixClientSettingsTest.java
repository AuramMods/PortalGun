package dev.portalix.client.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PortalixClientSettingsTest {
  @Test
  void ownAndOtherRadiiHaveIndependentRanges(@TempDir Path directory) throws IOException {
    var file = directory.resolve("portalix-client.json");
    Files.writeString(file, """
        {"ownPortalRenderDistance":64,"otherPortalRenderDistance":64}
        """);
    PortalixClientSettings.load(directory);
    assertEquals(32, PortalixClientSettings.get().ownPortalRenderDistance());
    assertEquals(16, PortalixClientSettings.get().otherPortalRenderDistance());
    assertTrue(PortalixClientSettings.save(new PortalixClientSettings(true, 1, 1, 0, true)));
    PortalixClientSettings.load(directory);
    assertEquals(4, PortalixClientSettings.get().ownPortalRenderDistance());
    assertEquals(2, PortalixClientSettings.get().otherPortalRenderDistance());
    Files.delete(file);
    PortalixClientSettings.load(directory);
    assertEquals(8, PortalixClientSettings.get().ownPortalRenderDistance());
    assertEquals(8, PortalixClientSettings.get().otherPortalRenderDistance());
  }

  @Test
  void legacySettingsGetOneNestedLayerAndEditsSurviveReload(@TempDir Path directory) throws IOException {
    var file = directory.resolve("portalix-client.json");
    Files.writeString(file, """
        {"showPortalCrosshair":false,"ownPortalRenderDistance":12,"otherPortalRenderDistance":4,"portalAmbientSound":false}
        """);
    PortalixClientSettings.load(directory);
    assertEquals(new PortalixClientSettings(false, 12, 4, 1, false), PortalixClientSettings.get());
    for (int depth : new int[] {0, 1, 2, 3}) {
      var updated = new PortalixClientSettings(false, 12, 4, depth, false);
      assertTrue(PortalixClientSettings.save(updated));
      PortalixClientSettings.load(directory);
      assertEquals(updated, PortalixClientSettings.get());
    }
    for (int value : new int[] {-1, 4, 5, Integer.MAX_VALUE}) {
      Files.writeString(file, "{\"portalRecursionDepth\":" + value + "}");
      PortalixClientSettings.load(directory);
      assertEquals(Math.clamp(value, 0, 3), PortalixClientSettings.get().portalRecursionDepth());
    }
    Files.delete(file);
    PortalixClientSettings.load(directory);
    assertEquals(1, PortalixClientSettings.get().portalRecursionDepth());
  }
}
