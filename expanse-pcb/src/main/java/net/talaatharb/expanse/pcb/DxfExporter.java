package net.talaatharb.expanse.pcb;

import java.util.List;
import java.util.Locale;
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
 * ASCII DXF (AutoCAD R12, AC1009) of the board in millimetres, Y up, for mechanical CAD and laser/CNC tools. Layers:
 * EDGE (outline), F_CU / B_CU (traces as wide polylines, pads and zone fills as solids, vias as circles), F_SILK /
 * B_SILK (courtyards, references and texts as stroked polylines) and DRILL (hole circles).
 */
public final class DxfExporter {
    public static final List<String> LAYERS = List.of("EDGE", "F_CU", "B_CU", "F_SILK", "B_SILK", "DRILL");
    private static final int[] COLORS = {2, 1, 5, 7, 6, 3};

    public String export(Project project) {
        Board board = project.board();
        StringBuilder out = new StringBuilder();
        pair(out, 0, "SECTION");
        pair(out, 2, "HEADER");
        pair(out, 9, "$ACADVER");
        pair(out, 1, "AC1009");
        pair(out, 9, "$INSUNITS");
        pair(out, 70, "4");
        pair(out, 9, "$EXTMIN");
        xyz(out, 0, 0, 0);
        pair(out, 9, "$EXTMAX");
        xyz(out, 0, board.widthMm(), board.heightMm());
        pair(out, 0, "ENDSEC");
        pair(out, 0, "SECTION");
        pair(out, 2, "TABLES");
        pair(out, 0, "TABLE");
        pair(out, 2, "LTYPE");
        pair(out, 70, "1");
        pair(out, 0, "LTYPE");
        pair(out, 2, "CONTINUOUS");
        pair(out, 70, "0");
        pair(out, 3, "Solid line");
        pair(out, 72, "65");
        pair(out, 73, "0");
        pair(out, 40, "0.0");
        pair(out, 0, "ENDTAB");
        pair(out, 0, "TABLE");
        pair(out, 2, "LAYER");
        pair(out, 70, Integer.toString(LAYERS.size()));
        for (int i = 0; i < LAYERS.size(); i++) {
            pair(out, 0, "LAYER");
            pair(out, 2, LAYERS.get(i));
            pair(out, 70, "0");
            pair(out, 62, Integer.toString(COLORS[i]));
            pair(out, 6, "CONTINUOUS");
        }
        pair(out, 0, "ENDTAB");
        pair(out, 0, "ENDSEC");
        pair(out, 0, "SECTION");
        pair(out, 2, "ENTITIES");
        polyline(out, "EDGE", List.of(new Point(0, 0), new Point(board.widthMm(), 0),
                new Point(board.widthMm(), board.heightMm()), new Point(0, board.heightMm())), true,
                FabricationExporter.EDGE_WIDTH_MM);
        for (ZoneFill fill : new ZoneFiller().fill(project)) {
            for (FillRect r : fill.rects()) {
                solid(out, layer(fill.layer()), r.xMm(), r.yMm(), r.xMm() + r.widthMm(), r.yMm() + r.heightMm());
            }
        }
        for (Trace trace : board.traces()) {
            polyline(out, layer(trace.layer()), trace.points(), false, trace.widthMm());
        }
        List<PlacedPad> pads = PcbGeometry.pads(project);
        for (PlacedPad pad : pads) {
            for (String side : List.of("top", "bottom")) {
                if (pad.onLayer(side)) {
                    solid(out, layer(side), pad.xMm() - pad.widthMm() / 2, pad.yMm() - pad.heightMm() / 2,
                            pad.xMm() + pad.widthMm() / 2, pad.yMm() + pad.heightMm() / 2);
                }
            }
            if (pad.drillMm() > 0) {
                circle(out, "DRILL", pad.xMm(), pad.yMm(), pad.drillMm() / 2);
            }
        }
        for (Via via : board.vias()) {
            circle(out, "F_CU", via.xMm(), via.yMm(), via.diameterMm() / 2);
            circle(out, "B_CU", via.xMm(), via.yMm(), via.diameterMm() / 2);
            circle(out, "DRILL", via.xMm(), via.yMm(), via.drillMm() / 2);
        }
        for (Placement placement : board.placements()) {
            Component component = project.component(placement.componentId());
            Rect r = PcbGeometry.courtyard(component, placement);
            if (r.width() > 0 && r.height() > 0) {
                double y1 = r.centerY() + r.height() / 2;
                for (List<Point> stroke : FootprintLegend.strokes(component, placement)) {
                    polyline(out, "F_SILK", stroke, false, FabricationExporter.SILK_WIDTH_MM);
                }
                strokes(out, "F_SILK", StrokeFont.strokes(component.reference(), r.centerX(),
                        y1 + FabricationExporter.REFERENCE_HEIGHT_MM * 0.8, FabricationExporter.REFERENCE_HEIGHT_MM,
                        0, false), StrokeFont.strokeWidth(FabricationExporter.REFERENCE_HEIGHT_MM));
            }
        }
        for (BoardText text : board.texts()) {
            strokes(out, text.layer().equals("bottom") ? "B_SILK" : "F_SILK", StrokeFont.strokes(text),
                    StrokeFont.strokeWidth(text.heightMm()));
        }
        pair(out, 0, "ENDSEC");
        pair(out, 0, "EOF");
        return out.toString();
    }

    private static String layer(String side) {
        return "bottom".equals(side) ? "B_CU" : "F_CU";
    }

    private static void strokes(StringBuilder out, String layer, List<List<Point>> strokes, double width) {
        for (List<Point> stroke : strokes) {
            if (stroke.size() >= 2) {
                polyline(out, layer, stroke, false, width);
            }
        }
    }

    private static void polyline(StringBuilder out, String layer, List<Point> points, boolean closed, double width) {
        pair(out, 0, "POLYLINE");
        pair(out, 8, layer);
        pair(out, 66, "1");
        xyz(out, 0, 0, 0);
        pair(out, 70, closed ? "1" : "0");
        pair(out, 40, n(width));
        pair(out, 41, n(width));
        for (Point p : points) {
            pair(out, 0, "VERTEX");
            pair(out, 8, layer);
            xyz(out, 0, p.xMm(), p.yMm());
        }
        pair(out, 0, "SEQEND");
        pair(out, 8, layer);
    }

    /** A filled quadrilateral; DXF orders the corners in a Z pattern. */
    private static void solid(StringBuilder out, String layer, double x0, double y0, double x1, double y1) {
        pair(out, 0, "SOLID");
        pair(out, 8, layer);
        xyz(out, 0, x0, y0);
        xyz(out, 1, x1, y0);
        xyz(out, 2, x0, y1);
        xyz(out, 3, x1, y1);
    }

    private static void circle(StringBuilder out, String layer, double x, double y, double radius) {
        pair(out, 0, "CIRCLE");
        pair(out, 8, layer);
        xyz(out, 0, x, y);
        pair(out, 40, n(radius));
    }

    private static void xyz(StringBuilder out, int index, double x, double y) {
        pair(out, 10 + index, n(x));
        pair(out, 20 + index, n(y));
        pair(out, 30 + index, "0.0");
    }

    private static void pair(StringBuilder out, int code, String value) {
        out.append(code).append('\n').append(value).append('\n');
    }

    private static String n(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }
}
