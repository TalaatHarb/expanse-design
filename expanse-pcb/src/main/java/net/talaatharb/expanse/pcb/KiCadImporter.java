package net.talaatharb.expanse.pcb;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.talaatharb.expanse.domain.Design.Board;
import net.talaatharb.expanse.domain.Design.BoardText;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Net;
import net.talaatharb.expanse.domain.Design.Placement;
import net.talaatharb.expanse.domain.Design.Point;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Trace;
import net.talaatharb.expanse.domain.Design.Via;
import net.talaatharb.expanse.domain.Design.Zone;
import net.talaatharb.expanse.domain.DesignException;

/**
 * Applies the layout of a KiCad board ({@code .kicad_pcb}, KiCad 6 to 9) to an existing project: footprints are
 * matched to components by reference and copper to nets by name. The board outline is the bounding box of the
 * Edge.Cuts graphics; copper on inner layers, keepouts and other unsupported items are reported as warnings. The
 * schematic is left untouched.
 */
public final class KiCadImporter {
    public static final int MAX_CHARS = 20_000_000;
    private static final double JOIN_TOLERANCE_MM = 1e-4;
    private static final Set<String> METADATA = Set.of("version", "generator", "generator_version", "general",
            "paper", "title_block", "layers", "setup", "net", "net_class", "property", "embedded_fonts", "group",
            "page", "host");

    public record Result(Project project, List<String> warnings, int placements, int traces, int vias, int zones,
                         int texts) {
        public Result {
            warnings = List.copyOf(warnings);
        }
    }

    public Result apply(Project project, String content) {
        if (content == null || content.isBlank()) {
            throw new DesignException("KICAD_INVALID", "The KiCad board is empty");
        }
        if (content.length() > MAX_CHARS) {
            throw new DesignException("KICAD_INVALID", "The KiCad board is larger than 20 MB");
        }
        SExpression root;
        try {
            root = SExpression.parse(content);
        } catch (IllegalArgumentException e) {
            throw new DesignException("KICAD_INVALID", "Not a KiCad board: " + e.getMessage());
        }
        if (!root.name().equals("kicad_pcb")) {
            throw new DesignException("KICAD_INVALID", "Not a KiCad board: the file must start with (kicad_pcb");
        }
        return new Run(project, root).run();
    }

    private static final class Run {
        private final Project project;
        private final SExpression root;
        private final Board current;
        private final List<String> warnings = new ArrayList<>();
        private final Map<String, String> netNameByNumber = new HashMap<>();
        private final Map<String, Net> netsByName = new HashMap<>();
        private final Map<String, Integer> ignored = new TreeMap<>();
        private final Set<UUID> used = new HashSet<>();
        private final Set<UUID> taken = new HashSet<>();
        private final Set<String> unknownNets = new java.util.TreeSet<>();
        private double originX;
        private double originY;

        Run(Project project, SExpression root) {
            this.project = project;
            this.root = root;
            this.current = project.board();
            project.nets().forEach(net -> netsByName.putIfAbsent(net.name(), net));
            taken.add(project.id());
            project.sheets().forEach(sheet -> taken.add(sheet.id()));
            for (Component c : project.components()) {
                taken.add(c.id());
                c.pins().forEach(pin -> taken.add(pin.id()));
            }
            for (Net net : project.nets()) {
                taken.add(net.id());
                net.wires().forEach(wire -> taken.add(wire.id()));
                net.labels().forEach(label -> taken.add(label.id()));
            }
            project.nets().forEach(net -> netsByName.putIfAbsent(net.name().toLowerCase(java.util.Locale.ROOT), net));
        }

