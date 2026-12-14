package com.teamlifebind.clientui;

import com.mojang.blaze3d.platform.InputConstants;
import com.teamlifebind.aui.init.Document;
import com.teamlifebind.aui.init.Element;
import com.teamlifebind.aui.layout.Position;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

/** Opens the real creative picker against the isolated loopback server. */
final class CreativeInventoryProbe {
    static final boolean ENABLED = Boolean.getBoolean("teamlifebind.archive.creative.test");
    private int phase, ticks;
    private String initialRange;

    boolean tick(ArchiveInteractionProbe host, Path out, List<String> evidence) throws Exception {
        var mc = Minecraft.getInstance();
        if (++ticks > 260) throw new AssertionError("Creative inventory fixture timed out at step " + phase);
        if (ticks < 13) return false;
        var doc = ArchivePresenter.document();
        var screen = mc.gui.screen() instanceof CreativeModeInventoryScreen picker ? picker : null;
        var player = mc.player;
        switch (phase) {
            case 0 -> {
                mc.gui.setScreen(null);
                host.request("creative-loadout", "gamemode creative $PLAYER", "clear $PLAYER",
                    "item replace entity $PLAYER inventory.0 with minecraft:dirt 16",
                    "item replace entity $PLAYER inventory.1 with minecraft:apple 2",
                    "item replace entity $PLAYER armor.head with minecraft:iron_helmet",
                    "item replace entity $PLAYER weapon.offhand with minecraft:shield");
            }
            case 1 -> {
                if (mc.gameMode.getPlayerMode() != GameType.CREATIVE || !player.getOffhandItem().is(Items.SHIELD)) return false;
                mc.gui.setScreen(new InventoryScreen(player));
            }
            case 2 -> {
                if (!ready(doc, screen)) return false;
                click(doc, category(doc, CreativeModeTabs.getDefaultTab()));
            }
            case 3 -> {
                if (!ready(doc, screen) || screen.isInventoryOpen()) return false;
                check(doc.querySelectorAll("#work-slots .slot").size() == 45, "Catalog must show 45 native picker slots");
                var hotbar = doc.querySelectorAll("#pack-hotbar .slot");
                check(hotbar.size() == 9, "Catalog must show the full hotbar");
                assertHotbarVisible(doc, hotbar);
                check(doc.querySelectorAll("#controls .control.selected").size() == 1, "Exactly one category must be selected");
                initialRange = doc.getElementById("creative-range").getTextContent();
                shot(mc, out, "catalog");
                click(doc, doc.getElementById("creative-next"));
            }
            case 4 -> {
                if (!ready(doc, screen)) return false;
                check(!doc.getElementById("creative-range").getTextContent().equals(initialRange),
                      "Page control did not scroll the native item picker");
                click(doc, doc.getElementById("creative-prev"));
            }
            case 5 -> {
                if (!ready(doc, screen)) return false;
                check(doc.getElementById("creative-range").getTextContent().equals(initialRange), "Previous page did not return");
                var grid = doc.getElementById("work-slots").getBoundingClientRect();
                var mouse = doc.documentToScreenPosition(new Position(grid.left + 16, grid.top + 16));
                ArchivePresenter.scroll(screen, mouse.x, mouse.y, 0, -1);
            }
            case 6 -> {
                if (!ready(doc, screen)) return false;
                check(!doc.getElementById("creative-range").getTextContent().equals(initialRange), "Item grid wheel did not scroll");
                var item = screen.getMenu().getSlot(0).getItem().copy();
                click(doc, doc.getElementById("inventory-slot-0"));
                check(screen.getMenu().getCarried().is(item.getItem()), "Click did not pick the displayed catalog item");
                click(doc, doc.getElementById("inventory-slot-45"));
                check(player.getInventory().getItem(0).is(item.getItem()), "Catalog item did not reach the player's hotbar");
                var inventory = CreativeModeTabs.tabs().stream().filter(tab -> tab.getType() == CreativeModeTab.Type.INVENTORY)
                    .findFirst().orElseThrow();
                click(doc, category(doc, inventory));
            }
            case 7 -> {
                if (!ready(doc, screen) || !screen.isInventoryOpen()) return false;
                check(doc.querySelectorAll("#pack-main .slot").size() == 27, "Player inventory must show 27 storage cells");
                var hotbar = doc.querySelectorAll("#pack-hotbar .slot");
                check(hotbar.size() == 9, "Player inventory must show all nine hotbar cells");
                assertHotbarVisible(doc, hotbar);
                for (int index = 0; index < hotbar.size(); index++) {
                    check(hotbar.get(index).getAttribute("id").equals("inventory-slot-" + (36 + index)), "Hotbar slot order is wrong");
                    check(hotbar.get(index).querySelector(".slot-number").getTextContent().equals(String.valueOf(index + 1)),
                          "Hotbar number is wrong");
                }
                check(doc.querySelectorAll("#creative-gear .slot").size() == 5, "Armor or offhand slot is missing");
                check(doc.querySelectorAll("#creative-discard-slot .slot").size() == 1, "Native destroy slot is missing");
                shot(mc, out, "equipment");
                click(doc, doc.getElementById("inventory-slot-9"));
                check(screen.getMenu().getCarried().is(Items.DIRT) && screen.getMenu().getCarried().getCount() == 16,
                      "Displayed backpack slot did not address its native wrapper");
                click(doc, doc.getElementById("inventory-slot-44"));
                check(player.getInventory().getItem(8).is(Items.DIRT), "Ninth hotbar slot did not receive the stack");
                click(doc, doc.getElementById("inventory-slot-10"));
                click(doc, doc.querySelector("#creative-discard-slot .slot"));
                check(screen.getMenu().getCarried().isEmpty(), "Destroy slot did not clear the carried stack");
                org.lwjgl.sdl.SDLVideo.SDL_RestoreWindow(mc.getWindow().handle());
                mc.getWindow().setWindowed(720, 480);
                mc.resizeGui();
            }
            case 8 -> {
                if (!ready(doc, screen)) return false;
                if (mc.getWindow().getScreenWidth() > 850) return false;
                var hotbar = doc.querySelectorAll("#pack-hotbar .slot");
                check(hotbar.size() == 9 && Math.abs(hotbar.getFirst().getBoundingClientRect().top
                    - hotbar.getLast().getBoundingClientRect().top) < 2, "Compact hotbar wrapped");
                shot(mc, out, "compact");
                assertHotbarVisible(doc, hotbar);
                click(doc, doc.getElementById("creative-close"));
            }
            case 9 -> {
                check(mc.gui.screen() == null, "Creative Close did not return to the world");
                host.request("creative-finish", "gamemode survival $PLAYER");
            }
            default -> {
                if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL) return false;
                evidence.add("PASS CREATIVE_INVENTORY native tabs, picker paging/scrolling, catalog to hotbar, 27+9 player slots, equipment, destroy slot and compact layout");
                return true;
            }
        }
        phase++;
        ticks = 0;
        return false;
    }

    private static boolean ready(Document doc, CreativeModeInventoryScreen screen) {
        return screen != null && AuiPageReadiness.ready(doc) && !AuiScreenTransitions.active()
            && doc.querySelector(".surface").getBoundingClientRect().width > 100;
    }

    private static Element category(Document doc, CreativeModeTab tab) {
        return doc.querySelectorAll("#controls .control").stream()
            .filter(button -> button.querySelector(".control-label").getTextContent().equals(tab.getDisplayName().getString()))
            .findFirst().orElseThrow();
    }

    private static void click(Document doc, Element element) {
        try (var ignored = Document.withContext(doc)) {
            var box = element.getBoundingClientRect();
            var point = doc.documentToScreenPosition(new Position((box.left + box.right) / 2, (box.top + box.bottom) / 2));
            var screen = Minecraft.getInstance().gui.screen();
            var event = new MouseButtonEvent(point.x, point.y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            ArchivePresenter.mouse(screen, event, true, false);
            ArchivePresenter.mouse(screen, event, false, false);
        }
    }

    private static void assertHotbarVisible(Document doc, List<Element> hotbar) {
        var bottom = hotbar.getLast().getBoundingClientRect().bottom;
        var dock = doc.getElementById("creative-hotbar-dock").getBoundingClientRect();
        var content = doc.getElementById("control-scroll").getBoundingClientRect();
        var surface = doc.querySelector(".surface").getBoundingClientRect();
        check(dock.top >= content.bottom - 1 && bottom <= Math.min(dock.bottom, surface.bottom) + 1
            && bottom <= doc.getViewportSize().height() + 1, "Hotbar is clipped by the workspace");
    }

    private static void shot(Minecraft mc, Path out, String label) throws Exception {
        AuiInkSelfTest.readbackFrame(mc.gameRenderer.mainRenderTarget(), out.resolve("creative-" + label + ".png"));
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
