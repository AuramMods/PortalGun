package dev.portalix.client.config;

import static dev.portalix.portal.PortalViewLimits.MAX_OTHER_RADIUS;
import static dev.portalix.portal.PortalViewLimits.MAX_OWN_RADIUS;
import static dev.portalix.portal.PortalViewLimits.MAX_RECURSION_DEPTH;
import static dev.portalix.portal.PortalViewLimits.MIN_OTHER_RADIUS;
import static dev.portalix.portal.PortalViewLimits.MIN_OWN_RADIUS;

import dev.portalix.client.PortalixClient;
import dev.portalix.client.compat.minecraft.GuiAccess;
import dev.portalix.portal.PortalViewLimits;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.CommonColors;

public final class PortalixSettingsScreen extends Screen {
  private final Screen parent;
  private HeaderAndFooterLayout layout;
  private MultiLineTextWidget previewLimitLabel;
  private int previewLimit;
  private boolean showCrosshair;
  private int ownDistance;
  private int otherDistance;
  private int recursionDepth;
  private boolean ambientSound;

  public PortalixSettingsScreen(Screen parent) {
    super(Component.translatable("options.portalix.title"));
    this.parent = parent;
    var settings = PortalixClientSettings.get();
    showCrosshair = settings.showPortalCrosshair();
    ownDistance = settings.ownPortalRenderDistance();
    otherDistance = settings.otherPortalRenderDistance();
    recursionDepth = settings.portalRecursionDepth();
    ambientSound = settings.portalAmbientSound();
  }

  @Override
  protected void init() {
    layout = new HeaderAndFooterLayout(this);
    layout.addTitleHeader(title, font);
    int controlWidth = Math.min(310, width - 24);
    var options = layout.addToContents(LinearLayout.vertical().spacing(4));
    options.defaultCellSetting().alignHorizontallyCenter();
    options.addChild(CycleButton.onOffBuilder(showCrosshair).create(
        0, 0, controlWidth, 20, Component.translatable("options.portalix.crosshair"),
        (button, enabled) -> showCrosshair = enabled));
    options.addChild(new IntegerSlider(controlWidth, "options.portalix.own_portal_distance", ownDistance,
        MIN_OWN_RADIUS, MAX_OWN_RADIUS, distance -> ownDistance = distance));
    options.addChild(new IntegerSlider(controlWidth, "options.portalix.other_portal_distance", otherDistance,
        MIN_OTHER_RADIUS, MAX_OTHER_RADIUS, distance -> otherDistance = distance));
    previewLimit = previewLimit();
    previewLimitLabel = options.addChild(new MultiLineTextWidget(previewLimitMessage(previewLimit), font)
        .setMaxWidth(controlWidth).setCentered(true));
    options.addChild(new IntegerSlider(controlWidth, "options.portalix.recursion_depth", recursionDepth,
        0, MAX_RECURSION_DEPTH, depth -> recursionDepth = depth));
    options.addChild(CycleButton.onOffBuilder(ambientSound).create(
        0, 0, controlWidth, 20, Component.translatable("options.portalix.portal_ambient_sound"),
        (button, enabled) -> ambientSound = enabled));
    layout.addToFooter(Button.builder(CommonComponents.GUI_DONE, button -> save()).width(200).build());
    layout.visitWidgets(this::addRenderableWidget);
    repositionElements();
  }

  @Override
  public void tick() {
    int currentLimit = previewLimit();
    if (currentLimit == previewLimit) return;
    previewLimit = currentLimit;
    previewLimitLabel.setMessage(previewLimitMessage(currentLimit));
    repositionElements();
  }

  private int previewLimit() {
    return PortalViewLimits.preview(minecraft.options.getEffectiveRenderDistance(), MAX_OWN_RADIUS);
  }

  private static Component previewLimitMessage(int limit) {
    return Component.translatable("options.portalix.preview_limit", limit, Math.min(limit, MAX_OTHER_RADIUS))
        .withColor(CommonColors.LIGHT_GRAY);
  }

  @Override
  protected void repositionElements() {
    layout.arrangeElements();
  }

  @Override
  public void onClose() {
    GuiAccess.setScreen(minecraft, parent);
  }

  private void save() {
    var settings = new PortalixClientSettings(showCrosshair, ownDistance, otherDistance, recursionDepth, ambientSound);
    if (!PortalixClientSettings.save(settings)) {
      GuiAccess.setScreen(minecraft, new AlertScreen(() -> GuiAccess.setScreen(minecraft, this),
          title, Component.translatable("options.portalix.save_error"), CommonComponents.GUI_BACK, false));
      return;
    }
    if (!ambientSound) PortalixClient.portals().stopAmbient();
    onClose();
  }

  private static final class IntegerSlider extends AbstractSliderButton {
    private final int min;
    private final int range;
    private final Component label;
    private final IntConsumer change;

    IntegerSlider(int width, String label, int current, int min, int max, IntConsumer change) {
      super(0, 0, width, DEFAULT_HEIGHT, CommonComponents.EMPTY, (double) (current - min) / (max - min));
      this.min = min;
      this.range = max - min;
      this.label = Component.translatable(label);
      this.change = change;
      updateMessage();
    }

    private int intValue() {
      return min + (int) Math.round(value * range);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
      if (canChangeValue && (event.isLeft() || event.isRight())) {
        int next = intValue() + (event.isLeft() ? -1 : 1);
        setValue((double) (next - min) / range);
        return true;
      }
      return super.keyPressed(event);
    }

    @Override
    protected void updateMessage() {
      setMessage(CommonComponents.optionNameValue(label, Component.literal(Integer.toString(intValue()))));
    }

    @Override
    protected void applyValue() {
      change.accept(intValue());
    }
  }
}
