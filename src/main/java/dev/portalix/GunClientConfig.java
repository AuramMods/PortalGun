package dev.portalix;

import net.minecraftforge.common.ForgeConfigSpec;

public final class GunClientConfig {
  private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();
  public static final ForgeConfigSpec.BooleanValue CROSSHAIR = BUILDER.define("gunCrosshair", true);
  public static final ForgeConfigSpec.BooleanValue AMBIENT =
      BUILDER.define("ambientPortalSound", true);
  public static final ForgeConfigSpec SPEC = BUILDER.build();

  private GunClientConfig() {}
}
