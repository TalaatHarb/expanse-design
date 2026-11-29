package net.talaatharb.expanse.pcb;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.talaatharb.expanse.domain.Design.Board;
import net.talaatharb.expanse.domain.Design.BoardText;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Placement;
import net.talaatharb.expanse.domain.Design.Point;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Trace;
import net.talaatharb.expanse.domain.Design.Via;
import net.talaatharb.expanse.pcb.PcbGeometry.PlacedPad;
import net.talaatharb.expanse.pcb.PcbGeometry.Rect;
import net.talaatharb.expanse.pcb.ZoneFiller.FillRect;
import net.talaatharb.expanse.pcb.ZoneFiller.ZoneFill;

/**
 * 1:1 printable artwork of selected board layers for home etching (toner transfer, photoresist). Shapes are emitted
 * in paper millimetres (origin top-left, Y down) with the board placed inside a margin, optionally mirrored
 * left-right. "Ink" shapes are printed; "clear" shapes (drill centres) are knocked out of the ink. In negative mode
 * the board area is filled with ink and copper becomes clear.
 */
public final class ArtworkRenderer {
    public static final List<String> LAYERS = List.of("top-copper", "bottom-copper", "top-silk", "bottom-silk",
            "outline");
    public static final double DEFAULT_MARGIN_MM = 5;
    /** Drill marks are shrunk so the copper ring survives and the hole centres a punch or small bit. */
    public static final double DRILL_MARK_RATIO = 0.6;

    public record Options(List<String> layers, boolean mirror, boolean negative, boolean drillHoles,
                          double marginMm) {
        public Options {
            if (layers == null || layers.isEmpty()) {
                throw new IllegalArgumentException("Select at least one layer: " + LAYERS);
            }
            for (String layer : layers) {
                if (!LAYERS.contains(layer)) {
                    throw new IllegalArgumentException("Unknown artwork layer '" + layer + "', expected one of "
                            + LAYERS);
                }
            }
            layers = List.copyOf(new LinkedHashSet<>(layers));
            if (!(marginMm >= 0 && marginMm <= 50)) {
                throw new IllegalArgumentException("Margin must be between 0 and 50 mm");
            }
        }
    }

    /** kind: rect (x/y top-left, width/height), circle (x/y centre, width = diameter), line (stroke of points). */
    public record Shape(String kind, boolean clear, double xMm, double yMm, double widthMm, double heightMm,
                        List<double[]> points) {
    }

    public record Artwork(double widthMm, double heightMm, double boardXMm, double boardYMm, double boardWidthMm,
                          double boardHeightMm, Options options, List<Shape> shapes, String svg) {
    }

    public Artwork render(Project project, Options options) {
        Board board = project.board();
        double margin = options.marginMm();
        var paper = new Paper(board, margin, options.mirror());
        Set<String> layers = Set.copyOf(options.layers());
        boolean negative = options.negative();
        List<Shape> shapes = new ArrayList<>();
        if (negative) {
            shapes.add(new Shape("rect", false, margin, margin, board.widthMm(), board.heightMm(), List.of()));
        }
        List<PlacedPad> pads = PcbGeometry.pads(project);
        List<ZoneFill> fills = layers.contains("top-copper") || layers.contains("bottom-copper")
                ? new ZoneFiller().fill(project) : List.of();
        for (String side : List.of("top", "bottom")) {
            if (layers.contains(side + "-copper")) {
                copper(project, pads, fills, side, paper, negative, shapes);
            }
        }
        for (String side : List.of("top", "bottom")) {
            if (layers.contains(side + "-silk")) {
                silk(project, side, paper, negative, shapes);
            }
        }
        if (layers.contains("outline")) {
            shapes.add(paper.line(List.of(new Point(0, 0), new Point(board.widthMm(), 0),
                    new Point(board.widthMm(), board.heightMm()), new Point(0, board.heightMm()), new Point(0, 0)),
                    FabricationExporter.EDGE_WIDTH_MM * 2, negative));
        }
        if (options.drillHoles() && (layers.contains("top-copper") || layers.contains("bottom-copper"))) {
            for (PlacedPad pad : pads) {
                if (pad.drillMm() > 0) {
                    shapes.add(paper.circle(pad.xMm(), pad.yMm(), pad.drillMm() * DRILL_MARK_RATIO, !negative));
                }
            }
            for (Via via : board.vias()) {
                shapes.add(paper.circle(via.xMm(), via.yMm(), via.drillMm() * DRILL_MARK_RATIO, !negative));
            }
        }
        double width = board.widthMm() + 2 * margin;
        double height = board.heightMm() + 2 * margin;
        List<Shape> result = List.copyOf(shapes);
        return new Artwork(width, height, margin, margin, board.widthMm(), board.heightMm(), options, result,
                svg(project.name(), width, height, result));
    }