        Result run() {
            for (SExpression net : root.children("net")) {
                if (net.text(1) != null && net.text(2) != null) {
                    netNameByNumber.put(net.text(1), net.text(2));
                }
            }
            double width = current.widthMm();
            double height = current.heightMm();
            double[] bounds = outline();
            if (bounds == null) {
                warnings.add("No Edge.Cuts outline found; kept the board size and used (0, " + KiCadExporter.n(height)
                        + ") as the lower-left corner");
                originX = 0;
                originY = height;
            } else {
                originX = bounds[0];
                originY = bounds[3];
                width = round(bounds[2] - bounds[0]);
                height = round(bounds[3] - bounds[1]);
            }
            double thickness = root.child("general").flatMap(g -> g.child("thickness"))
                    .map(t -> t.number(1, current.thicknessMm())).orElse(current.thicknessMm());
            List<Placement> placements = placements();
            List<Via> vias = vias();
            List<Trace> traces = traces(placements, vias);
            List<Zone> zones = zones();
            List<BoardText> texts = texts();
            for (SExpression item : root.items().subList(1, root.items().size())) {
                String name = item.name();
                if (item.isList() && !METADATA.contains(name) && !List.of("footprint", "module", "segment", "arc",
                        "via", "zone", "gr_text").contains(name) && !isEdge(item)) {
                    ignored.merge(name, 1, Integer::sum);
                }
            }
            if (!unknownNets.isEmpty()) {
                warnings.add("Skipped copper on nets missing from the schematic: " + String.join(", ", unknownNets));
            }
            if (!ignored.isEmpty()) {
                List<String> parts = new ArrayList<>();
                ignored.forEach((name, count) -> parts.add(count + " " + name));
                warnings.add("Ignored unsupported items: " + String.join(", ", parts));
            }
            Board board;
            try {
                board = new Board(width, height, thickness, current.clearanceMm(), placements, traces, vias, zones,
                        texts.size() > 500 ? texts.subList(0, 500) : texts);
            } catch (DesignException e) {
                throw new DesignException("KICAD_INVALID", "The imported board is not valid: " + e.getMessage());
            }
            if (texts.size() > 500) {
                warnings.add("Kept the first 500 of " + texts.size() + " silkscreen texts");
            }
            Project next;
            try {
                next = project.withBoard(board);
            } catch (DesignException e) {
                throw new DesignException("KICAD_INVALID", "The imported board is not valid: " + e.getMessage());
            }
            return new Result(next, warnings, placements.size(), traces.size(), vias.size(), zones.size(),
                    board.texts().size());
        }

        private boolean isEdge(SExpression item) {
            return item.name().startsWith("gr_") && layer(item).equals("Edge.Cuts");
        }

        /** Bounding box {minX, minY, maxX, maxY} of the Edge.Cuts graphics in KiCad coordinates. */
        private double[] outline() {
            double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            boolean found = false;
            for (SExpression item : root.items()) {
                if (!item.isList() || !isEdge(item)) {
                    continue;
                }
                List<double[]> points = new ArrayList<>();
                for (String key : List.of("start", "end", "mid", "center")) {
                    item.child(key).ifPresent(p -> points.add(new double[]{p.number(1, 0), p.number(2, 0)}));
                }
                item.child("pts").ifPresent(pts -> pts.children("xy")
                        .forEach(p -> points.add(new double[]{p.number(1, 0), p.number(2, 0)})));
                if (item.name().equals("gr_circle") && points.size() == 2) {
                    double r = Math.hypot(points.get(1)[0] - points.get(0)[0], points.get(1)[1] - points.get(0)[1]);
                    double[] c = points.getFirst();
                    points.clear();
                    points.add(new double[]{c[0] - r, c[1] - r});
                    points.add(new double[]{c[0] + r, c[1] + r});
                }
                for (double[] p : points) {
                    b[0] = Math.min(b[0], p[0]);
                    b[1] = Math.min(b[1], p[1]);
                    b[2] = Math.max(b[2], p[0]);
                    b[3] = Math.max(b[3], p[1]);
                    found = true;
                }
            }
            return found && b[2] > b[0] && b[3] > b[1] ? b : null;
        }

        private double x(double kicadX) {
            return round(kicadX - originX);
        }

        private double y(double kicadY) {
            return round(originY - kicadY);
        }

        /** Rounds to KiCad's 1 nm resolution, removing the noise of the origin shift. */
        private static double round(double mm) {
            return Math.round(mm * 1e6) / 1e6;
        }

