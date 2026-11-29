package net.talaatharb.expanse.pcb;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Definition;
import net.talaatharb.expanse.domain.Design.Pad;
import net.talaatharb.expanse.domain.Design.Placement;
import net.talaatharb.expanse.domain.Design.Point;

/**
 * Silkscreen legend of a footprint: the courtyard outline followed by body graphics (axial body with leads, round
 * body outline, D-shaped TO-92 outline, DIP notch, cathode band, polarity and pin-1 marks, switch actuator).
 * Graphics that would come closer than {@link #PAD_CLEARANCE_MM} to a pad are left out, so custom parts with odd
 * footprints degrade to the courtyard outline instead of printing ink on copper.
 */
public final class FootprintLegend {
    public static final double PAD_CLEARANCE_MM = 0.2;
    private static final double MARGIN = PAD_CLEARANCE_MM + FabricationExporter.SILK_WIDTH_MM / 2;

    private FootprintLegend() {
    }

    /** Board-space polylines of a placed component; the first polyline is the courtyard outline. */
    public static List<List<Point>> strokes(Component component, Placement placement) {
        List<List<Point>> board = new ArrayList<>();
        for (List<Point> stroke : local(component.definition())) {
            board.add(stroke.stream().map(p -> {
                double[] r = PcbGeometry.rotate(p.xMm(), p.yMm(), placement.rotation());
                return new Point(placement.xMm() + r[0], placement.yMm() + r[1]);
            }).toList());
        }
        return board;
    }

    /** Footprint-local polylines (millimetres, Y up, unrotated); empty for virtual parts. */
    public static List<List<Point>> local(Definition definition) {
        var footprint = definition.footprint();
        double cw = footprint.courtyardWidthMm() / 2;
        double ch = footprint.courtyardHeightMm() / 2;
        if (footprint.pads().isEmpty() || cw <= 0 || ch <= 0) {
            return List.of();
        }
        List<Pad> pads = footprint.pads();
        List<List<Point>> marks = new ArrayList<>();
        var body = definition.body();
        String kind = definition.kind();
        boolean toThreeLegs = footprint.name().startsWith("TO-92");
        switch (body.shape()) {
            case "axial" -> axial(pads, body.widthMm() / 2, body.depthMm() / 2, kind, marks);
            case "cylinder" -> {
                double limit = Math.min(cw, ch) - 0.05;
                for (double r = body.widthMm() / 2; r <= limit + 1e-9; r += 0.1) {
                    var circle = arc(0, 0, r, 0, 360);
                    if (clear(circle, pads)) {
                        marks.add(circle);
                        break;
                    }
                }
            }
            case "box" -> {
                double bw = body.widthMm() / 2;
                double bd = body.depthMm() / 2;
                boolean nearCourtyard = cw - bw < 0.6 && ch - bd < 0.6;
                if (!toThreeLegs && bw > 0 && bd > 0 && bw <= cw && bd <= ch && !nearCourtyard) {
                    marks.add(rect(-bw, -bd, bw, bd));
                }
            }
            default -> {
            }
        }
        if (footprint.name().startsWith("TO-220")) {
            double x = cw - 0.15;
            double y = ch - 0.15;
            marks.add(rect(-x, -y, x, y));
            marks.add(List.of(new Point(-x, y - 0.8), new Point(x, y - 0.8)));
        }
        if (toThreeLegs) {
            double r = Math.min(2.25, Math.min(cw, ch));
            double flat = -0.65 * r;
            double start = Math.toDegrees(Math.asin(flat / r));
            List<Point> outline = new ArrayList<>(arc(0, 0, r, start, 180 - start));
            outline.add(outline.getFirst());
            marks.add(outline);
        }
        if (footprint.name().startsWith("DIP")) {
            marks.add(arc(0, ch, 1, 180, 360));
        }
        if (kind.equals("switch") || kind.equals("push-button")) {
            double inner = pads.stream().mapToDouble(p -> Math.abs(p.xMm()) - p.widthMm() / 2).min().orElse(0);
            double r = Math.min(1.75, inner - 0.45);
            if (r > 0.4) {
                marks.add(arc(0, 0, r, 0, 360));
            }
        }
        boolean polarised = definition.pins().stream().anyMatch(p -> p.number().equals("1")
                && (p.name().equals("+") || kind.equals("led")));
        Pad first = pads.stream().filter(p -> p.number().equals("1")).findFirst().orElse(null);
        if (polarised && first != null) {
            double size = 0.7;
            double x = Math.signum(first.xMm() == 0 ? -1 : first.xMm()) * (cw - size / 2 - 0.15);
            double y = ch - size / 2 - 0.15;
            if (!kind.equals("led")) {
                x = first.xMm();
                y = Math.min(ch - size / 2 - 0.15, first.yMm() + first.heightMm() / 2 + MARGIN + size / 2);
            }
            marks.add(List.of(new Point(x - size / 2, y), new Point(x + size / 2, y)));
            marks.add(List.of(new Point(x, y - size / 2), new Point(x, y + size / 2)));
        }
        if (pads.size() >= 3 && first != null && !toThreeLegs) {
            double x = Math.signum(first.xMm() == 0 ? -1 : first.xMm()) * (cw - 0.7);
            double y = Math.signum(first.yMm() == 0 ? 1 : first.yMm()) * (ch - 0.7);
            marks.add(arc(x, y, 0.25, 0, 360));
        }
        List<List<Point>> result = new ArrayList<>();
        result.add(rect(-cw, -ch, cw, ch));
        marks.stream().filter(m -> clear(m, pads)).forEach(result::add);
        return List.copyOf(result);
    }

