package net.talaatharb.expanse.domain;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class Design {
    public static final String SCHEMA_VERSION = "0.7";
    /** Kind of user-defined parts without a simulation model; drawn as a box with pins on both sides. */
    public static final String GENERIC_KIND = "generic";
    /** Project-local part definitions use this ID prefix, so they never collide with built-in definitions. */
    public static final String PROJECT_PART_PREFIX = "project.";
    public static final Set<String> KINDS = Set.of("resistor", "capacitor", "inductor", "voltage-source",
            "power-rail", "ground", "switch", "npn", "pnp", "nmos", "pmos", "diode", "led", "opamp", "logic-input",
            "logic-clock", "logic-and",
            "logic-or", "logic-nand", "logic-nor", "logic-xor", "logic-not", "logic-74hc00", "logic-74hc04",
            "logic-74hc08", "logic-74hc32", "logic-74hc86", "logic-74hc74", "logic-dff", "logic-jkff", "logic-tff",
            "logic-srlatch", "logic-74hc107", "logic-74hc02", "logic-74hc14", "timer-555", "push-button", "buzzer", "probe-voltage", "probe-current",
            "probe-logic", "zener", "regulator-78xx", "regulator-lm317", GENERIC_KIND);
    public static final Set<Integer> ROTATIONS = Set.of(0, 90, 180, 270);
    public static final Set<String> LAYERS = Set.of("top", "bottom");
    private static final Pattern COLOR = Pattern.compile("^#[0-9a-fA-F]{6}$");

    private Design() {
    }

    public record Position(double x, double y, String unit) {
        public Position {
            require(Double.isFinite(x) && Double.isFinite(y), "Coordinates must be finite");
            require(Math.abs(x) <= 100_000 && Math.abs(y) <= 100_000, "Coordinates must be within ±100 m");
            require("mm".equals(unit), "Only millimetre coordinates are supported");
        }
    }

    public record PinDefinition(String number, String name, boolean required) {
        public PinDefinition {
            number = text(number, "Pin number");
            name = text(name, "Pin name");
        }
    }

    /** A typed component parameter. Numeric when {@code allowedValues} is empty, otherwise an enumeration. */
    public record ParameterDefinition(String name, String unit, String defaultValue, List<String> allowedValues) {
        public ParameterDefinition {
            name = text(name, "Parameter name");
            require(unit != null && unit.length() <= 20, "Parameter unit must be at most 20 characters");
            allowedValues = List.copyOf(allowedValues);
            unique(allowedValues, "allowed value");
            check(defaultValue, unit, allowedValues, name);
        }

        public double numeric(String value) {
            require(allowedValues.isEmpty(), "Parameter " + name + " is not numeric");
            return Quantity.parse(value, unit);
        }

        public void check(String value) {
            check(value, unit, allowedValues, name);
        }

        private static void check(String value, String unit, List<String> allowed, String name) {
            require(value != null, "Parameter " + name + " requires a value");
            if (allowed.isEmpty()) {
                Quantity.parse(value, unit);
            } else {
                require(allowed.contains(value), "Parameter " + name + " must be one of " + allowed);
            }
        }
    }

    public record Pad(String number, double xMm, double yMm, double widthMm, double heightMm, double drillMm) {
        public Pad {
            number = text(number, "Pad number");
            require(finite(xMm, yMm) && widthMm > 0 && heightMm > 0 && widthMm <= 100 && heightMm <= 100,
                    "Pads need finite positions and sizes between 0 and 100 mm");
            require(drillMm >= 0 && drillMm < Math.min(widthMm, heightMm), "Drill must fit inside the pad");
        }
    }

    /** A footprint without pads represents a schematic-only (virtual) part, such as ground or a power rail. */
    public record Footprint(String name, List<Pad> pads, double courtyardWidthMm, double courtyardHeightMm) {
        public Footprint {
            name = text(name, "Footprint name");
            pads = List.copyOf(pads);
            unique(pads.stream().map(Pad::number).toList(), "pad number");
            require(courtyardWidthMm >= 0 && courtyardHeightMm >= 0 && courtyardWidthMm <= 500
                    && courtyardHeightMm <= 500, "Courtyard must be between 0 and 500 mm");
        }

        public boolean physical() {
            return !pads.isEmpty();
        }
    }

    public record Body(String shape, double widthMm, double depthMm, double heightMm, String color) {
        public Body {
            require(Set.of("box", "cylinder", "axial", "none").contains(shape),
                    "Body shape must be box, cylinder (vertical), axial (horizontal along X) or none");
            require(widthMm >= 0 && depthMm >= 0 && heightMm >= 0 && widthMm <= 500 && depthMm <= 500
                    && heightMm <= 500, "Body dimensions must be between 0 and 500 mm");
            require(color != null && COLOR.matcher(color).matches(), "Body colour must be #RRGGBB");
        }
    }

    /**
     * A drawn symbol element in local millimetres (Y down, before rotation): {@code line} from (x1, y1) to (x2, y2),
     * {@code rect} with opposite corners (x1, y1) and (x2, y2), {@code circle} centred on (x1, y1) through (x2, y2),
     * or {@code text} at (x1, y1). Text is empty except for text elements.
     */
    public record SymbolShape(String type, double x1, double y1, double x2, double y2, String text) {
        public static final Set<String> TYPES = Set.of("line", "rect", "circle", "text");

        public SymbolShape {
            require(TYPES.contains(type), "Symbol shape type must be line, rect, circle or text");
            require(finite(x1, y1, x2, y2) && Math.max(Math.max(Math.abs(x1), Math.abs(y1)),
                    Math.max(Math.abs(x2), Math.abs(y2))) <= 250, "Symbol coordinates must be within 250 mm");
            text = text == null ? "" : text;
            require(text.length() <= 100, "Symbol text is limited to 100 characters");
            require(type.equals("text") ? !text.isBlank() : text.isEmpty(),
                    "Only text symbol elements (and all of them) carry text");
            require(type.equals("text") || Math.hypot(x2 - x1, y2 - y1) > 1e-6,
                    "Symbol lines, rectangles and circles need a non-zero size");
            require(!type.equals("rect") || (Math.abs(x2 - x1) > 1e-6 && Math.abs(y2 - y1) > 1e-6),
                    "Symbol rectangles need a width and a height");
        }
    }

    /** Where a pin's wire end sits on a drawn symbol, in local millimetres. */
    public record SymbolPin(String number, double xMm, double yMm) {
        public SymbolPin {
            number = text(number, "Symbol pin number");
            require(finite(xMm, yMm) && Math.abs(xMm) <= 250 && Math.abs(yMm) <= 250,
                    "Symbol pin positions must be within 250 mm");
        }
    }

    /** A custom schematic symbol: drawn elements and one connection point per definition pin. */
    public record Symbol(List<SymbolShape> shapes, List<SymbolPin> pins) {
        public Symbol {
            shapes = List.copyOf(shapes);
            pins = List.copyOf(pins);
            require(shapes.size() <= 500 && pins.size() <= 500, "A symbol is limited to 500 elements and 500 pins");
            unique(pins.stream().map(SymbolPin::number).toList(), "symbol pin number");
            unique(pins.stream().map(p -> Math.round(p.xMm() * 1000) + "," + Math.round(p.yMm() * 1000)).toList(),
                    "symbol pin position");
        }
    }

    /** {@code symbol} is null for the built-in symbol of the kind (a box for generic parts). */
    public record Definition(String id, String version, String name, String kind, List<PinDefinition> pins,
                             List<ParameterDefinition> parameters, Footprint footprint, Body body, Symbol symbol) {
        public Definition(String id, String version, String name, String kind, List<PinDefinition> pins,
                          List<ParameterDefinition> parameters, Footprint footprint, Body body) {
            this(id, version, name, kind, pins, parameters, footprint, body, null);
        }

        public Definition {
            id = text(id, "Definition ID");
            version = text(version, "Definition version");
            name = text(name, "Definition name");
            require(KINDS.contains(kind), "Unknown component kind: " + kind);
            pins = List.copyOf(pins);
            parameters = List.copyOf(parameters);
            Objects.requireNonNull(footprint, "Footprint");
            Objects.requireNonNull(body, "Body");
            require(!pins.isEmpty(), "A definition must contain pins");
            unique(pins.stream().map(PinDefinition::number).toList(), "definition pin number");
            unique(parameters.stream().map(ParameterDefinition::name).toList(), "parameter name");
            require(!footprint.physical() || new HashSet<>(footprint.pads().stream().map(Pad::number).toList())
                            .equals(new HashSet<>(pins.stream().map(PinDefinition::number).toList())),
                    "Footprint pads must map one-to-one to definition pins");
            require(symbol == null || new HashSet<>(symbol.pins().stream().map(SymbolPin::number).toList())
                            .equals(new HashSet<>(pins.stream().map(PinDefinition::number).toList())),
                    "Symbol pins must map one-to-one to definition pins");
        }

        public ParameterDefinition parameter(String parameterName) {
            return parameters.stream().filter(p -> p.name().equals(parameterName)).findFirst()
                    .orElseThrow(() -> new DesignException("INVALID_DESIGN",
                            name + " has no parameter " + parameterName));
        }

        public Map<String, String> defaults() {
            Map<String, String> values = new HashMap<>();
            parameters.forEach(p -> values.put(p.name(), p.defaultValue()));
            return values;
        }
    }

    public record Pin(UUID id, String number) {
        public Pin {
            Objects.requireNonNull(id, "Pin ID");
            number = text(number, "Pin number");
        }
    }

    /** Sheets nest at most this deep; a root sheet is depth 1. */
    public static final int MAX_SHEET_DEPTH = 8;
    /** Spacing of sheet pins along the edges of a sheet symbol. */
    public static final double SHEET_PIN_PITCH_MM = 5;

    /**
     * A schematic sheet. Root sheets have no parent; a child sheet ({@code parentId}) is drawn on its parent as a
     * sheet symbol: a box with its top-left corner at {@code symbol.at()}. Nets stay project-wide, so hierarchy is
     * organisational and the child's hierarchical ports are shown as sheet pins on the symbol.
     */
    public record Sheet(UUID id, String name, UUID parentId, SheetSymbol symbol) {
        public Sheet {
            Objects.requireNonNull(id, "Sheet ID");
            name = text(name, "Sheet name");
            require((parentId == null) == (symbol == null),
                    "A child sheet needs a sheet symbol on its parent; a root sheet has none");
            require(!id.equals(parentId), "A sheet cannot be its own parent");
        }

        public Sheet(UUID id, String name) {
            this(id, name, null, null);
        }

        public Sheet renamed(String nextName) {
            return new Sheet(id, nextName, parentId, symbol);
        }
    }

    public record SheetSymbol(Point at, double widthMm, double heightMm) {
        public SheetSymbol {
            Objects.requireNonNull(at, "Sheet symbol position");
            require(Double.isFinite(widthMm) && Double.isFinite(heightMm) && widthMm >= 10 && heightMm >= 10
                    && widthMm <= 1000 && heightMm <= 1000, "Sheet symbols are 10 to 1000 mm wide and high");
        }
    }

    /** A sheet pin on a child sheet's symbol, joined to the child's hierarchical port(s) of the same net. */
    public record SheetPin(UUID netId, String net, Point at, String side) {
    }

    public record Component(UUID id, UUID sheetId, String reference, Definition definition,
                            Position position, int rotation, Map<String, String> properties, List<Pin> pins) {
        public Component {
            Objects.requireNonNull(id, "Component ID");
            Objects.requireNonNull(sheetId, "Sheet ID");
            Objects.requireNonNull(definition, "Definition snapshot");
            Objects.requireNonNull(position, "Position");
            reference = text(reference, "Component reference");
            require(ROTATIONS.contains(rotation), "Rotation must be 0, 90, 180 or 270 degrees");
            properties = Map.copyOf(properties);
            pins = List.copyOf(pins);
            unique(pins.stream().map(Pin::number).toList(), "component pin number");
            require(new HashSet<>(pins.stream().map(Pin::number).toList())
                    .equals(new HashSet<>(definition.pins().stream().map(PinDefinition::number).toList())),
                    "Instance pins must match the pinned definition");
            require(properties.keySet().equals(new HashSet<>(definition.parameters().stream()
                    .map(ParameterDefinition::name).toList())), "Component properties must match definition parameters");
            for (var parameter : definition.parameters()) {
                parameter.check(properties.get(parameter.name()));
            }
        }

        public Pin pin(String numberOrName) {
            return pins.stream().filter(p -> p.number().equals(numberOrName)).findFirst()
                    .or(() -> definition.pins().stream().filter(d -> d.name().equals(numberOrName)).findFirst()
                            .flatMap(d -> pins.stream().filter(p -> p.number().equals(d.number())).findFirst()))
                    .orElseThrow(() -> new DesignException("PIN_NOT_FOUND",
                            reference + " has no pin " + numberOrName));
        }

        public double value(String parameterName) {
            return definition.parameter(parameterName).numeric(properties.get(parameterName));
        }
    }

    /**
     * Schematic wire graphics: a polyline in sheet millimetres. Each end is either attached to a member pin of the
     * owning net ({@code fromPinId}/{@code toPinId}, following the pin when its part moves) or free, in which case
     * the first/last entry of {@code points} is the end (for example a T-junction on another wire). The remaining
     * points are bends. Connectivity is defined by the net's pins alone; wires are graphics only. {@code sheetId}
     * is the sheet the wire is drawn on; when null it is the sheet of its pins, or the first sheet for a wire with
     * two free ends.
     */
    public record Wire(UUID id, UUID fromPinId, UUID toPinId, List<Point> points, UUID sheetId) {
        public Wire {
            Objects.requireNonNull(id, "Wire ID");
            points = List.copyOf(points);
            require(points.size() <= 1000, "A wire supports at most 1000 points");
            int ends = (fromPinId == null ? 0 : 1) + (toPinId == null ? 0 : 1);
            require(ends + points.size() >= 2, "A wire requires two ends");
            require(fromPinId == null || !fromPinId.equals(toPinId), "A wire cannot start and end on the same pin");
        }

        public Wire(UUID id, UUID fromPinId, UUID toPinId, List<Point> points) {
            this(id, fromPinId, toPinId, points, null);
        }

        public boolean touches(UUID pinId) {
            return pinId.equals(fromPinId) || pinId.equals(toPinId);
        }
    }

    /**
     * A net label shows the net name on the schematic, either attached to a member pin (following it when its part
     * moves) or at a free point. Labels carrying the same text join pins into one net, so a single pin with a label
     * is a valid net (for example a named input that other sheets or parts will join later). Nets are project-wide,
     * so equal labels on different sheets connect across sheets (global labels). {@code sheetId} places a free
     * label; when null it is the sheet of its pin, or the first sheet.
     */
    /**
     * {@code port} marks a hierarchical port: a label on a child sheet that its parent sees as a sheet pin on the
     * child's sheet symbol.
     */
    public record NetLabel(UUID id, UUID pinId, Point at, UUID sheetId, boolean port) {
        public NetLabel {
            Objects.requireNonNull(id, "Net label ID");
            require((pinId == null) != (at == null), "A net label is attached to a pin or placed at a point");
        }

        public NetLabel(UUID id, UUID pinId, Point at, UUID sheetId) {
            this(id, pinId, at, sheetId, false);
        }

        public NetLabel(UUID id, UUID pinId, Point at) {
            this(id, pinId, at, null, false);
        }
    }

    public record Net(UUID id, String name, List<UUID> pinIds, List<Wire> wires, List<NetLabel> labels) {
        public Net {
            Objects.requireNonNull(id, "Net ID");
            name = text(name, "Net name");
            pinIds = List.copyOf(pinIds);
            wires = List.copyOf(wires);
            labels = List.copyOf(labels);
            require(pinIds.size() >= 2 || (pinIds.size() == 1 && !labels.isEmpty()),
                    "A net requires at least two pins, or one labelled pin");
            unique(pinIds, "net member");
            require(wires.size() <= 10_000, "A net supports at most 10000 wires");
            require(labels.size() <= 1_000, "A net supports at most 1000 labels");
        }

        public Net(UUID id, String name, List<UUID> pinIds, List<Wire> wires) {
            this(id, name, pinIds, wires, List.of());
        }

        public Net(UUID id, String name, List<UUID> pinIds) {
            this(id, name, pinIds, List.of(), List.of());
        }

        public Net withWires(List<Wire> nextWires) {
            return new Net(id, name, pinIds, nextWires, labels);
        }

        public Net withLabels(List<NetLabel> nextLabels) {
            return new Net(id, name, pinIds, wires, nextLabels);
        }
    }

    public record Placement(UUID componentId, double xMm, double yMm, int rotation) {
        public Placement {
            Objects.requireNonNull(componentId, "Placement component");
            require(finite(xMm, yMm) && Math.abs(xMm) <= 10_000 && Math.abs(yMm) <= 10_000,
                    "Placement coordinates must be finite and within ±10 m");
            require(ROTATIONS.contains(rotation), "Rotation must be 0, 90, 180 or 270 degrees");
        }
    }

    public record Point(double xMm, double yMm) {
        public Point {
            require(finite(xMm, yMm) && Math.abs(xMm) <= 10_000 && Math.abs(yMm) <= 10_000,
                    "Trace points must be finite and within ±10 m");
        }
    }

    public record Trace(UUID id, UUID netId, String layer, double widthMm, List<Point> points) {
        public Trace {
            Objects.requireNonNull(id, "Trace ID");
            Objects.requireNonNull(netId, "Trace net");
            require(LAYERS.contains(layer), "Trace layer must be top or bottom");
            require(widthMm >= 0.05 && widthMm <= 20, "Trace width must be between 0.05 and 20 mm");
            points = List.copyOf(points);
            require(points.size() >= 2 && points.size() <= 1000, "A trace requires 2 to 1000 points");
        }
    }

    /** A plated through-hole connecting the top and bottom copper of one net. */
    public record Via(UUID id, UUID netId, double xMm, double yMm, double diameterMm, double drillMm) {
        public static final double DEFAULT_DIAMETER_MM = 0.8;
        public static final double DEFAULT_DRILL_MM = 0.4;

        public Via {
            Objects.requireNonNull(id, "Via ID");
            Objects.requireNonNull(netId, "Via net");
            require(finite(xMm, yMm) && Math.abs(xMm) <= 10_000 && Math.abs(yMm) <= 10_000,
                    "Via coordinates must be finite and within ±10 m");
            require(diameterMm >= 0.2 && diameterMm <= 10, "Via diameter must be between 0.2 and 10 mm");
            require(drillMm >= 0.1 && drillMm < diameterMm, "Via drill must be at least 0.1 mm and fit inside the via");
        }
    }

    /**
     * A copper pour: a polygon outline on one layer that is filled with the zone's net, keeping {@code clearanceMm}
     * from copper of other nets. The fill is derived from the board on demand and is not stored.
     */
    public record Zone(UUID id, UUID netId, String layer, List<Point> outline, double clearanceMm) {
        public Zone {
            Objects.requireNonNull(id, "Zone ID");
            Objects.requireNonNull(netId, "Zone net");
            require(LAYERS.contains(layer), "Zone layer must be top or bottom");
            outline = List.copyOf(outline);
            require(outline.size() >= 3 && outline.size() <= 1000, "A zone outline requires 3 to 1000 points");
            require(clearanceMm >= 0.1 && clearanceMm <= 10, "Zone clearance must be between 0.1 and 10 mm");
        }
    }

    /**
     * Silkscreen text on the top or bottom side, centred on ({@code xMm}, {@code yMm}) and rotated counter-clockwise.
     * Bottom-side text is mirrored so it reads correctly from below. Printable ASCII only (the plotter font).
     */
    public record BoardText(UUID id, String text, String layer, double xMm, double yMm, double heightMm,
                            int rotation) {
        public static final double DEFAULT_HEIGHT_MM = 1.5;

        public BoardText {
            Objects.requireNonNull(id, "Text ID");
            require(text != null && !text.isBlank() && text.length() <= 100 && text.chars().allMatch(c -> c >= 32
                    && c < 127), "Board text must be 1 to 100 printable ASCII characters");
            require(LAYERS.contains(layer), "Text layer must be top or bottom (silkscreen side)");
            require(finite(xMm, yMm) && Math.abs(xMm) <= 10_000 && Math.abs(yMm) <= 10_000,
                    "Text coordinates must be finite and within ±10 m");
            require(heightMm >= 0.5 && heightMm <= 20, "Text height must be between 0.5 and 20 mm");
            require(ROTATIONS.contains(rotation), "Rotation must be 0, 90, 180 or 270 degrees");
        }
    }

    public record Board(double widthMm, double heightMm, double thicknessMm, double clearanceMm,
                        List<Placement> placements, List<Trace> traces, List<Via> vias, List<Zone> zones,
                        List<BoardText> texts) {
        public Board {
            require(widthMm > 0 && heightMm > 0 && widthMm <= 2000 && heightMm <= 2000,
                    "Board size must be between 0 and 2000 mm");
            require(thicknessMm > 0 && thicknessMm <= 10, "Board thickness must be between 0 and 10 mm");
            require(clearanceMm > 0 && clearanceMm <= 10, "Clearance must be between 0 and 10 mm");
            placements = List.copyOf(placements);
            traces = List.copyOf(traces);
            vias = List.copyOf(vias);
            zones = List.copyOf(zones);
            texts = List.copyOf(texts);
            require(texts.size() <= 500, "A board holds at most 500 texts");
            unique(placements.stream().map(Placement::componentId).toList(), "board placement");
        }

        public static Board empty() {
            return new Board(80, 60, 1.6, 0.2, List.of(), List.of(), List.of(), List.of(), List.of());
        }

        public Board with(List<Placement> nextPlacements, List<Trace> nextTraces) {
            return new Board(widthMm, heightMm, thicknessMm, clearanceMm, nextPlacements, nextTraces, vias, zones,
                    texts);
        }

        public Board withCopper(List<Trace> nextTraces, List<Via> nextVias, List<Zone> nextZones) {
            return new Board(widthMm, heightMm, thicknessMm, clearanceMm, placements, nextTraces, nextVias, nextZones,
                    texts);
        }

        public Board resized(double nextWidth, double nextHeight, double nextThickness, double nextClearance) {
            return new Board(nextWidth, nextHeight, nextThickness, nextClearance, placements, traces, vias, zones,
                    texts);
        }

        public Board withTexts(List<BoardText> nextTexts) {
            return new Board(widthMm, heightMm, thicknessMm, clearanceMm, placements, traces, vias, zones, nextTexts);
        }

        /** Drops copper (traces, vias, zones) of nets that are not in {@code netIds}. */
        public Board onlyNets(Set<UUID> netIds) {
            return withCopper(traces.stream().filter(t -> netIds.contains(t.netId())).toList(),
                    vias.stream().filter(v -> netIds.contains(v.netId())).toList(),
                    zones.stream().filter(z -> netIds.contains(z.netId())).toList());
        }

        /** Moves copper of the nets in {@code merged} to the net {@code target}. */
        public Board retarget(Set<UUID> merged, UUID target) {
            return withCopper(traces.stream().map(t -> merged.contains(t.netId())
                            ? new Trace(t.id(), target, t.layer(), t.widthMm(), t.points()) : t).toList(),
                    vias.stream().map(v -> merged.contains(v.netId())
                            ? new Via(v.id(), target, v.xMm(), v.yMm(), v.diameterMm(), v.drillMm()) : v).toList(),
                    zones.stream().map(z -> merged.contains(z.netId())
                            ? new Zone(z.id(), target, z.layer(), z.outline(), z.clearanceMm()) : z).toList());
        }
    }

    /** {@code parts} holds project-local definitions (custom parts) that can be placed like library parts. */
    public record Project(String schemaVersion, UUID id, String name, long revision,
                          Instant createdAt, Instant modifiedAt, List<Sheet> sheets,
                          List<Component> components, List<Net> nets, Board board, List<Definition> parts,
                          Map<String, String> extensions) {
        public Project {
            if (!SCHEMA_VERSION.equals(schemaVersion)) {
                throw new DesignException("UNSUPPORTED_SCHEMA", "Unsupported project schema: " + schemaVersion);
            }
            Objects.requireNonNull(id, "Project ID");
            name = text(name, "Project name");
            require(revision >= 0, "Revision cannot be negative");
            Objects.requireNonNull(createdAt, "Creation time");
            Objects.requireNonNull(modifiedAt, "Modification time");
            Objects.requireNonNull(board, "Board");
            require(!modifiedAt.isBefore(createdAt), "Modification precedes creation");
            sheets = List.copyOf(sheets);
            components = List.copyOf(components);
            nets = List.copyOf(nets);
            parts = List.copyOf(parts);
            extensions = Map.copyOf(extensions);
            require(parts.size() <= 1_000, "A project supports at most 1000 custom parts");
            unique(parts.stream().map(Definition::id).toList(), "custom part ID");
            for (var part : parts) {
                require(part.id().startsWith(PROJECT_PART_PREFIX) && part.id().length() > PROJECT_PART_PREFIX.length(),
                        "Custom part IDs must start with " + PROJECT_PART_PREFIX);
            }
            require(!sheets.isEmpty(), "A project requires a sheet");
            require(components.size() <= 5_000 && nets.size() <= 10_000, "Project exceeds supported object counts");
            Set<UUID> ids = new HashSet<>();
            require(ids.add(id), "Duplicate project ID");
            for (var sheet : sheets) {
                require(ids.add(sheet.id()), "Duplicate entity ID");
            }
            Set<UUID> sheetIds = new HashSet<>(sheets.stream().map(Sheet::id).toList());
            unique(sheets.stream().map(s -> s.name().toLowerCase(java.util.Locale.ROOT)).toList(), "sheet name");
            require(sheets.size() <= 100, "A project supports at most 100 sheets");
            require(sheets.getFirst().parentId() == null, "The first sheet must be a root sheet");
            Map<UUID, UUID> parents = new HashMap<>();
            sheets.forEach(s -> parents.put(s.id(), s.parentId()));
            for (var sheet : sheets) {
                require(sheet.parentId() == null || sheetIds.contains(sheet.parentId()),
                        "Sheet references a missing parent sheet");
                int depth = 1;
                for (UUID up = sheet.parentId(); up != null; up = parents.get(up)) {
                    require(++depth <= MAX_SHEET_DEPTH, "Sheets nest at most " + MAX_SHEET_DEPTH
                            + " levels deep and cannot form a cycle");
                }
            }
            Map<UUID, UUID> pinSheets = new HashMap<>();
            Set<UUID> pinIds = new HashSet<>();
            Map<UUID, Component> byId = new HashMap<>();
            for (var component : components) {
                require(ids.add(component.id()), "Duplicate entity ID");
                byId.put(component.id(), component);
                require(sheetIds.contains(component.sheetId()), "Component references a missing sheet");
                for (var pin : component.pins()) {
                    require(ids.add(pin.id()), "Duplicate entity ID");
                    pinIds.add(pin.id());
                    pinSheets.put(pin.id(), component.sheetId());
                }
            }
            unique(components.stream().map(Component::reference).toList(), "component reference");
            Set<UUID> connected = new HashSet<>();
            Set<UUID> netIds = new HashSet<>();
            for (var net : nets) {
                require(ids.add(net.id()), "Duplicate entity ID");
                netIds.add(net.id());
                for (var pinId : net.pinIds()) {
                    require(pinIds.contains(pinId), "Net references a missing pin");
                    require(connected.add(pinId), "A pin cannot belong to multiple nets");
                }
                for (var wire : net.wires()) {
                    require(ids.add(wire.id()), "Duplicate entity ID");
                    require((wire.fromPinId() == null || net.pinIds().contains(wire.fromPinId()))
                                    && (wire.toPinId() == null || net.pinIds().contains(wire.toPinId())),
                            "Wire ends must attach to pins of their net");
                    require(wire.sheetId() == null || sheetIds.contains(wire.sheetId()),
                            "Wire references a missing sheet");
                    UUID sheet = sheetOf(wire, pinSheets);
                    require((wire.fromPinId() == null || sheet.equals(pinSheets.get(wire.fromPinId())))
                                    && (wire.toPinId() == null || sheet.equals(pinSheets.get(wire.toPinId()))),
                            "A wire cannot connect pins on different sheets; use equal net labels instead");
                }
                for (var label : net.labels()) {
                    require(ids.add(label.id()), "Duplicate entity ID");
                    require(label.pinId() == null || net.pinIds().contains(label.pinId()),
                            "Net labels must attach to pins of their net");
                    require(label.sheetId() == null || sheetIds.contains(label.sheetId()),
                            "Net label references a missing sheet");
                    require(label.pinId() == null || label.sheetId() == null
                            || label.sheetId().equals(pinSheets.get(label.pinId())),
                            "A pin label must be on the sheet of its pin");
                    if (label.port()) {
                        UUID shown = label.sheetId() != null ? label.sheetId() : label.pinId() != null
                                ? pinSheets.get(label.pinId()) : sheets.getFirst().id();
                        require(parents.get(shown) != null, "A hierarchical port must be on a child sheet");
                    }
                }
            }
            for (var placement : board.placements()) {
                Component component = byId.get(placement.componentId());
                require(component != null, "Board placement references a missing component");
                require(component.definition().footprint().physical(),
                        component.reference() + " is schematic-only and cannot be placed on the board");
            }
            for (var trace : board.traces()) {
                require(ids.add(trace.id()), "Duplicate entity ID");
                require(netIds.contains(trace.netId()), "Trace references a missing net");
            }
            for (var via : board.vias()) {
                require(ids.add(via.id()), "Duplicate entity ID");
                require(netIds.contains(via.netId()), "Via references a missing net");
            }
            require(board.zones().size() <= 100, "A board supports at most 100 zones");
            for (var zone : board.zones()) {
                require(ids.add(zone.id()), "Duplicate entity ID");
                require(netIds.contains(zone.netId()), "Zone references a missing net");
            }
        }

        /** The sheet a wire is drawn on. */
        public UUID sheetOf(Wire wire) {
            return sheetOf(wire, pinSheets());
        }

        /** The sheet a net label is shown on. */
        public UUID sheetOf(NetLabel label) {
            if (label.sheetId() != null) {
                return label.sheetId();
            }
            UUID pinSheet = label.pinId() == null ? null : pinSheets().get(label.pinId());
            return pinSheet != null ? pinSheet : sheets.getFirst().id();
        }

        private Map<UUID, UUID> pinSheets() {
            Map<UUID, UUID> result = new HashMap<>();
            components.forEach(c -> c.pins().forEach(p -> result.put(p.id(), c.sheetId())));
            return result;
        }

        private UUID sheetOf(Wire wire, Map<UUID, UUID> pinSheets) {
            if (wire.sheetId() != null) {
                return wire.sheetId();
            }
            UUID from = wire.fromPinId() == null ? null : pinSheets.get(wire.fromPinId());
            UUID to = wire.toPinId() == null ? null : pinSheets.get(wire.toPinId());
            return from != null ? from : to != null ? to : sheets.getFirst().id();
        }

        /** Sheets directly below {@code sheetId}, in document order. */
        public List<Sheet> children(UUID sheetId) {
            return sheets.stream().filter(s -> sheetId.equals(s.parentId())).toList();
        }

        /** {@code sheetId} and every sheet nested below it, parents before children. */
        public List<UUID> subtree(UUID sheetId) {
            var result = new java.util.ArrayList<UUID>();
            result.add(sheetId);
            for (int i = 0; i < result.size(); i++) {
                children(result.get(i)).forEach(c -> result.add(c.id()));
            }
            return result;
        }

        /**
         * The sheet pins of a child sheet's symbol: one per net with a hierarchical port on that sheet, sorted by net
         * name, every {@link #SHEET_PIN_PITCH_MM} down the left edge and then the right edge (continuing below the
         * box when it is too short).
         */
        public List<SheetPin> sheetPins(UUID childId) {
            Sheet child = sheet(childId);
            if (child.symbol() == null) {
                return List.of();
            }
            var ported = new java.util.TreeMap<String, Net>();
            Map<UUID, UUID> pinSheets = pinSheets();
            for (Net net : nets) {
                if (net.labels().stream().anyMatch(l -> l.port() && childId.equals(l.sheetId() != null ? l.sheetId()
                        : l.pinId() != null ? pinSheets.get(l.pinId()) : sheets.getFirst().id()))) {
                    ported.put(net.name(), net);
                }
            }
            SheetSymbol symbol = child.symbol();
            int perSide = Math.max(1, (int) Math.floor(symbol.heightMm() / SHEET_PIN_PITCH_MM) - 1);
            var pins = new java.util.ArrayList<SheetPin>();
            int index = 0;
            for (Net net : ported.values()) {
                boolean left = index < perSide;
                int slot = left ? index : index - perSide;
                pins.add(new SheetPin(net.id(), net.name(), new Point(symbol.at().xMm() + (left ? 0 : symbol.widthMm()),
                        symbol.at().yMm() + SHEET_PIN_PITCH_MM * (slot + 1)), left ? "left" : "right"));
                index++;
            }
            return pins;
        }

        public Sheet sheet(UUID sheetId) {
            return sheets.stream().filter(s -> s.id().equals(sheetId)).findFirst()
                    .orElseThrow(() -> new DesignException("SHEET_NOT_FOUND", "Sheet not found: " + sheetId));
        }

        public Project withSheets(List<Sheet> nextSheets, List<Component> nextComponents, List<Net> nextNets,
                                  Board nextBoard) {
            return new Project(schemaVersion, id, name, Math.incrementExact(revision), createdAt,
                    Instant.now(), nextSheets, nextComponents, nextNets, nextBoard, parts, extensions);
        }

        public static Project create(String name) {
            Instant now = Instant.now();
            return new Project(SCHEMA_VERSION, UUID.randomUUID(), name, 0, now, now,
                    List.of(new Sheet(UUID.randomUUID(), "Main")), List.of(), List.of(), Board.empty(), List.of(),
                    Map.of());
        }

        public Project edited(List<Component> nextComponents, List<Net> nextNets, Board nextBoard) {
            return new Project(schemaVersion, id, name, Math.incrementExact(revision), createdAt,
                    Instant.now(), sheets, nextComponents, nextNets, nextBoard, parts, extensions);
        }

        public Project renamed(String nextName) {
            return new Project(schemaVersion, id, nextName, Math.incrementExact(revision), createdAt,
                    Instant.now(), sheets, components, nets, board, parts, extensions);
        }

        /** Collapses any number of intermediate edits into a single revision after {@code baseRevision}. */
        public Project committed(long baseRevision) {
            return new Project(schemaVersion, id, name, Math.incrementExact(baseRevision), createdAt,
                    Instant.now(), sheets, components, nets, board, parts, extensions);
        }

        public Project withBoard(Board nextBoard) {
            return new Project(schemaVersion, id, name, Math.incrementExact(revision), createdAt,
                    Instant.now(), sheets, components, nets, nextBoard, parts, extensions);
        }

        public Project withParts(List<Definition> nextParts, List<Component> nextComponents, List<Net> nextNets,
                                 Board nextBoard) {
            return new Project(schemaVersion, id, name, Math.incrementExact(revision), createdAt,
                    Instant.now(), sheets, nextComponents, nextNets, nextBoard, nextParts, extensions);
        }

        public Component component(UUID componentId) {
            return components.stream().filter(c -> c.id().equals(componentId)).findFirst()
                    .orElseThrow(() -> new DesignException("COMPONENT_NOT_FOUND", "Component not found: " + componentId));
        }

        public Component component(String reference) {
            return components.stream().filter(c -> c.reference().equals(reference)).findFirst()
                    .orElseThrow(() -> new DesignException("COMPONENT_NOT_FOUND", "Component not found: " + reference));
        }
    }

    public static String text(String value, String label) {
        require(value != null && !value.isBlank() && value.length() <= 200,
                label + " must contain 1 to 200 non-blank characters");
        return value;
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new DesignException("INVALID_DESIGN", message);
        }
    }

    private static boolean finite(double... values) {
        for (double value : values) {
            if (!Double.isFinite(value)) {
                return false;
            }
        }
        return true;
    }

    private static void unique(List<?> values, String label) {
        require(new HashSet<>(values).size() == values.size(), "Duplicate " + label);
    }
}