        private List<Placement> placements() {
            Map<UUID, Placement> placed = new LinkedHashMap<>();
            Set<String> unknown = new java.util.TreeSet<>();
            for (SExpression fp : root.items()) {
                if (!fp.isList() || !(fp.name().equals("footprint") || fp.name().equals("module"))) {
                    continue;
                }
                String reference = reference(fp);
                if (reference == null) {
                    warnings.add("Skipped a footprint without a reference");
                    continue;
                }
                Optional<Component> component = project.components().stream()
                        .filter(c -> c.reference().equals(reference)).findFirst();
                if (component.isEmpty()) {
                    unknown.add(reference);
                    continue;
                }
                Component c = component.get();
                if (!c.definition().footprint().physical()) {
                    warnings.add(reference + " is schematic-only; skipped its footprint");
                    continue;
                }
                if (placed.containsKey(c.id())) {
                    warnings.add("Footprint " + reference + " appears more than once; kept the first");
                    continue;
                }
                if (layer(fp).equals("B.Cu")) {
                    warnings.add(reference + " is on the bottom side; placed it on top");
                }
                SExpression at = fp.child("at").orElse(null);
                if (at == null) {
                    warnings.add("Skipped footprint " + reference + " without a position");
                    continue;
                }
                int rotation = rotation(at.number(3, 0), "Footprint " + reference);
                try {
                    placed.put(c.id(), new Placement(c.id(), x(at.number(1, 0)), y(at.number(2, 0)), rotation));
                } catch (DesignException e) {
                    warnings.add("Skipped footprint " + reference + ": " + e.getMessage());
                }
            }
            if (!unknown.isEmpty()) {
                warnings.add("Skipped footprints with no matching component: " + String.join(", ", unknown));
            }
            List<String> kept = new ArrayList<>();
            for (Placement existing : current.placements()) {
                if (!placed.containsKey(existing.componentId())) {
                    placed.put(existing.componentId(), existing);
                    kept.add(project.component(existing.componentId()).reference());
                }
            }
            if (!kept.isEmpty()) {
                warnings.add("Kept the current placement of components missing from the file: "
                        + String.join(", ", kept));
            }
            return new ArrayList<>(placed.values());
        }

        private static String reference(SExpression fp) {
            for (SExpression property : fp.children("property")) {
                if ("Reference".equals(property.text(1))) {
                    return property.text(2);
                }
            }
            for (SExpression text : fp.children("fp_text")) {
                if ("reference".equals(text.text(1))) {
                    return text.text(2);
                }
            }
            return null;
        }

        private int rotation(double degrees, String what) {
            long quarter = Math.round(degrees / 90.0);
            if (Math.abs(degrees - quarter * 90.0) > 0.01) {
                warnings.add(what + " is rotated " + KiCadExporter.n(degrees) + "°; snapped to "
                        + Math.floorMod(quarter * 90, 360) + "°");
            }
            return (int) Math.floorMod(quarter * 90, 360);
        }

        private static String layer(SExpression item) {
            return item.child("layer").map(l -> l.text(1)).orElse("");
        }

        private static String side(String kicadLayer) {
            return switch (kicadLayer) {
                case "F.Cu" -> "top";
                case "B.Cu" -> "bottom";
                default -> null;
            };
        }

        private Net net(SExpression item) {
            SExpression ref = item.child("net").orElse(null);
            String name = null;
            if (ref != null && ref.text(1) != null) {
                String value = ref.text(1);
                name = netNameByNumber.getOrDefault(value, value.matches("\\d+") ? null : value);
            }
            if ((name == null || name.isEmpty()) && item.child("net_name").isPresent()) {
                name = item.child("net_name").get().text(1);
            }
            if (name == null || name.isEmpty()) {
                return null;
            }
            Net net = netsByName.get(name);
            if (net == null) {
                net = netsByName.get(name.toLowerCase(java.util.Locale.ROOT));
            }
            if (net == null) {
                unknownNets.add(name);
            }
            return net;
        }