    private static void copper(Project project, List<PlacedPad> pads, List<ZoneFill> fills, String side, Paper paper,
                               boolean negative, List<Shape> shapes) {
        for (ZoneFill fill : fills) {
            if (fill.layer().equals(side)) {
                for (FillRect r : fill.rects()) {
                    shapes.add(paper.rect(r.xMm() + r.widthMm() / 2, r.yMm() + r.heightMm() / 2, r.widthMm(),
                            r.heightMm(), negative));
                }
            }
        }
        for (Trace trace : project.board().traces()) {
            if (trace.layer().equals(side)) {
                shapes.add(paper.line(trace.points(), trace.widthMm(), negative));
            }
        }
        for (PlacedPad pad : pads) {
            if (pad.onLayer(side)) {
                shapes.add(paper.rect(pad.xMm(), pad.yMm(), pad.widthMm(), pad.heightMm(), negative));
            }
        }
        for (Via via : project.board().vias()) {
            shapes.add(paper.circle(via.xMm(), via.yMm(), via.diameterMm(), negative));
        }
    }

    private static void silk(Project project, String side, Paper paper, boolean negative, List<Shape> shapes) {
        double width = FabricationExporter.SILK_WIDTH_MM;
        if ("top".equals(side)) {
            for (Placement placement : project.board().placements()) {
                Component component = project.component(placement.componentId());
                Rect r = PcbGeometry.courtyard(component, placement);
                if (r.width() > 0 && r.height() > 0) {
                    double x0 = r.centerX() - r.width() / 2;
                    double y0 = r.centerY() - r.height() / 2;
                    double x1 = r.centerX() + r.width() / 2;
                    double y1 = r.centerY() + r.height() / 2;
                    shapes.add(paper.line(List.of(new Point(x0, y0), new Point(x1, y0), new Point(x1, y1),
                            new Point(x0, y1), new Point(x0, y0)), width, negative));
                    double h = FabricationExporter.REFERENCE_HEIGHT_MM;
                    for (List<Point> stroke : StrokeFont.strokes(component.reference(), r.centerX(),
                            y1 + h * 0.8, h, 0, false)) {
                        shapes.add(paper.line(stroke, StrokeFont.strokeWidth(h), negative));
                    }
                }
            }
        }
        for (BoardText text : project.board().texts()) {
            if (text.layer().equals(side)) {
                for (List<Point> stroke : StrokeFont.strokes(text)) {
                    shapes.add(paper.line(stroke, StrokeFont.strokeWidth(text.heightMm()), negative));
                }
            }
        }
    }

    /** Maps board millimetres (Y up) to paper millimetres (Y down) inside the margin, mirrored when requested. */
    private record Paper(Board board, double margin, boolean mirror) {
        double x(double boardX) {
            return margin + (mirror ? board.widthMm() - boardX : boardX);
        }

        double y(double boardY) {
            return margin + board.heightMm() - boardY;
        }

        Shape rect(double cx, double cy, double w, double h, boolean clear) {
            return new Shape("rect", clear, x(cx) - w / 2, y(cy) - h / 2, w, h, List.of());
        }

        Shape circle(double cx, double cy, double d, boolean clear) {
            return new Shape("circle", clear, x(cx), y(cy), d, d, List.of());
        }

        Shape line(List<Point> points, double width, boolean clear) {
            return new Shape("line", clear, 0, 0, width, 0,
                    points.stream().map(p -> new double[] {x(p.xMm()), y(p.yMm())}).toList());
        }
    }

    static String svg(String title, double width, double height, List<Shape> shapes) {
        var out = new StringBuilder();
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
                .append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(n(width))
                .append("mm\" height=\"").append(n(height)).append("mm\" viewBox=\"0 0 ").append(n(width))
                .append(' ').append(n(height)).append("\">\n")
                .append("<title>").append(escape(title)).append(" artwork (1:1)</title>\n")
                .append("<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/>\n");
        for (Shape s : shapes) {
            String colour = s.clear() ? "#fff" : "#000";
            switch (s.kind()) {
                case "rect" -> out.append("<rect x=\"").append(n(s.xMm())).append("\" y=\"").append(n(s.yMm()))
                        .append("\" width=\"").append(n(s.widthMm())).append("\" height=\"").append(n(s.heightMm()))
                        .append("\" fill=\"").append(colour).append("\"/>\n");
                case "circle" -> out.append("<circle cx=\"").append(n(s.xMm())).append("\" cy=\"")
                        .append(n(s.yMm())).append("\" r=\"").append(n(s.widthMm() / 2)).append("\" fill=\"")
                        .append(colour).append("\"/>\n");
                default -> {
                    out.append("<polyline fill=\"none\" stroke=\"").append(colour).append("\" stroke-width=\"")
                            .append(n(s.widthMm())).append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\" "
                                    + "points=\"");
                    for (int i = 0; i < s.points().size(); i++) {
                        double[] p = s.points().get(i);
                        out.append(i == 0 ? "" : " ").append(n(p[0])).append(',').append(n(p[1]));
                    }
                    out.append("\"/>\n");
                }
            }
        }
        return out.append("</svg>\n").toString();
    }

    private static String n(double value) {
        String text = String.format(Locale.ROOT, "%.4f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
        return "-0".equals(text) ? "0" : text;
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
