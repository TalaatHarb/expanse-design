package net.talaatharb.expanse.pcb;

import static net.talaatharb.expanse.pcb.SExpression.quote;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.talaatharb.expanse.domain.Design.Board;
import net.talaatharb.expanse.domain.Design.BoardText;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Net;
import net.talaatharb.expanse.domain.Design.Pad;
import net.talaatharb.expanse.domain.Design.Placement;
import net.talaatharb.expanse.domain.Design.Point;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Trace;
import net.talaatharb.expanse.domain.Design.Via;
import net.talaatharb.expanse.domain.Design.Zone;

/**
 * Writes a KiCad 8 board ({@code .kicad_pcb}, file version 20240108). KiCad uses millimetres with Y down, so board
 * Y is flipped about the outline height; the outline is a rectangle on Edge.Cuts from (0, 0) to (width, height).
 * Footprint and pad angles are counter-clockwise like ours.
 */
public final class KiCadExporter {
    public static final String VERSION = "20240108";

    public String export(Project project) {
        Board board = project.board();
        double h = board.heightMm();
        Map<UUID, Integer> netNumbers = new LinkedHashMap<>();
        Map<UUID, Net> nets = new HashMap<>();
        StringBuilder out = new StringBuilder();
        out.append("(kicad_pcb (version ").append(VERSION).append(") (generator \"expanse\") (generator_version \"1.0\")\n");
        out.append("  (general (thickness ").append(n(board.thicknessMm())).append(") (legacy_teardrops no))\n");
        out.append("  (paper \"A4\")\n");
        out.append("  (title_block (title ").append(quote(project.name())).append(") (rev \"")
                .append(project.revision()).append("\"))\n");
        out.append("""
                  (layers
                    (0 "F.Cu" signal)
                    (31 "B.Cu" signal)
                    (34 "B.Paste" user)
                    (35 "F.Paste" user)
                    (36 "B.SilkS" user "B.Silkscreen")
                    (37 "F.SilkS" user "F.Silkscreen")
                    (38 "B.Mask" user)
                    (39 "F.Mask" user)
                    (44 "Edge.Cuts" user)
                    (46 "B.CrtYd" user "B.Courtyard")
                    (47 "F.CrtYd" user "F.Courtyard")
                    (49 "F.Fab" user)
                  )
                """);
        out.append("  (setup (pad_to_mask_clearance ").append(n(FabricationExporter.MASK_EXPANSION_MM)).append("))\n");
        out.append("  (net 0 \"\")\n");
        for (Net net : project.nets()) {
            netNumbers.put(net.id(), netNumbers.size() + 1);
            nets.put(net.id(), net);
            out.append("  (net ").append(netNumbers.get(net.id())).append(' ').append(quote(net.name())).append(")\n");
        }
        Map<UUID, UUID> netOfPin = new HashMap<>();
        project.nets().forEach(net -> net.pinIds().forEach(pin -> netOfPin.put(pin, net.id())));
        for (Placement placement : board.placements()) {
            Component c = project.component(placement.componentId());
            var footprint = c.definition().footprint();
            int rot = placement.rotation();
            out.append("  (footprint ").append(quote("Expanse:" + footprint.name())).append(" (layer \"F.Cu\") (uuid \"")
                    .append(c.id()).append("\")\n");
            out.append("    (at ").append(n(placement.xMm())).append(' ').append(n(h - placement.yMm()))
                    .append(angle(rot)).append(")\n");
            double cw = footprint.courtyardWidthMm();
            double ch = footprint.courtyardHeightMm();
            out.append("    (property \"Reference\" ").append(quote(c.reference())).append(" (at 0 ")
                    .append(n(-(ch / 2 + FabricationExporter.REFERENCE_HEIGHT_MM * 0.8))).append(angle(rot))
                    .append(") (layer \"F.SilkS\") (uuid \"").append(derived(c.id(), "reference"))
                    .append("\") (effects (font (size 1 1) (thickness 0.15))))\n");
            out.append("    (property \"Value\" ").append(quote(FabricationExporter.value(c))).append(" (at 0 ")
                    .append(n(ch / 2 + 1)).append(angle(rot)).append(") (layer \"F.Fab\") (uuid \"")
                    .append(derived(c.id(), "value")).append("\") (effects (font (size 1 1) (thickness 0.15))))\n");
            if (cw > 0 && ch > 0) {
                for (String layer : List.of("F.SilkS", "F.CrtYd")) {
                    out.append("    (fp_rect (start ").append(n(-cw / 2)).append(' ').append(n(-ch / 2))
                            .append(") (end ").append(n(cw / 2)).append(' ').append(n(ch / 2)).append(") (stroke (width ")
                            .append(n(layer.equals("F.SilkS") ? FabricationExporter.SILK_WIDTH_MM : 0.05))
                            .append(") (type solid)) (fill none) (layer \"").append(layer).append("\") (uuid \"")
                            .append(derived(c.id(), layer)).append("\"))\n");
                }
                var legend = FootprintLegend.local(c.definition());
                for (int i = 1; i < legend.size(); i++) {
                    var stroke = legend.get(i);
                    for (int j = 0; j + 1 < stroke.size(); j++) {
                        out.append("    (fp_line (start ").append(n(stroke.get(j).xMm())).append(' ')
                                .append(n(-stroke.get(j).yMm())).append(") (end ").append(n(stroke.get(j + 1).xMm()))
                                .append(' ').append(n(-stroke.get(j + 1).yMm())).append(") (stroke (width ")
                                .append(n(FabricationExporter.SILK_WIDTH_MM)).append(") (type solid)) (layer \"F.SilkS\") (uuid \"")
                                .append(derived(c.id(), "legend" + i + "." + j)).append("\"))\n");
                    }
                }
            }
            for (Pad pad : footprint.pads()) {
                var pin = c.pins().stream().filter(p -> p.number().equals(pad.number())).findFirst().orElseThrow();
                UUID netId = netOfPin.get(pin.id());
                boolean th = pad.drillMm() > 0;
                out.append("    (pad ").append(quote(pad.number())).append(th ? " thru_hole rect" : " smd rect")
                        .append(" (at ").append(n(pad.xMm())).append(' ').append(n(-pad.yMm())).append(angle(rot))
                        .append(") (size ").append(n(pad.widthMm())).append(' ').append(n(pad.heightMm())).append(')');
                if (th) {
                    out.append(" (drill ").append(n(pad.drillMm())).append(") (layers \"*.Cu\" \"*.Mask\")");
                } else {
                    out.append(" (layers \"F.Cu\" \"F.Paste\" \"F.Mask\")");
                }
                if (netId != null) {
                    out.append(" (net ").append(netNumbers.get(netId)).append(' ').append(quote(nets.get(netId).name()))
                            .append(')');
                }
                out.append(" (uuid \"").append(derived(pin.id(), "pad")).append("\"))\n");
            }
            out.append("  )\n");
        }
        out.append("  (gr_rect (start 0 0) (end ").append(n(board.widthMm())).append(' ').append(n(h))
                .append(") (stroke (width ").append(n(FabricationExporter.EDGE_WIDTH_MM))
                .append(") (type default)) (fill none) (layer \"Edge.Cuts\") (uuid \"")
                .append(derived(project.id(), "outline")).append("\"))\n");
        for (BoardText text : board.texts()) {
            boolean bottom = text.layer().equals("bottom");
            double thickness = StrokeFont.strokeWidth(text.heightMm());
            out.append("  (gr_text ").append(quote(text.text())).append(" (at ").append(n(text.xMm())).append(' ')
                    .append(n(h - text.yMm())).append(angle(text.rotation())).append(") (layer \"")
                    .append(bottom ? "B.SilkS" : "F.SilkS").append("\") (uuid \"").append(text.id())
                    .append("\")\n    (effects (font (size ").append(n(text.heightMm())).append(' ')
                    .append(n(text.heightMm())).append(") (thickness ").append(n(thickness)).append("))")
                    .append(bottom ? " (justify mirror)" : "").append("))\n");
        }
        for (Trace trace : board.traces()) {
            List<Point> points = trace.points();
            for (int i = 1; i < points.size(); i++) {
                Point a = points.get(i - 1);
                Point b = points.get(i);
                out.append("  (segment (start ").append(n(a.xMm())).append(' ').append(n(h - a.yMm()))
                        .append(") (end ").append(n(b.xMm())).append(' ').append(n(h - b.yMm())).append(") (width ")
                        .append(n(trace.widthMm())).append(") (layer \"").append(copper(trace.layer()))
                        .append("\") (net ").append(netNumbers.get(trace.netId())).append(") (uuid \"")
                        .append(i == 1 ? trace.id() : derived(trace.id(), "segment" + i)).append("\"))\n");
            }
        }
        for (Via via : board.vias()) {
            out.append("  (via (at ").append(n(via.xMm())).append(' ').append(n(h - via.yMm())).append(") (size ")
                    .append(n(via.diameterMm())).append(") (drill ").append(n(via.drillMm()))
                    .append(") (layers \"F.Cu\" \"B.Cu\") (net ").append(netNumbers.get(via.netId()))
                    .append(") (uuid \"").append(via.id()).append("\"))\n");
        }
        for (Zone zone : board.zones()) {
            out.append("  (zone (net ").append(netNumbers.get(zone.netId())).append(") (net_name ")
                    .append(quote(nets.get(zone.netId()).name())).append(") (layer \"").append(copper(zone.layer()))
                    .append("\") (uuid \"").append(zone.id()).append("\") (hatch edge 0.5)\n")
                    .append("    (connect_pads (clearance ").append(n(zone.clearanceMm())).append("))")
                    .append(" (min_thickness 0.25) (filled_areas_thickness no)\n")
                    .append("    (fill (thermal_gap 0.5) (thermal_bridge_width 0.5))\n    (polygon (pts");
            for (Point p : zone.outline()) {
                out.append(" (xy ").append(n(p.xMm())).append(' ').append(n(h - p.yMm())).append(')');
            }
            out.append("))\n  )\n");
        }
        out.append(")\n");
        return out.toString();
    }

    static String copper(String layer) {
        return "bottom".equals(layer) ? "B.Cu" : "F.Cu";
    }

    private static String angle(int rotation) {
        return rotation == 0 ? "" : " " + rotation;
    }

    static UUID derived(UUID id, String purpose) {
        return UUID.nameUUIDFromBytes((id + "/" + purpose).getBytes(StandardCharsets.UTF_8));
    }

    static String n(double value) {
        String text = String.format(Locale.ROOT, "%.6f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
        return text.equals("-0") ? "0" : text;
    }
}