        /** Keeps the item's KiCad UUID (so boards round-trip with stable IDs) unless it clashes with another entity. */
        private UUID id(SExpression item) {
            UUID id = uuid(item);
            if (id != null && !taken.contains(id) && used.add(id)) {
                return id;
            }
            UUID fresh = UUID.randomUUID();
            used.add(fresh);
            return fresh;
        }

        private static UUID uuid(SExpression item) {
            String text = item.child("uuid").or(() -> item.child("tstamp")).map(u -> u.text(1)).orElse(null);
            try {
                return text == null ? null : UUID.fromString(text);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        private record Segment(Net net, String layer, double width, Point a, Point b, SExpression item) {
        }

        /**
         * Joins consecutive segments of one net, layer and width into traces. A trace ends at pads and vias, as in
         * the editor; segments written by {@link KiCadExporter} carry IDs derived from their trace so they rejoin
         * exactly.
         */
        private List<Trace> traces(List<Placement> placements, List<Via> vias) {
            Set<String> stops = new HashSet<>();
            Project placed = project.withBoard(current.with(placements, List.of()).withCopper(List.of(), List.of(),
                    List.of()));
            PcbGeometry.pads(placed).forEach(pad -> stops.add(key(new Point(pad.xMm(), pad.yMm()))));
            vias.forEach(via -> stops.add(key(new Point(via.xMm(), via.yMm()))));
            List<Segment> segments = new ArrayList<>();
            int noNet = 0;
            int inner = 0;
            for (SExpression item : root.items()) {
                if (!item.isList() || !(item.name().equals("segment") || item.name().equals("arc"))) {
                    continue;
                }
                String layer = side(layer(item));
                if (layer == null) {
                    inner++;
                    continue;
                }
                Net net = net(item);
                if (net == null) {
                    if (item.child("net").map(n -> n.text(1)).filter(t -> !t.equals("0")).isEmpty()) {
                        noNet++;
                    }
                    continue;
                }
                double width = item.child("width").map(w -> w.number(1, 0.25)).orElse(0.25);
                Point start = point(item.child("start").orElse(null));
                Point end = point(item.child("end").orElse(null));
                if (start == null || end == null) {
                    continue;
                }
                if (item.name().equals("arc") && item.child("mid").isPresent()) {
                    Point mid = point(item.child("mid").get());
                    List<Point> arc = arc(start, mid, end);
                    for (int i = 1; i < arc.size(); i++) {
                        segments.add(new Segment(net, layer, width, arc.get(i - 1), arc.get(i), item));
                    }
                } else {
                    segments.add(new Segment(net, layer, width, start, end, item));
                }
            }
            if (noNet > 0) {
                warnings.add("Skipped " + noNet + " track segment(s) without a net");
            }
            if (inner > 0) {
                warnings.add("Skipped " + inner + " track segment(s) on inner layers; only F.Cu and B.Cu are supported");
            }
            Set<UUID> ids = new HashSet<>();
            segments.forEach(segment -> Optional.ofNullable(uuid(segment.item())).ifPresent(ids::add));
            List<Trace> traces = new ArrayList<>();
            List<Segment> chain = new ArrayList<>();
            for (Segment segment : segments) {
                Segment last = chain.isEmpty() ? null : chain.getLast();
                boolean joins = false;
                if (last != null && last.net() == segment.net() && last.layer().equals(segment.layer())
                        && Math.abs(last.width() - segment.width()) < 1e-9 && near(last.b(), segment.a())
                        && chain.size() < 999) {
                    UUID head = uuid(chain.getFirst().item());
                    UUID own = uuid(segment.item());
                    if (last.item() == segment.item()) {
                        joins = true;
                    } else if (head != null && own != null && own.equals(KiCadExporter.derived(head,
                            "segment" + (chain.stream().map(Segment::item).distinct().count() + 1)))) {
                        joins = true;
                    } else {
                        boolean ownHead = own != null && ids.contains(KiCadExporter.derived(own, "segment2"));
                        joins = !ownHead && !stops.contains(key(segment.a()));
                    }
                }
                if (!joins && !chain.isEmpty()) {
                    trace(chain, traces);
                    chain.clear();
                }
                chain.add(segment);
            }
            if (!chain.isEmpty()) {
                trace(chain, traces);
            }
            return traces;
        }

        private void trace(List<Segment> chain, List<Trace> traces) {
            List<Point> points = new ArrayList<>();
            points.add(chain.getFirst().a());
            chain.forEach(s -> points.add(s.b()));
            Segment first = chain.getFirst();
            try {
                traces.add(new Trace(id(first.item()), first.net().id(), first.layer(), first.width(),
                        points));
            } catch (DesignException e) {
                warnings.add("Skipped a track on " + first.net().name() + ": " + e.getMessage());
            }
        }

        private static String key(Point p) {
            return Math.round(p.xMm() * 1000) + "," + Math.round(p.yMm() * 1000);
        }

        private static boolean near(Point a, Point b) {
            return Math.abs(a.xMm() - b.xMm()) < JOIN_TOLERANCE_MM && Math.abs(a.yMm() - b.yMm()) < JOIN_TOLERANCE_MM;
        }

        private Point point(SExpression xy) {
            if (xy == null) {
                return null;
            }
            try {
                return new Point(x(xy.number(1, 0)), y(xy.number(2, 0)));
            } catch (DesignException e) {
                return null;
            }
        }

        /** Approximates the circular arc through three points with chords of at most 10°. */
        private static List<Point> arc(Point a, Point m, Point b) {
            double ax = a.xMm();
            double ay = a.yMm();
            double d = 2 * (ax * (m.yMm() - b.yMm()) + m.xMm() * (b.yMm() - ay) + b.xMm() * (ay - m.yMm()));
            if (Math.abs(d) < 1e-12) {
                return List.of(a, b);
            }
            double sa = ax * ax + ay * ay;
            double sm = m.xMm() * m.xMm() + m.yMm() * m.yMm();
            double sb = b.xMm() * b.xMm() + b.yMm() * b.yMm();
            double cx = (sa * (m.yMm() - b.yMm()) + sm * (b.yMm() - ay) + sb * (ay - m.yMm())) / d;
            double cy = (sa * (b.xMm() - m.xMm()) + sm * (ax - b.xMm()) + sb * (m.xMm() - ax)) / d;
            double r = Math.hypot(ax - cx, ay - cy);
            double t0 = Math.atan2(ay - cy, ax - cx);
            double tm = Math.atan2(m.yMm() - cy, m.xMm() - cx);
            double t1 = Math.atan2(b.yMm() - cy, b.xMm() - cx);
            double sweep = normalize(t1 - t0);
            if (normalize(tm - t0) > sweep) {
                sweep -= 2 * Math.PI;
            }
            int steps = Math.max(2, (int) Math.ceil(Math.abs(sweep) / Math.toRadians(10)));
            List<Point> points = new ArrayList<>();
            points.add(a);
            for (int i = 1; i < steps; i++) {
                double t = t0 + sweep * i / steps;
                points.add(new Point(cx + r * Math.cos(t), cy + r * Math.sin(t)));
            }
            points.add(b);
            return points;
        }

        private static double normalize(double angle) {
            double a = angle % (2 * Math.PI);
            return a < 0 ? a + 2 * Math.PI : a;
        }

        private List<Via> vias() {
            List<Via> vias = new ArrayList<>();
            for (SExpression item : root.children("via")) {
                Net net = net(item);
                SExpression at = item.child("at").orElse(null);
                if (net == null || at == null) {
                    continue;
                }
                if (item.has("blind") || item.has("micro")) {
                    warnings.add("Treated a blind or micro via on " + net.name() + " as a through via");
                }
                try {
                    vias.add(new Via(id(item), net.id(), x(at.number(1, 0)), y(at.number(2, 0)),
                            item.child("size").map(s -> s.number(1, Via.DEFAULT_DIAMETER_MM))
                                    .orElse(Via.DEFAULT_DIAMETER_MM),
                            item.child("drill").map(s -> s.number(1, Via.DEFAULT_DRILL_MM))
                                    .orElse(Via.DEFAULT_DRILL_MM)));
                } catch (DesignException e) {
                    warnings.add("Skipped a via on " + net.name() + ": " + e.getMessage());
                }
            }
            return vias;
        }

        private List<Zone> zones() {
            List<Zone> zones = new ArrayList<>();
            int keepouts = 0;
            for (SExpression item : root.children("zone")) {
                if (item.child("keepout").isPresent()) {
                    keepouts++;
                    continue;
                }
                Net net = net(item);
                if (net == null) {
                    continue;
                }
                List<String> layers = new ArrayList<>();
                item.child("layer").ifPresent(l -> layers.add(l.text(1)));
                item.child("layers").ifPresent(l -> l.items().stream().skip(1).filter(i -> !i.isList())
                        .forEach(i -> layers.add(i.atom())));
                if (layers.contains("*.Cu") || layers.contains("F&B.Cu")) {
                    layers.add("F.Cu");
                    layers.add("B.Cu");
                }
                double clearance = item.child("connect_pads").flatMap(c -> c.child("clearance"))
                        .map(c -> c.number(1, current.clearanceMm())).orElse(current.clearanceMm());
                List<Point> outline = new ArrayList<>();
                item.child("polygon").flatMap(p -> p.child("pts")).ifPresent(pts -> pts.children("xy")
                        .forEach(xy -> Optional.ofNullable(point(xy)).ifPresent(outline::add)));
                boolean first = true;
                for (String side : layers.stream().map(KiCadImporter.Run::side).filter(s -> s != null).distinct()
                        .toList()) {
                    try {
                        zones.add(new Zone(first ? id(item) : UUID.randomUUID(), net.id(), side, outline,
                                Math.max(0.1, Math.min(10, clearance))));
                    } catch (DesignException e) {
                        warnings.add("Skipped a zone on " + net.name() + ": " + e.getMessage());
                    }
                    first = false;
                }
            }
            if (keepouts > 0) {
                warnings.add("Ignored " + keepouts + " keepout zone(s)");
            }
            if (zones.size() > 100) {
                warnings.add("Kept the first 100 of " + zones.size() + " zones");
                return zones.subList(0, 100);
            }
            return zones;
        }

        private List<BoardText> texts() {
            List<BoardText> texts = new ArrayList<>();
            int otherLayers = 0;
            for (SExpression item : root.children("gr_text")) {
                String layer = switch (layer(item)) {
                    case "F.SilkS", "F.Silkscreen" -> "top";
                    case "B.SilkS", "B.Silkscreen" -> "bottom";
                    default -> null;
                };
                if (layer == null) {
                    otherLayers++;
                    continue;
                }
                String text = item.text(1) == null ? "" : item.text(1).replaceAll("[\\r\\n\\t]+", " ")
                        .replaceAll("[^\\x20-\\x7e]", "?").strip();
                SExpression at = item.child("at").orElse(null);
                if (text.isEmpty() || at == null) {
                    continue;
                }
                double height = item.child("effects").flatMap(e -> e.child("font")).flatMap(f -> f.child("size"))
                        .map(s -> s.number(1, BoardText.DEFAULT_HEIGHT_MM)).orElse(BoardText.DEFAULT_HEIGHT_MM);
                try {
                    texts.add(new BoardText(id(item), text.length() > 100 ? text.substring(0, 100) : text,
                            layer, x(at.number(1, 0)), y(at.number(2, 0)), Math.max(0.5, Math.min(20, height)),
                            rotation(at.number(3, 0), "Text \"" + text + "\"")));
                } catch (DesignException e) {
                    warnings.add("Skipped text \"" + text + "\": " + e.getMessage());
                }
            }
            if (otherLayers > 0) {
                warnings.add("Ignored " + otherLayers + " text(s) not on a silkscreen layer");
            }
            return texts;
        }
    }
}
