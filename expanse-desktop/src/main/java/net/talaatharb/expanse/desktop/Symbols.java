package net.talaatharb.expanse.desktop;

import java.util.List;
import java.util.Map;
import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.shape.ArcType;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import net.talaatharb.expanse.dto.ApiModels.ComponentView;
import net.talaatharb.expanse.dto.ApiModels.PartSpec;
import net.talaatharb.expanse.dto.ApiModels.PinView;
import net.talaatharb.expanse.dto.ApiModels.SymbolPinSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolShapeSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolSpec;

/**
 * Schematic symbol geometry and drawing. Coordinates are millimetres with Y down; a rotation of 90 maps a local
 * offset (x, y) to (-y, x), matching the server's convention. Pin offsets sit on the 2.54 mm grid so snapped
 * components have snapped pins.
 */
final class Symbols {
    static final double GRID = 2.54;
    private static final double LEAD = 2 * GRID;

    private static final Map<String, Map<String, double[]>> PINS = Map.ofEntries(
            Map.entry("resistor", twoPinHorizontal()),
            Map.entry("capacitor", twoPinHorizontal()),
            Map.entry("inductor", twoPinHorizontal()),
            Map.entry("switch", twoPinHorizontal()),
            Map.entry("push-button", twoPinHorizontal()),
            Map.entry("buzzer", twoPinHorizontal()),
            Map.entry("probe-current", twoPinHorizontal()),
            Map.entry("probe-voltage", Map.of("1", new double[]{0, LEAD})),
            Map.entry("probe-logic", Map.of("1", new double[]{0, LEAD})),
            Map.entry("diode", twoPinHorizontal()),
            Map.entry("led", twoPinHorizontal()),
            Map.entry("zener", twoPinHorizontal()),
            Map.entry("regulator-78xx", Map.of("1", new double[]{-LEAD, 0}, "2", new double[]{0, LEAD},
                    "3", new double[]{LEAD, 0})),
            Map.entry("regulator-lm317", Map.of("3", new double[]{-LEAD, 0}, "1", new double[]{0, LEAD},
                    "2", new double[]{LEAD, 0})),
            Map.entry("opamp", Map.of("2", new double[]{-LEAD, -GRID}, "3", new double[]{-LEAD, GRID},
                    "6", new double[]{LEAD, 0}, "7", new double[]{0, -LEAD}, "4", new double[]{0, LEAD})),
            Map.entry("voltage-source", Map.of("1", new double[]{0, -LEAD}, "2", new double[]{0, LEAD})),
            Map.entry("power-rail", Map.of("1", new double[]{0, GRID})),
            Map.entry("ground", Map.of("1", new double[]{0, -GRID})),
            Map.entry("npn", transistor()),
            Map.entry("pnp", transistor()),
            Map.entry("nmos", transistor()),
            Map.entry("pmos", transistor()),
            Map.entry("logic-and", gate()),
            Map.entry("logic-or", gate()),
            Map.entry("logic-nand", gate()),
            Map.entry("logic-nor", gate()),
            Map.entry("logic-xor", gate()),
            Map.entry("logic-not", Map.of("1", new double[]{-LEAD, 0}, "2", new double[]{LEAD, 0})),
            Map.entry("logic-input", Map.of("1", new double[]{LEAD, 0})),
            Map.entry("logic-clock", Map.of("1", new double[]{LEAD, 0})));
    private static final double DIP_PIN_X = 3 * GRID;

    private Symbols() {
    }

    /** Drawn symbols of the open project's parts by definition ID (FX thread). */
    private static Map<String, SymbolSpec> custom = Map.of();

    static void useParts(List<PartSpec> parts) {
        var symbols = new java.util.HashMap<String, SymbolSpec>();
        if (parts != null) {
            parts.stream().filter(p -> p.symbol() != null).forEach(p -> symbols.put(p.id(), p.symbol()));
        }
        custom = Map.copyOf(symbols);
    }

    static SymbolSpec custom(String definitionId) {
        return definitionId == null ? null : custom.get(definitionId);
    }

