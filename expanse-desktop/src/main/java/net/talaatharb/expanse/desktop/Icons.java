package net.talaatharb.expanse.desktop;

import java.util.Map;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Control;
import javafx.scene.control.Labeled;
import javafx.scene.control.Tooltip;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Material Design icons for toolbar buttons, menu items and tabs. Controls are matched by their (stable) text so the
 * panes stay free of icon code; text that is not listed simply keeps no icon.
 */
final class Icons {
    private static final Map<String, String> BY_TEXT = Map.ofEntries(
            // File / Edit / Design / Help menus
            Map.entry("New project...", "mdi2f-file-plus"),
            Map.entry("New from sample...", "mdi2f-file-document-multiple"),
            Map.entry("Open file...", "mdi2f-folder-open"),
            Map.entry("Open from server...", "mdi2c-cloud-download"),
            Map.entry("Save", "mdi2c-content-save"),
            Map.entry("Save as...", "mdi2c-content-save-edit"),
            Map.entry("Import SPICE netlist...", "mdi2f-file-import"),
            Map.entry("Export SPICE netlist...", "mdi2f-file-export"),
            Map.entry("Import KiCad board layout...", "mdi2f-file-import"),
            Map.entry("Export fabrication files...", "mdi2p-package-variant-closed"),
            Map.entry("Export board as", "mdi2f-file-cad"),
            Map.entry("Export schematic image...", "mdi2f-file-image"),
            Map.entry("Export chart image...", "mdi2c-chart-line"),
            Map.entry("Print PCB artwork...", "mdi2p-printer"),
            Map.entry("Export 3D model...", "mdi2c-cube-scan"),
            Map.entry("Export 3D render...", "mdi2c-camera"),
            Map.entry("Reload from server", "mdi2r-reload"),
            Map.entry("Close project", "mdi2c-close-box-outline"),
            Map.entry("Settings...", "mdi2c-cog"),
            Map.entry("Exit", "mdi2e-exit-to-app"),
            Map.entry("Cut", "mdi2c-content-cut"),
            Map.entry("Copy", "mdi2c-content-copy"),
            Map.entry("Paste", "mdi2c-content-paste"),
            Map.entry("Duplicate", "mdi2c-content-duplicate"),
            Map.entry("Select all", "mdi2s-select-all"),
            Map.entry("Rename project...", "mdi2p-pencil"),
            Map.entry("Validate", "mdi2c-check-decagram"),
            Map.entry("Run simulation", "mdi2c-chart-bell-curve"),
            Map.entry("Run live simulation", "mdi2p-play-circle"),
            Map.entry("Sync board from schematic", "mdi2s-sync"),
            Map.entry("Part editor...", "mdi2p-puzzle-outline"),
            Map.entry("About and MCP setup", "mdi2i-information-outline"),
            // Schematic
            Map.entry("Select", "mdi2c-cursor-default-outline"),
            Map.entry("Place", "mdi2p-plus-box"),
            Map.entry("Wire", "mdi2v-vector-polyline"),
            Map.entry("Label", "mdi2l-label-outline"),
            Map.entry("Rotate", "mdi2r-rotate-right"),
            Map.entry("Delete", "mdi2d-delete"),
            Map.entry("Fit", "mdi2f-fit-to-screen"),
            Map.entry("Check (ERC)", "mdi2c-check-decagram"),
            Map.entry("Image...", "mdi2f-file-image"),
            Map.entry("Step", "mdi2s-step-forward"),
            // Simulation
            Map.entry("Save chart image...", "mdi2f-file-image"),
            // PCB
            Map.entry("Sync from schematic", "mdi2s-sync"),
            Map.entry("Autoroute", "mdi2t-transit-connection-variant"),
            Map.entry("Route all airwires", "mdi2r-ray-start-arrow"),
            Map.entry("Board...", "mdi2v-vector-square"),
            Map.entry("Route", "mdi2v-vector-polyline"),
            Map.entry("Via", "mdi2c-circle-slice-8"),
            Map.entry("Zone", "mdi2s-shape-polygon-plus"),
            Map.entry("Text", "mdi2f-format-text"),
            Map.entry("Pour board", "mdi2f-format-color-fill"),
            Map.entry("Flip layer", "mdi2s-swap-vertical"),
            Map.entry("Move net to layer", "mdi2l-layers-triple"),
            Map.entry("Delete trace", "mdi2e-eraser"),
            Map.entry("Delete all traces", "mdi2d-delete-sweep"),
            Map.entry("Rotate part", "mdi2r-rotate-right"),
            Map.entry("Print artwork...", "mdi2p-printer"),
            // 3D
            Map.entry("Refresh", "mdi2r-refresh"),
            Map.entry("Reset view", "mdi2h-home-outline"),
            Map.entry("Top view", "mdi2a-arrow-collapse-down"),
            Map.entry("Import model...", "mdi2i-import"),
            Map.entry("Clear model", "mdi2c-close-circle-outline"),
            Map.entry("Export model...", "mdi2c-cube-scan"),
            Map.entry("Save render...", "mdi2c-camera"));

