package net.talaatharb.expanse.desktop;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.geometry.VPos;
import javafx.scene.AccessibleRole;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import net.talaatharb.expanse.dto.ApiModels.PadSpec;
import net.talaatharb.expanse.dto.ApiModels.PinSpec;

/**
 * Graphical footprint editor: shows the pads from the part editor's Pads text with the courtyard, and lets the user
 * drag pads on a 0.635 mm grid, add a pad for the next pin without one, and delete pads. Edits are written back to the
 * Pads text, which stays the single source of truth.
 */
final class FootprintEditorPane extends BorderPane {
    private static final double SCALE = 12;
    private static final double GRID = Symbols.GRID / 4;

    private final TextArea padsText;
    private final Supplier<List<PinSpec>> pinSource;
    private final Supplier<double[]> courtyard;
    private final Canvas canvas = new Canvas(620, 360);
    private final Label status = new Label();
    private List<PadSpec> pads = List.of();
    private int selected = -1;
    private double[] start;
    private double[] current;

    FootprintEditorPane(TextArea padsText, Supplier<List<PinSpec>> pinSource, Supplier<double[]> courtyard) {
        this.padsText = padsText;
        this.pinSource = pinSource;
        this.courtyard = courtyard;
        var add = new Button("Add pad");
        add.setTooltip(new Tooltip("Add a through-hole pad for the next pin that has none"));
        add.setOnAction(e -> addPad());
        var delete = new Button("Delete pad");
        delete.setOnAction(e -> deleteSelected());
        var bar = new HBox(6, add, delete, new Label("Drag pads to move them; exact values stay editable in the "
                + "Pads text on the Definition tab."));
        bar.setPadding(new Insets(0, 0, 6, 0));
        setTop(bar);
        setCenter(canvas);
        status.setWrapText(true);
        setBottom(status);
        canvas.setId("footprint-canvas");
        canvas.setFocusTraversable(true);
        canvas.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        canvas.setAccessibleRoleDescription("footprint editor");
        canvas.setAccessibleHelp("Drag a pad to move it. Delete removes the selected pad.");
        canvas.setOnMousePressed(this::pressed);
        canvas.setOnMouseDragged(e -> {
            if (start != null) {
                current = new double[] {mm(e.getX(), canvas.getWidth()), mm(e.getY(), canvas.getHeight())};
                redraw();
            }
        });
        canvas.setOnMouseReleased(this::released);
        canvas.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                deleteSelected();
                e.consume();
            }
        });
        padsText.textProperty().addListener((o, old, now) -> reload());
        reload();
    }

    /** Index of the topmost pad containing (x, y) mm, with a little slack for small pads, or -1. */
    static int padAt(List<PadSpec> pads, double x, double y) {
        for (int i = pads.size() - 1; i >= 0; i--) {
            var p = pads.get(i);
            if (Math.abs(x - p.xMm()) <= Math.max(p.widthMm(), 0.8) / 2
                    && Math.abs(y - p.yMm()) <= Math.max(p.heightMm(), 0.8) / 2) {
                return i;
            }
        }
        return -1;
    }

    /** A pad for the first pin without one, placed one pitch past the existing pads (sized like the last pad). */
    static PadSpec nextPad(List<PadSpec> pads, List<PinSpec> pins) {
        var used = pads.stream().map(PadSpec::number).toList();
        String number = pins.stream().map(PinSpec::number).filter(n -> !used.contains(n)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Every pin already has a pad"));
        if (pads.isEmpty()) {
            return new PadSpec(number, 0, 0, 1.6, 1.6, 0.8);
        }
        var last = pads.getLast();
        double y = pads.stream().mapToDouble(PadSpec::yMm).max().orElse(0) + Symbols.GRID;
        return new PadSpec(number, last.xMm(), Math.round(y * 1000) / 1000.0, last.widthMm(), last.heightMm(),
                last.drillMm());
    }

    private void reload() {
        try {
            pads = PartForms.pads(padsText.getText());
        } catch (IllegalArgumentException e) {
            pads = List.of();
            status.setText("Fix the Pads text first: " + e.getMessage());
            draw();
            return;
        }
        if (selected >= pads.size()) {
            selected = -1;
        }
        redraw();
    }

    private void write(List<PadSpec> updated) {
        padsText.setText(PartForms.padsText(updated));
    }

    private void addPad() {
        try {
            var updated = new ArrayList<>(pads);
            updated.add(nextPad(pads, pinSource.get()));
            selected = updated.size() - 1;
            write(updated);
        } catch (IllegalArgumentException e) {
            status.setText(e.getMessage());
        }
    }

    private void deleteSelected() {
        if (selected >= 0 && selected < pads.size()) {
            var updated = new ArrayList<>(pads);
            updated.remove(selected);
            selected = -1;
            write(updated);
        }
    }

    private void pressed(MouseEvent e) {
        canvas.requestFocus();
        double x = mm(e.getX(), canvas.getWidth());
        double y = mm(e.getY(), canvas.getHeight());
        selected = padAt(pads, x, y);
        start = selected >= 0 ? new double[] {x, y} : null;
        current = start;
        redraw();
    }

    private void released(MouseEvent e) {
        if (start != null && current != null && selected >= 0) {
            double dx = SymbolDrawing.snap(current[0] - start[0], GRID);
            double dy = SymbolDrawing.snap(current[1] - start[1], GRID);
            if (dx != 0 || dy != 0) {
                var p = pads.get(selected);
                var updated = new ArrayList<>(pads);
                updated.set(selected, new PadSpec(p.number(), SymbolDrawing.snap(p.xMm() + dx, 0.001),
                        SymbolDrawing.snap(p.yMm() + dy, 0.001), p.widthMm(), p.heightMm(), p.drillMm()));
                start = null;
                current = null;
                write(updated);
                return;
            }
        }
        start = null;
        current = null;
        redraw();
    }

    private void redraw() {
        draw();
        var used = pads.stream().map(PadSpec::number).toList();
        var missing = pinSource.get().stream().map(PinSpec::number).filter(n -> !used.contains(n)).toList();
        status.setText(pads.isEmpty() ? "No pads: the part is schematic-only. Generate pads on the Definition tab or "
                + "click Add pad." : pads.size() + " pad(s)" + (missing.isEmpty() ? ", every pin has a pad."
                : "; pins without a pad: " + String.join(", ", missing)));
    }

    private void draw() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        g.setFill(Color.web("#0f3d2e"));
        g.fillRect(0, 0, w, h);
        g.setFill(Color.web("#2e6b55"));
        for (double x = Math.floor(mm(0, w) / Symbols.GRID) * Symbols.GRID; x <= mm(w, w); x += Symbols.GRID) {
            for (double y = Math.floor(mm(0, h) / Symbols.GRID) * Symbols.GRID; y <= mm(h, h); y += Symbols.GRID) {
                g.fillRect(px(x, w) - 1, px(y, h) - 1, 2, 2);
            }
        }
        double[] court;
        try {
            court = courtyard.get();
        } catch (IllegalArgumentException e) {
            court = new double[] {0, 0};
        }
        if (court[0] > 0 && court[1] > 0) {
            g.setStroke(Color.web("#f5f5f5"));
            g.setLineDashes(6, 4);
            g.setLineWidth(1);
            g.strokeRect(px(-court[0] / 2, w), px(-court[1] / 2, h), court[0] * SCALE, court[1] * SCALE);
            g.setLineDashes();
        }
        g.setFont(Font.font(10));
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.CENTER);
        for (int i = 0; i < pads.size(); i++) {
            var p = pads.get(i);
            double x = p.xMm();
            double y = p.yMm();
            if (i == selected && start != null && current != null) {
                x += SymbolDrawing.snap(current[0] - start[0], GRID);
                y += SymbolDrawing.snap(current[1] - start[1], GRID);
            }
            double pw = p.widthMm() * SCALE;
            double ph = p.heightMm() * SCALE;
            g.setFill(i == selected ? Color.web("#ffd54f") : Color.web("#c9a227"));
            if (p.drillMm() > 0 && Math.abs(p.widthMm() - p.heightMm()) < 1e-9) {
                g.fillOval(px(x, w) - pw / 2, px(y, h) - ph / 2, pw, ph);
            } else {
                g.fillRect(px(x, w) - pw / 2, px(y, h) - ph / 2, pw, ph);
            }
            if (p.drillMm() > 0) {
                double d = p.drillMm() * SCALE;
                g.setFill(Color.web("#0f3d2e"));
                g.fillOval(px(x, w) - d / 2, px(y, h) - d / 2, d, d);
            }
            g.setFill(Color.WHITE);
            g.fillText(p.number(), px(x, w), px(y, h) - ph / 2 - 7);
        }
        canvas.setAccessibleText("Footprint with " + pads.size() + " pads");
    }

    private static double px(double mm, double size) {
        return size / 2 + mm * SCALE;
    }

    private static double mm(double px, double size) {
        return (px - size / 2) / SCALE;
    }
}