    /** Half extents of a drawn symbol (its elements and pins) with a small margin. */
    static double[] extents(SymbolSpec symbol) {
        double x = 1;
        double y = 1;
        for (SymbolShapeSpec s : symbol.shapes()) {
            if (s.type().equals("circle")) {
                double r = Math.hypot(s.x2() - s.x1(), s.y2() - s.y1());
                x = Math.max(x, Math.abs(s.x1()) + r);
                y = Math.max(y, Math.abs(s.y1()) + r);
            } else {
                x = Math.max(x, Math.max(Math.abs(s.x1()), s.type().equals("text") ? 0 : Math.abs(s.x2())));
                y = Math.max(y, Math.max(Math.abs(s.y1()), s.type().equals("text") ? 0 : Math.abs(s.y2())));
            }
        }
        for (SymbolPinSpec p : symbol.pins()) {
            x = Math.max(x, Math.abs(p.xMm()));
            y = Math.max(y, Math.abs(p.yMm()));
        }
        return new double[]{x + 0.5, y + 0.5};
    }

    /** Draws a custom symbol's elements in local millimetres. */
    static void drawSymbol(GraphicsContext g, SymbolSpec symbol) {
        g.setLineWidth(0.25);
        g.setFont(Font.font(1.3));
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.CENTER);
        for (SymbolShapeSpec s : symbol.shapes()) {
            switch (s.type()) {
                case "line" -> g.strokeLine(s.x1(), s.y1(), s.x2(), s.y2());
                case "rect" -> g.strokeRect(Math.min(s.x1(), s.x2()), Math.min(s.y1(), s.y2()),
                        Math.abs(s.x2() - s.x1()), Math.abs(s.y2() - s.y1()));
                case "circle" -> {
                    double r = Math.hypot(s.x2() - s.x1(), s.y2() - s.y1());
                    g.strokeOval(s.x1() - r, s.y1() - r, 2 * r, 2 * r);
                }
                case "text" -> g.fillText(s.text(), s.x1(), s.y1());
                default -> {
                }
            }
        }
    }

    private static final Map<String, javafx.scene.image.Image> THUMBNAILS = new java.util.HashMap<>();

    /** A small picture of the definition's symbol for the palette, cached per definition version (FX thread). */
    static javafx.scene.image.Image thumbnail(net.talaatharb.expanse.dto.ApiModels.DefinitionView definition) {
        SymbolSpec drawn = custom(definition.id());
        return THUMBNAILS.computeIfAbsent(definition.id() + "@" + definition.version() + "#"
                + definition.pins().size() + (drawn == null ? "" : "~" + drawn.hashCode()),
                key -> drawThumbnail(definition));
    }

    private static javafx.scene.image.Image drawThumbnail(net.talaatharb.expanse.dto.ApiModels.DefinitionView d) {
        Map<String, String> properties = new java.util.HashMap<>();
        d.parameters().forEach(p -> properties.put(p.name(), p.defaultValue()));
        var component = new ComponentView(java.util.UUID.randomUUID(), null, referencePrefix(d.kind()) + "1",
                d.id(), d.version(), d.name(), d.kind(), 0, 0, 0, properties, d.parameters(), d.pcbReady(),
                d.pins());
        double width = 34;
        double height = 24;
        double[] half = halfExtents(component);
        double scale = Math.min((width - 4) / (2 * half[0]), (height - 4) / (2 * half[1]));
        var canvas = new javafx.scene.canvas.Canvas(width, height);
        var g = canvas.getGraphicsContext2D();
        g.translate(width / 2, height / 2);
        g.scale(scale, scale);
        var ink = javafx.scene.paint.Color.web("#263238");
        g.setStroke(ink);
        g.setFill(ink);
        g.setLineCap(javafx.scene.shape.StrokeLineCap.ROUND);
        drawBody(g, component);
        var parameters = new javafx.scene.SnapshotParameters();
        parameters.setFill(javafx.scene.paint.Color.TRANSPARENT);
        return canvas.snapshot(parameters, null);
    }

    private static Map<String, double[]> twoPinHorizontal() {
        return Map.of("1", new double[]{-LEAD, 0}, "2", new double[]{LEAD, 0});
    }

    /** Two-input gate: A (1) upper left, B (2) lower left, Y (3) right. */
    private static Map<String, double[]> gate() {
        return Map.of("1", new double[]{-LEAD, -GRID}, "2", new double[]{-LEAD, GRID}, "3", new double[]{LEAD, 0});
    }

    /** Pins that exist on the package but not on the symbol (op-amp offset null and NC). */
    static boolean hidden(String kind, String number) {
        return kind.equals("opamp") && !PINS.get("opamp").containsKey(number);
    }

    static boolean isDip(String kind) {
        return kind.startsWith("logic-74") || kind.equals("timer-555");
    }

    /** Box symbols with named pins: custom parts and the single flip-flops/latches. */
    static boolean isBox(String kind) {
        return kind.equals("generic")
                || List.of("logic-dff", "logic-jkff", "logic-tff", "logic-srlatch").contains(kind);
    }

    /**
     * DIP schematic layout: pins 1..n/2 down the left side and the rest up the right side, like the package, with
     * the middle row (the fourth for DIP-14, the second for DIP-8) on the symbol origin.
     */
    private static double[] dipPin(String number, int count) {
        int n;
        try {
            n = Integer.parseInt(number);
        } catch (NumberFormatException e) {
            return null;
        }
        if (n < 1 || n > count) {
            return null;
        }
        int half = count / 2;
        int center = (half + 1) / 2;
        return n <= half ? new double[]{-DIP_PIN_X, (n - center) * GRID}
                : new double[]{DIP_PIN_X, (count + 1 - n - center) * GRID};
    }

    /** Top and bottom of a DIP body, one grid step beyond the outer pin rows. */
    private static double[] dipBody(int count) {
        int half = count / 2;
        int center = (half + 1) / 2;
        return new double[]{-center * GRID, (half + 1 - center) * GRID};
    }

    /** Pin 1 = emitter/source (bottom), 2 = base/gate (left), 3 = collector/drain (top). */
    private static Map<String, double[]> transistor() {
        return Map.of("1", new double[]{GRID, LEAD}, "2", new double[]{-LEAD, 0}, "3", new double[]{GRID, -LEAD});
    }

    static double[] rotate(double x, double y, int rotation) {
        return switch (Math.floorMod(rotation, 360)) {
            case 90 -> new double[]{0.0 - y, x};
            case 180 -> new double[]{0.0 - x, 0.0 - y};
            case 270 -> new double[]{y, 0.0 - x};
            default -> new double[]{x, y};
        };
    }

    /** Local pin offset before rotation; unknown kinds spread pins along a horizontal line. */
    static double[] localPin(String kind, List<PinView> pins, PinView pin) {
        var known = PINS.get(kind);
        if (known != null && known.containsKey(pin.number())) {
            return known.get(pin.number());
        }
        if (isDip(kind) && dipPin(pin.number(), pins.size()) != null) {
            return dipPin(pin.number(), pins.size());
        }
        if (isBox(kind)) {
            return genericPin(pins, pins.indexOf(pin));
        }
        int index = pins.indexOf(pin);
        return new double[]{-LEAD + index * GRID * 2, LEAD};
    }

    /** Absolute schematic position of a pin in mm. */
    static double[] pin(ComponentView component, PinView pin) {
        SymbolSpec drawn = custom(component.definitionId());
        double[] local = drawn == null ? null : drawn.pins().stream().filter(p -> p.number().equals(pin.number()))
                .findFirst().map(p -> new double[]{p.xMm(), p.yMm()}).orElse(null);
        if (local == null) {
            local = localPin(component.kind(), component.pins(), pin);
        }
        double[] rotated = rotate(local[0], local[1], component.rotation());
        return new double[]{component.xMm() + rotated[0], component.yMm() + rotated[1]};
    }

    /** Half extents of the symbol body in mm after rotation, used for hit testing. */
    static double[] halfExtents(ComponentView component) {
        SymbolSpec drawn = custom(component.definitionId());
        double[] local = drawn != null ? extents(drawn) : switch (component.kind()) {
            case "resistor", "capacitor", "inductor", "switch", "diode", "zener", "led", "push-button" ->
                    new double[]{LEAD, 2.5};
            case "buzzer", "probe-current" -> new double[]{LEAD, 2.6};
            case "probe-voltage", "probe-logic" -> new double[]{GRID, LEAD};
            case "opamp" -> new double[]{LEAD, LEAD};
            case "voltage-source" -> new double[]{3.2, LEAD};
            case "power-rail", "ground" -> new double[]{2.5, 2.8};
            case "logic-input", "logic-clock" -> new double[]{LEAD, GRID};
            case "logic-and", "logic-or", "logic-nand", "logic-nor", "logic-xor", "logic-not" ->
                    new double[]{LEAD, GRID + 0.5};
            case "generic", "logic-dff", "logic-jkff", "logic-tff", "logic-srlatch" ->
                    new double[]{2 * GRID, genericHalfHeight(component.pins().size())};
            default -> isDip(component.kind()) ? new double[]{DIP_PIN_X,
                    Math.max(-dipBody(component.pins().size())[0], dipBody(component.pins().size())[1]) + 1}
                    : new double[]{LEAD, LEAD};
        };
        int rotation = Math.floorMod(component.rotation(), 180);
        return rotation == 90 ? new double[]{local[1], local[0]} : local;
    }

    static String referencePrefix(String kind) {
        return switch (kind) {
            case "resistor" -> "R";
            case "capacitor" -> "C";
            case "inductor" -> "L";
            case "voltage-source" -> "V";
            case "power-rail" -> "PWR";
            case "ground" -> "GND";
            case "switch", "push-button" -> "SW";
            case "buzzer" -> "BZ";
            case "probe-voltage", "probe-current", "probe-logic" -> "P";
            case "diode", "zener", "led" -> "D";
            case "npn", "pnp" -> "Q";
            case "nmos", "pmos" -> "M";
            case "logic-input" -> "IN";
            case "logic-clock" -> "CLK";
            default -> "U";
        };
    }

    /** The headline value shown next to the symbol, e.g. {@code 4.7k} or {@code closed}. */
    static String value(ComponentView component) {
        if (component.kind().equals("timer-555")) {
            return "555";
        }
        if (isDip(component.kind())) {
            return "74HC" + component.kind().substring("logic-74hc".length()).toUpperCase(java.util.Locale.ROOT);
        }
        if (component.kind().startsWith("logic-") && !component.kind().equals("logic-input")
                && !component.kind().equals("logic-clock")) {
            return component.kind().substring("logic-".length()).toUpperCase(java.util.Locale.ROOT);
        }
        if (component.kind().equals("regulator-lm317")) {
            return "LM317";
        }
        if (component.kind().equals("regulator-78xx")) {
            String volts = component.properties().getOrDefault("outputVoltage", "5");
            return volts.matches("\\d{1,2}") ? "78" + (volts.length() == 1 ? "0" : "") + volts : "78xx " + volts + "V";
        }
        if (component.kind().equals("led")) {
            return component.properties().getOrDefault("color", "red");
        }
        if (component.kind().equals("push-button") || component.kind().startsWith("probe-")) {
            return "";
        }
        if (component.parameters().isEmpty() || component.kind().equals("diode")
                || component.kind().equals("opamp")) {
            return "";
        }
        String first = component.parameters().getFirst().name();
        String value = component.properties().getOrDefault(first, "");
        String unit = component.parameters().getFirst().unit();
        return switch (unit) {
            case "ohm" -> value + "\u03a9";
            case "F", "H", "V", "Hz" -> value + unit;
            default -> value;
        };
    }

    /**
     * Draws the symbol body in local millimetre units; the caller has already translated, scaled and rotated the
     * graphics context. Pins are drawn by the caller.
     */
    static void drawBody(GraphicsContext g, ComponentView component) {
        SymbolSpec drawn = custom(component.definitionId());
        if (drawn != null) {
            drawSymbol(g, drawn);
            return;
        }
        g.setLineWidth(0.25);
        switch (component.kind()) {
            case "resistor" -> {
                lead(g, -LEAD, 0, -3, 0);
                lead(g, 3, 0, LEAD, 0);
                double[] xs = {-3, -2.5, -1.5, -0.5, 0.5, 1.5, 2.5, 3};
                double[] ys = {0, -1, 1, -1, 1, -1, 1, 0};
                g.strokePolyline(xs, ys, xs.length);
            }
            case "capacitor" -> {
                lead(g, -LEAD, 0, -0.6, 0);
                lead(g, 0.6, 0, LEAD, 0);
                g.setLineWidth(0.4);
                g.strokeLine(-0.6, -2, -0.6, 2);
                g.strokeLine(0.6, -2, 0.6, 2);
            }
            case "inductor" -> {
                lead(g, -LEAD, 0, -3, 0);
                lead(g, 3, 0, LEAD, 0);
                for (int i = 0; i < 4; i++) {
                    g.strokeArc(-3 + i * 1.5, -0.75, 1.5, 1.5, 0, 180, ArcType.OPEN);
                }
            }
            case "switch" -> {
                lead(g, -LEAD, 0, -2.2, 0);
                lead(g, 2.2, 0, LEAD, 0);
                g.strokeOval(-2.7, -0.5, 1, 1);
                g.strokeOval(1.7, -0.5, 1, 1);
                boolean closed = "closed".equals(component.properties().get("state"));
                g.strokeLine(-1.8, -0.2, 1.9, closed ? -0.4 : -2.2);
            }
            case "push-button" -> {
                lead(g, -LEAD, 0, -2.2, 0);
                lead(g, 2.2, 0, LEAD, 0);
                g.strokeOval(-2.7, -0.5, 1, 1);
                g.strokeOval(1.7, -0.5, 1, 1);
                double bar = "true".equals(component.properties().get("pressed")) ? -0.5 : -1.4;
                g.strokeLine(-2.4, bar, 2.4, bar);
                g.strokeLine(0, bar, 0, bar - 1.2);
                g.strokeLine(-0.8, bar - 1.2, 0.8, bar - 1.2);
            }
            case "buzzer" -> {
                lead(g, -LEAD, 0, -1.6, 0);
                lead(g, 1.6, 0, LEAD, 0);
                g.strokeRect(-1.6, -1.2, 3.2, 2.4);
                g.strokeArc(-2.2, -2.6, 4.4, 3, 20, 140, ArcType.OPEN);
                g.setFont(Font.font(1.2));
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.CENTER);
                g.fillText("+", -2.8, -1);
            }
            case "probe-current" -> {
                lead(g, -LEAD, 0, -1.8, 0);
                lead(g, 1.8, 0, LEAD, 0);
                g.strokeOval(-1.8, -1.8, 3.6, 3.6);
                g.setFont(Font.font(2));
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.CENTER);
                g.fillText("A", 0, 0);
            }
            case "probe-voltage", "probe-logic" -> {
                lead(g, 0, LEAD, 0, 1);
                g.strokePolygon(new double[]{0, -GRID, -GRID, GRID, GRID}, new double[]{1, -0.4, -LEAD, -LEAD, -0.4}, 5);
                g.setFont(Font.font(1.8));
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.CENTER);
                g.fillText(component.kind().equals("probe-voltage") ? "V" : "L", 0, -2.4);
            }
            case "regulator-78xx", "regulator-lm317" -> {
                boolean fixed = component.kind().equals("regulator-78xx");
                g.strokeRect(-3.4, -2.4, 6.8, 4.8);
                lead(g, -LEAD, 0, -3.4, 0);
                lead(g, 3.4, 0, LEAD, 0);
                lead(g, 0, 2.4, 0, LEAD);
                g.setFont(Font.font(1.1));
                g.setTextBaseline(VPos.CENTER);
                g.setTextAlign(TextAlignment.LEFT);
                g.fillText("IN", -3.1, -0.2);
                g.setTextAlign(TextAlignment.RIGHT);
                g.fillText("OUT", 3.1, -0.2);
                g.setTextAlign(TextAlignment.CENTER);
                g.fillText(fixed ? "GND" : "ADJ", 0, 1.6);
            }
            case "zener" -> {
                lead(g, -LEAD, 0, -1.2, 0);
                lead(g, 1.2, 0, LEAD, 0);
                g.strokePolygon(new double[]{-1.2, -1.2, 1.2}, new double[]{-1.4, 1.4, 0}, 3);
                g.setLineWidth(0.35);
                g.strokePolyline(new double[]{0.6, 1.2, 1.2, 1.8}, new double[]{-1.8, -1.4, 1.4, 1.8}, 4);
            }
            case "diode", "led" -> {
                lead(g, -LEAD, 0, -1.2, 0);
                lead(g, 1.2, 0, LEAD, 0);
                double[] xs = {-1.2, -1.2, 1.2};
                double[] ys = {-1.4, 1.4, 0};
                if (component.kind().equals("led")) {
                    var ink = g.getFill();
                    g.setFill(ledColor(component.properties().get("color")));
                    g.fillPolygon(xs, ys, 3);
                    g.setFill(ink);
                    for (double dx : new double[]{-0.4, 0.8}) {
                        g.strokeLine(dx, -1.8, dx + 1.2, -3);
                        arrowHead(g, new double[]{dx, -1.8}, new double[]{dx + 1.4, -3.2});
                    }
                }
                g.strokePolygon(xs, ys, 3);
                g.setLineWidth(0.35);
                g.strokeLine(1.2, -1.4, 1.2, 1.4);
            }
            case "opamp" -> {
                g.strokePolygon(new double[]{-2.8, -2.8, 3}, new double[]{-3.6, 3.6, 0}, 3);
                lead(g, -LEAD, -GRID, -2.8, -GRID);
                lead(g, -LEAD, GRID, -2.8, GRID);
                lead(g, 3, 0, LEAD, 0);
                lead(g, 0, -LEAD, 0, -1.7);
                lead(g, 0, LEAD, 0, 1.7);
                g.strokeLine(-2.3, -GRID, -1.5, -GRID);
                g.strokeLine(-2.3, GRID, -1.5, GRID);
                g.strokeLine(-1.9, GRID - 0.4, -1.9, GRID + 0.4);
            }
            case "voltage-source" -> {
                lead(g, 0, -LEAD, 0, -3);
                lead(g, 0, 3, 0, LEAD);
                g.strokeOval(-3, -3, 6, 6);
                g.strokeLine(-0.7, -1.6, 0.7, -1.6);
                g.strokeLine(0, -2.3, 0, -0.9);
                g.strokeLine(-0.7, 1.6, 0.7, 1.6);
            }
            case "power-rail" -> {
                lead(g, 0, GRID, 0, 0);
                g.setLineWidth(0.4);
                g.strokeLine(-2, 0, 2, 0);
            }
            case "ground" -> {
                lead(g, 0, -GRID, 0, 0);
                g.setLineWidth(0.35);
                g.strokeLine(-2, 0, 2, 0);
                g.strokeLine(-1.3, 0.8, 1.3, 0.8);
                g.strokeLine(-0.6, 1.6, 0.6, 1.6);
            }
            case "npn", "pnp" -> {
                g.strokeOval(-2.4, -3.4, 6.8, 6.8);
                lead(g, -LEAD, 0, -1, 0);
                g.setLineWidth(0.4);
                g.strokeLine(-1, -2, -1, 2);
                g.setLineWidth(0.25);
                g.strokePolyline(new double[]{-1, GRID, GRID}, new double[]{-0.8, -2.6, -LEAD}, 3);
                g.strokePolyline(new double[]{-1, GRID, GRID}, new double[]{0.8, 2.6, LEAD}, 3);
                boolean npn = component.kind().equals("npn");
                double[] from = npn ? new double[]{-1, 0.8} : new double[]{GRID, 2.6};
                double[] to = npn ? new double[]{GRID, 2.6} : new double[]{-1, 0.8};
                arrowHead(g, from, to);
            }
            case "nmos", "pmos" -> {
                g.strokeOval(-2.4, -3.4, 6.8, 6.8);
                lead(g, -LEAD, 0, -1.6, 0);
                g.setLineWidth(0.4);
                g.strokeLine(-1.6, -2, -1.6, 2);
                for (double y : new double[]{-2.2, -0.5, 1.2}) {
                    g.strokeLine(-0.8, y, -0.8, y + 1);
                }
                g.setLineWidth(0.25);
                g.strokePolyline(new double[]{-0.8, GRID, GRID}, new double[]{-1.7, -1.7, -LEAD}, 3);
                g.strokePolyline(new double[]{-0.8, GRID, GRID}, new double[]{1.7, 1.7, LEAD}, 3);
                g.strokePolyline(new double[]{-0.8, GRID, GRID}, new double[]{0, 0, 1.7}, 3);
                boolean nmos = component.kind().equals("nmos");
                arrowHead(g, nmos ? new double[]{GRID, 0} : new double[]{-0.8, 0},
                        nmos ? new double[]{-0.8, 0} : new double[]{1.6, 0});
            }
            case "logic-and", "logic-nand", "logic-or", "logic-nor", "logic-xor" -> drawGate(g, component.kind());
            case "logic-not" -> {
                lead(g, -LEAD, 0, -1.8, 0);
                g.strokePolygon(new double[]{-1.8, -1.8, 1.4}, new double[]{-1.9, 1.9, 0}, 3);
                g.strokeOval(1.4, -0.4, 0.8, 0.8);
                lead(g, 2.2, 0, LEAD, 0);
            }
            case "logic-input" -> {
                g.strokeRect(-LEAD, -1.6, LEAD + 1.5, 3.2);
                lead(g, 1.5, 0, LEAD, 0);
                boolean high = "high".equals(component.properties().get("level"));
                g.setFont(Font.font(2.2));
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.CENTER);
                g.fillText(high ? "1" : "0", -1.8, 0);
            }
            case "logic-clock" -> {
                g.strokeRect(-LEAD, -1.6, LEAD + 1.5, 3.2);
                lead(g, 1.5, 0, LEAD, 0);
                g.strokePolyline(new double[]{-4.3, -3.4, -3.4, -2, -2, -0.6, -0.6, 0.6},
                        new double[]{0.8, 0.8, -0.8, -0.8, 0.8, 0.8, -0.8, -0.8}, 8);
            }
            default -> {
                if (isDip(component.kind())) {
                    drawDip(g, component);
                } else if (isBox(component.kind())) {
                    drawGeneric(g, component);
                } else {
                    g.strokeRect(-LEAD, -GRID, 2 * LEAD, 2 * GRID);
                }
            }
        }
    }

    private static void drawGate(GraphicsContext g, String kind) {
        boolean inverted = kind.equals("logic-nand") || kind.equals("logic-nor");
        boolean orShape = !kind.equals("logic-and") && !kind.equals("logic-nand");
        double outX = inverted ? 1.6 : 2.4;
        lead(g, -LEAD, -GRID, -2.2, -GRID);
        lead(g, -LEAD, GRID, -2.2, GRID);
        if (orShape) {
            g.strokeArc(-3.6, -3, 2.4, 6, -90, 180, ArcType.OPEN);
            g.strokeArc(-4.6, -3, outX + 4.6, 6, 0, 90, ArcType.OPEN);
            g.strokeArc(-4.6, -3, outX + 4.6, 6, 270, 90, ArcType.OPEN);
            if (kind.equals("logic-xor")) {
                g.strokeArc(-4.4, -3, 2.4, 6, -90, 180, ArcType.OPEN);
            }
        } else {
            g.strokeLine(-2.4, -3, -2.4, 3);
            g.strokeLine(-2.4, -3, outX - 3, -3);
            g.strokeLine(-2.4, 3, outX - 3, 3);
            g.strokeArc(outX - 6, -3, 6, 6, -90, 180, ArcType.OPEN);
        }
        if (inverted) {
            g.strokeOval(outX, -0.4, 0.8, 0.8);
            lead(g, outX + 0.8, 0, LEAD, 0);
        } else {
            lead(g, outX, 0, LEAD, 0);
        }
    }

    /**
     * Custom (generic) part box: the first half of the pins on the left from the top, the rest on the right from the
     * top, one grid step apart so every pin stays on the grid.
     */
    static double[] genericPin(List<PinView> pins, int index) {
        return genericPin(pins.size(), index);
    }

    static double[] genericPin(int count, int index) {
        int left = (count + 1) / 2;
        boolean onLeft = index < left;
        int row = onLeft ? index : index - left;
        return new double[]{onLeft ? -3 * GRID : 3 * GRID, (row - (left - 1) / 2) * GRID};
    }

    private static double genericHalfHeight(int pins) {
        int left = (pins + 1) / 2;
        return Math.max((left - 1) / 2, left - 1 - (left - 1) / 2) * GRID + GRID;
    }

    private static void drawGeneric(GraphicsContext g, ComponentView component) {
        double body = 2 * GRID;
        double top = -genericHalfHeight(component.pins().size());
        double bottom = top;
        for (int i = 0; i < component.pins().size(); i++) {
            bottom = Math.max(bottom, genericPin(component.pins(), i)[1] + GRID);
            top = Math.min(top, genericPin(component.pins(), i)[1] - GRID);
        }
        g.strokeRect(-body, top, 2 * body, bottom - top);
        g.setFont(Font.font(1.1));
        g.setTextBaseline(VPos.CENTER);
        for (int i = 0; i < component.pins().size(); i++) {
            PinView pin = component.pins().get(i);
            double[] at = genericPin(component.pins(), i);
            boolean left = at[0] < 0;
            lead(g, at[0], at[1], left ? -body : body, at[1]);
            g.setTextAlign(left ? TextAlignment.LEFT : TextAlignment.RIGHT);
            g.fillText(pin.name(), left ? -body + 0.4 : body - 0.4, at[1]);
        }
    }

    private static void drawDip(GraphicsContext g, ComponentView component) {
        double body = 2 * GRID;
        double[] extent = dipBody(component.pins().size());
        g.strokeRect(-body, extent[0], 2 * body, extent[1] - extent[0]);
        g.strokeArc(-0.8, extent[0] - 0.8, 1.6, 1.6, 180, 180, ArcType.OPEN);
        g.setFont(Font.font(1.1));
        g.setTextBaseline(VPos.CENTER);
        for (PinView pin : component.pins()) {
            double[] at = dipPin(pin.number(), component.pins().size());
            if (at == null) {
                continue;
            }
            boolean left = at[0] < 0;
            lead(g, at[0], at[1], left ? -body : body, at[1]);
            g.setTextAlign(left ? TextAlignment.LEFT : TextAlignment.RIGHT);
            g.fillText(pin.name(), left ? -body + 0.4 : body - 0.4, at[1]);
        }
    }

    /** Draws reference and value text unrotated near the symbol at screen position (sx, sy). */
    static void drawLabels(GraphicsContext g, ComponentView component, double sx, double sy, double scale) {
        double[] half = halfExtents(component);
        g.setFont(Font.font(Math.max(9, Math.min(14, scale * 1.4))));
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.BOTTOM);
        double x = sx + half[0] * scale + 3;
        double y = sy - half[1] * scale + 2;
        if (component.kind().equals("ground") || component.kind().equals("power-rail")) {
            g.fillText(component.kind().equals("power-rail") ? value(component) : "", x, y + 4);
            return;
        }
        g.fillText(component.reference(), x, y + 4);
        g.setTextBaseline(VPos.TOP);
        g.fillText(value(component), x, y + 4);
    }

    static javafx.scene.paint.Color ledColor(String color) {
        return switch (color == null ? "red" : color) {
            case "yellow" -> javafx.scene.paint.Color.GOLD;
            case "green" -> javafx.scene.paint.Color.LIMEGREEN;
            case "blue" -> javafx.scene.paint.Color.DODGERBLUE;
            case "white" -> javafx.scene.paint.Color.WHITESMOKE;
            default -> javafx.scene.paint.Color.RED;
        };
    }

    private static void lead(GraphicsContext g, double x1, double y1, double x2, double y2) {
        g.strokeLine(x1, y1, x2, y2);
    }

    private static void arrowHead(GraphicsContext g, double[] from, double[] to) {
        double angle = Math.atan2(to[1] - from[1], to[0] - from[0]);
        double size = 1.1;
        double[] xs = {to[0], to[0] - size * Math.cos(angle - 0.45), to[0] - size * Math.cos(angle + 0.45)};
        double[] ys = {to[1], to[1] - size * Math.sin(angle - 0.45), to[1] - size * Math.sin(angle + 0.45)};
        g.fillPolygon(xs, ys, 3);
    }
}