    private static final Map<String, String> TABS = Map.of(
            "Schematic", "mdi2s-sine-wave",
            "Simulation", "mdi2c-chart-line",
            "PCB", "mdi2c-chip",
            "3D", "mdi2c-cube-outline");

    private Icons() {
    }

    static FontIcon icon(String code) {
        var icon = new FontIcon(code);
        icon.getStyleClass().add("expanse-icon");
        return icon;
    }

    /**
     * Adds icons to every listed button, toggle button and check box text below {@code root} and gives controls
     * screen-reader text: tooltips become the accessible help, and symbol-only or symbol-prefixed labels
     * ("\u2715", "\u25b6 Run live") get a spoken name.
     */
    static void decorate(Parent root) {
        decorateNode(root);
    }

    private static void decorateNode(Node node) {
        if (node instanceof ButtonBase button && button.getGraphic() == null) {
            String code = BY_TEXT.get(String.valueOf(button.getText()));
            if (code != null) {
                button.setGraphic(icon(code));
            }
        }
        if (node instanceof Control control) {
            describe(control);
        }
        if (node instanceof Parent parent) {
            parent.getChildrenUnmodifiable().forEach(Icons::decorateNode);
        }
    }

    static void describe(Control control) {
        Tooltip tooltip = control.getTooltip();
        if (tooltip != null && control.getAccessibleHelp() == null) {
            control.setAccessibleHelp(tooltip.getText());
        }
        if (control instanceof Labeled labeled && control.getAccessibleText() == null) {
            String text = labeled.getText() == null ? "" : labeled.getText().strip();
            String spoken = spokenText(text);
            if (spoken.isEmpty() && tooltip != null) {
                control.setAccessibleText(tooltip.getText());
            } else if (!spoken.equals(text)) {
                control.setAccessibleText(spoken);
            }
        }
    }

    /** The label without leading pictographs such as "\u25b6". */
    static String spokenText(String text) {
        int start = 0;
        while (start < text.length() && !Character.isLetterOrDigit(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        return text.substring(start).strip();
    }

    static void decorate(MenuBar bar) {
        bar.getMenus().forEach(Icons::decorate);
    }

    private static void decorate(MenuItem item) {
        String code = BY_TEXT.get(String.valueOf(item.getText()));
        if (code != null && item.getGraphic() == null) {
            item.setGraphic(icon(code));
        }
        if (item instanceof Menu menu) {
            menu.getItems().forEach(Icons::decorate);
        }
    }

    static void decorate(Tab tab) {
        String code = TABS.get(String.valueOf(tab.getText()));
        if (code != null) {
            tab.setGraphic(icon(code));
        }
    }
}
