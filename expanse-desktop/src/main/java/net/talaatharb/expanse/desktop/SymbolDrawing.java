package net.talaatharb.expanse.desktop;

import java.util.ArrayList;
import java.util.List;
import net.talaatharb.expanse.dto.ApiModels.PinSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolPinSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolShapeSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolSpec;

/** Geometry for the symbol editor: snapping, a starting box symbol, hit testing and moving elements. */
final class SymbolDrawing {
    /** Pins snap to the schematic grid so wires meet them; drawn elements snap to a quarter of it. */
    static final double PIN_GRID = Symbols.GRID;
    static final double FINE_GRID = Symbols.GRID / 4;

    private SymbolDrawing() {
    }

    static double snap(double value, double grid) {
        double snapped = Math.round(value / grid) * grid;
        return Math.round(snapped * 1000) / 1000.0;
    }

    /** The built-in generic box as editable elements: body, one lead and name per pin, pins at the lead ends. */
    static SymbolSpec box(List<PinSpec> pins) {
        double body = 2 * Symbols.GRID;
        var shapes = new ArrayList<SymbolShapeSpec>();
        var placed = new ArrayList<SymbolPinSpec>();
        double top = 0;
        double bottom = 0;
        for (int i = 0; i < pins.size(); i++) {
            double[] at = Symbols.genericPin(pins.size(), i);
            top = Math.min(top, at[1] - Symbols.GRID);
            bottom = Math.max(bottom, at[1] + Symbols.GRID);
            boolean left = at[0] < 0;
            shapes.add(new SymbolShapeSpec("line", at[0], at[1], left ? -body : body, at[1], ""));
            shapes.add(new SymbolShapeSpec("text", left ? -body / 2 : body / 2, at[1], 0, 0,
                    pins.get(i).name()));
            placed.add(new SymbolPinSpec(pins.get(i).number(), at[0], at[1]));
        }
        shapes.addFirst(new SymbolShapeSpec("rect", -body, top, body, bottom, ""));
        return new SymbolSpec(shapes, placed);
    }

    /** Distance from (x, y) to the element's outline (text counts as a small box around its anchor). */
    static double distance(SymbolShapeSpec s, double x, double y) {
        return switch (s.type()) {
            case "line" -> segment(x, y, s.x1(), s.y1(), s.x2(), s.y2());
            case "rect" -> Math.min(Math.min(segment(x, y, s.x1(), s.y1(), s.x2(), s.y1()),
                            segment(x, y, s.x2(), s.y1(), s.x2(), s.y2())),
                    Math.min(segment(x, y, s.x2(), s.y2(), s.x1(), s.y2()),
                            segment(x, y, s.x1(), s.y2(), s.x1(), s.y1())));
            case "circle" -> Math.abs(Math.hypot(x - s.x1(), y - s.y1()) - Math.hypot(s.x2() - s.x1(),
                    s.y2() - s.y1()));
            default -> Math.abs(x - s.x1()) <= Math.max(1, s.text().length() * 0.4) && Math.abs(y - s.y1()) <= 0.9
                    ? 0 : Math.hypot(x - s.x1(), y - s.y1());
        };
    }

    /** Index of the topmost element within {@code tolerance} mm of (x, y), or -1. */
    static int hit(List<SymbolShapeSpec> shapes, double x, double y, double tolerance) {
        for (int i = shapes.size() - 1; i >= 0; i--) {
            if (distance(shapes.get(i), x, y) <= tolerance) {
                return i;
            }
        }
        return -1;
    }

    static SymbolShapeSpec moved(SymbolShapeSpec s, double dx, double dy) {
        boolean text = s.type().equals("text");
        return new SymbolShapeSpec(s.type(), s.x1() + dx, s.y1() + dy, text ? s.x2() : s.x2() + dx,
                text ? s.y2() : s.y2() + dy, s.text());
    }

    private static double segment(double x, double y, double x1, double y1, double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((x - x1) * dx + (y - y1) * dy) / length));
        return Math.hypot(x - (x1 + t * dx), y - (y1 + t * dy));
    }
}