    /** Body rectangle between the pads, leads out to the pads and a cathode band for diodes. */
    private static void axial(List<Pad> pads, double halfLength, double halfDepth, String kind,
                              List<List<Point>> marks) {
        List<Pad> inline = pads.stream().filter(p -> Math.abs(p.yMm()) < 1e-6)
                .sorted(Comparator.comparingDouble(Pad::xMm)).toList();
        if (inline.size() != 2 || halfDepth <= 0) {
            return;
        }
        Pad left = inline.getFirst();
        Pad right = inline.getLast();
        double leftEdge = left.xMm() + left.widthMm() / 2 + MARGIN + 0.1;
        double rightEdge = right.xMm() - right.widthMm() / 2 - MARGIN - 0.1;
        double centre = (left.xMm() + right.xMm()) / 2;
        double half = Math.min(halfLength, Math.min(centre - leftEdge, rightEdge - centre));
        if (half < 0.5) {
            return;
        }
        marks.add(rect(centre - half, -halfDepth, centre + half, halfDepth));
        if (leftEdge < centre - half - 0.2) {
            marks.add(List.of(new Point(leftEdge, 0), new Point(centre - half, 0)));
        }
        if (rightEdge > centre + half + 0.2) {
            marks.add(List.of(new Point(centre + half, 0), new Point(rightEdge, 0)));
        }
        if (kind.equals("diode") || kind.equals("zener")) {
            double sign = pads.stream().filter(p -> p.number().equals("2")).findFirst()
                    .map(p -> Math.signum(p.xMm() - centre)).orElse(1.0);
            for (double offset : new double[]{0.45, 0.7}) {
                double x = centre + sign * (half - offset);
                marks.add(List.of(new Point(x, -halfDepth), new Point(x, halfDepth)));
            }
        }
    }

    private static List<Point> rect(double x0, double y0, double x1, double y1) {
        return List.of(new Point(x0, y0), new Point(x1, y0), new Point(x1, y1), new Point(x0, y1), new Point(x0, y0));
    }

    /** Counter-clockwise arc from {@code from} to {@code to} degrees, at most 10 degrees per chord. */
    static List<Point> arc(double cx, double cy, double r, double from, double to) {
        int steps = Math.max(4, (int) Math.ceil(Math.abs(to - from) / 10));
        List<Point> points = new ArrayList<>(steps + 1);
        for (int i = 0; i <= steps; i++) {
            double a = Math.toRadians(from + (to - from) * i / steps);
            points.add(new Point(round(cx + r * Math.cos(a)), round(cy + r * Math.sin(a))));
        }
        return points;
    }

    private static double round(double value) {
        return Math.round(value * 1e6) / 1e6;
    }

    private static boolean clear(List<Point> stroke, List<Pad> pads) {
        for (Pad pad : pads) {
            var rect = new PcbGeometry.Rect(pad.xMm(), pad.yMm(), pad.widthMm(), pad.heightMm());
            for (int i = 0; i + 1 < stroke.size(); i++) {
                if (PcbGeometry.segmentToRect(stroke.get(i), stroke.get(i + 1), rect) < MARGIN) {
                    return false;
                }
            }
            if (stroke.size() == 1 && PcbGeometry.pointToRect(stroke.getFirst().xMm(), stroke.getFirst().yMm(),
                    rect) < MARGIN) {
                return false;
            }
        }
        return true;
    }
}
