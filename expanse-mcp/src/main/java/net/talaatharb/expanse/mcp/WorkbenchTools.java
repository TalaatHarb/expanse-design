package net.talaatharb.expanse.mcp;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import feign.FeignException;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.connector.ConnectorException;
import net.talaatharb.expanse.dto.ApiModels.*;

/**
 * MCP tool catalogue. Every tool delegates to the {@link WorkbenchApi} contract, so the same server-side validation,
 * revision checks and change-set engine apply to AI agents, the desktop and REST clients.
 */
public final class WorkbenchTools {
    private static final Map<String, Object> UUID_SCHEMA = Map.of("type", "string", "format", "uuid");
    private static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1, "maxLength", 200);
    private static final Map<String, Object> COMMENT = Map.of("type", "string", "minLength", 1, "maxLength", 4000);
    private static final Map<String, Object> NUMBER = Map.of("type", "number");
    private static final Map<String, Object> ROTATION = Map.of("type", "integer", "enum", List.of(0, 90, 180, 270));
    private static final Map<String, Object> OFFSET = Map.of("type", "integer", "minimum", 0);
    private static final Map<String, Object> LIMIT = Map.of("type", "integer", "minimum", 1, "maximum", 100);
    private static final Map<String, Object> REVISION = Map.of("type", "integer", "minimum", 0,
            "description", "Revision the change is based on; stale revisions are rejected with REVISION_CONFLICT.");
    private static final Map<String, Object> PROPERTIES = Map.of("type", "object",
            "additionalProperties", Map.of("type", "string"),
            "description", "Parameter values with SI prefixes, e.g. {\"resistance\":\"4.7k\"}.");
    private static final Map<String, Object> SELECTOR = Map.of("type", "string", "minLength", 1, "maxLength", 200,
            "description", "Component UUID or reference such as R1.");
    private static final Map<String, Object> PIN = Map.of("type", "string", "minLength", 1, "maxLength", 240,
            "description", "Pin UUID or REF.PIN using the pin number or name, e.g. R1.1 or Q1.B.");

    /** SESSION tools change live-simulation sessions but never the stored design. */
    private enum Kind { READ, SESSION, WRITE, DESTRUCTIVE }

    private static final List<String> LIVE_INPUTS = List.of("toggle", "press", "release", "open", "close", "high",
            "low");
    private static final List<String> LIVE_CONTROLS = List.of("pause", "resume", "step", "speed");
    private static final List<String> BOARD_FORMATS = List.of("kicad", "dxf", "ipc356", "gbrjob",
            "fabrication-zip", "stl", "obj", "mtl");
    private static final List<String> ARTWORK_LAYERS = List.of("top-copper", "bottom-copper", "top-silk",
            "bottom-silk", "outline");

    private record Arg(String name, Map<String, Object> schema, boolean required) {
    }

    private final WorkbenchApi api;
    private final ObjectMapper mapper;
    private final ObjectMapper operationReader;
    private final McpPolicy policy;
    /** Per-process key: preview tokens are only valid for the bridge instance that issued them. */
    private final byte[] previewKey = randomKey();

    public WorkbenchTools(WorkbenchApi api, ObjectMapper mapper, McpPolicy policy) {
        this.api = api;
        this.mapper = mapper;
        this.policy = policy;
        this.operationReader = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }

    public List<SyncToolSpecification> specifications() {
        var tools = new ArrayList<SyncToolSpecification>();
        // ---- Read-only inspection ----
        add(tools, "design.get_capabilities", "Capabilities", "List available and unavailable workbench capabilities.",
                Kind.READ, List.of(), args -> api.capabilities());
        add(tools, "design.whoami", "Who am I", "Show the identity the server authenticated this bridge as: stable "
                        + "principal ID, display name, authentication (token or oauth2), issuer and whether it may edit.",
                Kind.READ, List.of(), args -> api.me());
        add(tools, "project.list_members", "Project members",
                "List who can access a project and their role (OWNER, EDITOR or VIEWER). Empty when the server runs "
                        + "in token mode, where projects are not private (see design.whoami projectSharing).",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.members(args.uuid("projectId")));
        add(tools, "user.search", "Search users",
                "Find users to share a project with by name, email or principal ID (at least two characters). Only "
                        + "users who have signed in to this server at least once are listed.",
                Kind.READ, List.of(req("query", TEXT)), args -> api.users(args.string("query")));
        add(tools, "project.list_revisions", "Revision attribution",
                "List who stored each revision of a project, when, and a one-line summary of the change, newest "
                        + "first (limit defaults to 20).",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), opt("limit", LIMIT)),
                args -> api.revisions(args.uuid("projectId"), args.integer("limit", 1, 100, 20)));
        add(tools, "comment.list", "List comments",
                "List a project's review comments, oldest first. Root comments carry the componentId they are pinned "
                        + "to (null: the whole project) and a resolved flag; replies carry their root's parentId.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.comments(args.uuid("projectId")));
        add(tools, "project.get_presence", "Who has the project open",
                "List the users who currently have the project open in a client, and its latest revision.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.presence(args.uuid("projectId")));
        add(tools, "project.list", "List projects", "List projects ordered by stable ID (offset defaults to 0, limit to 50).",
                Kind.READ, List.of(opt("offset", OFFSET), opt("limit", LIMIT)),
                args -> api.projects(args.integer("offset", 0, Integer.MAX_VALUE, 0), args.integer("limit", 1, 100, 50)));
        add(tools, "project.list_samples", "List sample projects",
                "List the built-in example projects (RLC, BJT, op-amp, logic, complex) that "
                        + "project.create_from_sample can copy into a new project.",
                Kind.READ, List.of(), args -> api.samples());
        add(tools, "project.get_summary", "Project summary", "Read project identity, revision and object counts.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    return Map.of("projectId", project.id(), "name", project.name(), "revision", project.revision(),
                            "components", project.components().size(), "nets", project.nets().size(),
                            "placements", project.board().placements().size(),
                            "traces", project.board().traces().size());
                });
        add(tools, "project.get_snapshot", "Project snapshot",
                "Read the complete project: sheets, components with pins and properties, nets and the PCB board.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.project(args.uuid("projectId")));
        add(tools, "schematic.list_components", "List components",
                "Read component instances, kinds, positions, properties and pin IDs with pagination.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), opt("offset", OFFSET), opt("limit", LIMIT)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    return Map.of("projectId", project.id(), "revision", project.revision(),
                            "components", args.page(project.components()), "total", project.components().size());
                });
        add(tools, "schematic.get_component", "Get component", "Read one component by UUID or reference.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), req("component", SELECTOR)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    String selector = args.string("component");
                    return Map.of("projectId", project.id(), "revision", project.revision(), "component",
                            project.components().stream().filter(c -> c.id().toString().equals(selector)
                                            || c.reference().equals(selector)).findFirst()
                                    .orElseThrow(() -> new IllegalArgumentException("Component not found: " + selector)));
                });
        add(tools, "schematic.list_nets", "List nets", "Read explicit net membership with pagination.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), opt("offset", OFFSET), opt("limit", LIMIT)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    return Map.of("projectId", project.id(), "revision", project.revision(),
                            "nets", args.page(project.nets()), "total", project.nets().size());
                });
        add(tools, "schematic.get_net", "Get net", "Read one net by UUID or name with its member pin IDs.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), req("net", TEXT)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    String selector = args.string("net");
                    return Map.of("projectId", project.id(), "revision", project.revision(), "net",
                            project.nets().stream().filter(n -> n.id().toString().equals(selector)
                                            || n.name().equals(selector)).findFirst()
                                    .orElseThrow(() -> new IllegalArgumentException("Net not found: " + selector)));
                });
        add(tools, "library.search_components", "Search library",
                "Search built-in parts (resistor, capacitor, inductor, sources, ground, switches, BJTs, MOSFETs, logic). "
                        + "Project-specific parts are listed by parts.list. "
                        + "Optional kind filters by part kind such as resistor or npn.",
                Kind.READ, List.of(opt("query", Map.of("type", "string", "maxLength", 200)), opt("kind", TEXT)), args -> {
                    String kind = args.optionalString("kind");
                    return api.search(args.optionalString("query") == null ? "" : args.optionalString("query")).stream()
                            .filter(d -> kind == null || d.kind().equalsIgnoreCase(kind)).toList();
                });
        add(tools, "parts.list", "List project parts",
                "Read the project's custom part definitions (IDs start with project.) with pins, parameters, pads "
                        + "and body. Place them with schematic.place_component like library parts.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    return Map.of("projectId", project.id(), "revision", project.revision(), "parts", project.parts());
                });
        add(tools, "design.get_violations", "Design diagnostics", "Run electrical rule checks without mutating the project.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.validate(args.uuid("projectId")));
        add(tools, "simulation.run", "Run simulation",
                "Run a DC operating point (analysis=op), transient analysis (requires stopTimeS and timeStepS), "
                        + "small-signal AC sweep (analysis=ac: 1 V stimulus on acSource, default the first voltage "
                        + "source; startFrequencyHz/stopFrequencyHz default 1 Hz-1 MHz, pointsPerDecade default 20; "
                        + "reports magnitudeDb and phaseDeg per net) or "
                        + "event-driven digital logic analysis (analysis=logic, requires stopTimeS; reports 0/1/X/Z "
                        + "levels and transitions per net). Does not modify the project. Analog series and AC sweeps "
                        + "are down-sampled and logic transitions truncated to maxPoints (default 200).",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA),
                        req("analysis", Map.of("type", "string", "enum", List.of("op", "transient", "ac",
                                "logic"))),
                        opt("stopTimeS", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("timeStepS", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("zeroInitialConditions", Map.of("type", "boolean")),
                        opt("switchEvents", schema(new TypeReference<List<SwitchEventView>>() { }.getType())),
                        opt("acSource", Map.of("type", "string", "maxLength", 64)),
                        opt("startFrequencyHz", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("stopFrequencyHz", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("pointsPerDecade", Map.of("type", "integer", "minimum", 1, "maximum", 1000)),
                        opt("maxPoints", Map.of("type", "integer", "minimum", 2, "maximum", 5000))), args -> {
                    var events = args.has("switchEvents")
                            ? operationReader.convertValue(args.values.get("switchEvents"),
                            new TypeReference<List<SwitchEventView>>() { }) : null;
                    var report = api.simulate(args.uuid("projectId"), new SimulationRequest(args.string("analysis"),
                            args.optionalNumber("stopTimeS"), args.optionalNumber("timeStepS"),
                            args.has("zeroInitialConditions") ? args.bool("zeroInitialConditions") : null, events,
                            args.has("acSource") ? args.string("acSource") : null,
                            args.optionalNumber("startFrequencyHz"), args.optionalNumber("stopFrequencyHz"),
                            args.has("pointsPerDecade") ? args.integer("pointsPerDecade", 1, 1000, 20) : null));
                    return downsample(report, args.integer("maxPoints", 2, 5000, 200));
                });
        add(tools, "pcb.get_board", "PCB board", "Read board outline, rules, placements, pads, traces, vias, copper zones (with their computed fill) and "
                        + "silkscreen texts (with their plotted strokes).",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> {
                    var project = api.project(args.uuid("projectId"));
                    return Map.of("projectId", project.id(), "revision", project.revision(), "board", project.board());
                });
        add(tools, "pcb.get_analysis", "PCB analysis",
                "Read the ratsnest (unrouted connections) and design-rule findings for the board.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.analyzeBoard(args.uuid("projectId")));
        add(tools, "pcb.export_fabrication", "Export fabrication files",
                "Generate Gerber RS-274X layers (F_Cu, B_Cu, F_Mask, B_Mask, F_SilkS, B_SilkS, Edge_Cuts), an Excellon drill "
                        + "file, a BOM and a pick-and-place CSV, plus the current board findings. Set includeContent "
                        + "to false to list file names and sizes only.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), opt("includeContent", Map.of("type", "boolean"))),
                args -> {
                    var fabrication = api.fabrication(args.uuid("projectId"));
                    if (!args.has("includeContent") || args.bool("includeContent")) {
                        return fabrication;
                    }
                    return Map.of("projectId", fabrication.projectId(), "revision", fabrication.revision(),
                            "files", fabrication.files().stream().map(f -> Map.of("name", f.name(), "mediaType",
                                    f.mediaType(), "bytes", f.content().length())).toList(),
                            "findings", fabrication.findings());
                });
        add(tools, "pcb.export_file", "Export board file",
                "Export the board in a standard format: kicad (KiCad 8 .kicad_pcb with footprints, tracks, vias, "
                        + "zones, silkscreen texts and the outline), dxf (ASCII R12 in mm with EDGE, F_CU, B_CU, F_SILK, "
                        + "B_SILK and DRILL layers), ipc356 (IPC-D-356A bare-board test netlist), gbrjob (Gerber job "
                        + "file), fabrication-zip (all Gerber, drill, BOM, placement, netlist and job files; base64), "
                        + "or the 3D assembly model: stl (binary STL in mm, Z up; base64), obj (Wavefront OBJ, one "
                        + "object per solid) and mtl (its material library). "
                        + "Set includeContent to false to get the file name and size only.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA),
                        req("format", Map.of("type", "string", "enum", BOARD_FORMATS)),
                        opt("includeContent", Map.of("type", "boolean"))),
                args -> {
                    String format = args.string("format");
                    if (!BOARD_FORMATS.contains(format)) {
                        throw new IllegalArgumentException("format must be one of " + BOARD_FORMATS);
                    }
                    var file = api.exportBoard(args.uuid("projectId"), format);
                    if (!args.has("includeContent") || args.bool("includeContent")) {
                        return file;
                    }
                    return Map.of("projectId", file.projectId(), "revision", file.revision(), "format",
                            file.format(), "fileName", file.fileName(), "mediaType", file.mediaType(), "base64",
                            file.base64(), "characters", file.content().length());
                });
        add(tools, "pcb.export_artwork", "Export printable PCB artwork",
                "Render selected board layers (top-copper, bottom-copper, top-silk, bottom-silk, outline) as a 1:1 "
                        + "SVG in millimetres for toner transfer or photoresist etching. mirror flips left-right (use it "
                        + "for the top side in toner transfer), negative inverts the board area (negative resist), "
                        + "drillHoles (default true) knocks out drill centres, marginMm defaults to 5. Set "
                        + "includeShapes to true to also receive the primitive shapes in paper millimetres.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA),
                        req("layers", Map.of("type", "array", "minItems", 1, "maxItems", 5, "items",
                                Map.of("type", "string", "enum", ARTWORK_LAYERS))),
                        opt("mirror", Map.of("type", "boolean")), opt("negative", Map.of("type", "boolean")),
                        opt("drillHoles", Map.of("type", "boolean")),
                        opt("marginMm", Map.of("type", "number", "minimum", 0, "maximum", 50)),
                        opt("includeShapes", Map.of("type", "boolean"))),
                args -> {
                    List<String> layers = args.strings("layers");
                    layers.forEach(layer -> {
                        if (!ARTWORK_LAYERS.contains(layer)) {
                            throw new IllegalArgumentException("layers must contain only " + ARTWORK_LAYERS);
                        }
                    });
                    var artwork = api.artwork(args.uuid("projectId"), new ArtworkRequest(layers,
                            args.has("mirror") && args.bool("mirror"), args.has("negative") && args.bool("negative"),
                            !args.has("drillHoles") || args.bool("drillHoles"), args.optionalNumber("marginMm")));
                    if (args.has("includeShapes") && args.bool("includeShapes")) {
                        return artwork;
                    }
                    var summary = new LinkedHashMap<String, Object>();
                    summary.put("projectId", artwork.projectId());
                    summary.put("revision", artwork.revision());
                    summary.put("layers", artwork.layers());
                    summary.put("mirror", artwork.mirror());
                    summary.put("negative", artwork.negative());
                    summary.put("widthMm", artwork.widthMm());
                    summary.put("heightMm", artwork.heightMm());
                    summary.put("shapeCount", artwork.shapes().size());
                    summary.put("svg", artwork.svg());
                    return summary;
                });
        add(tools, "simulation.export_spice", "Export SPICE netlist",
                "Write the analog circuit as a SPICE3/ngspice netlist (node 0 is ground) with warnings for parts "
                        + "that were approximated or left out.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.exportSpice(args.uuid("projectId")));
        add(tools, "assembly.get_scene", "3D assembly scene",
                "Read the 3D assembly: board, component bodies, pads and traces as positioned solids (mm, Z up).",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.assembly(args.uuid("projectId")));
        add(tools, "assembly.check", "3D assembly check", "Read mechanical findings (collisions, overhangs) and height.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> {
                    var scene = api.assembly(args.uuid("projectId"));
                    return Map.of("projectId", scene.projectId(), "revision", scene.revision(),
                            "maxHeightMm", scene.maxHeightMm(), "solids", scene.solids().size(),
                            "findings", scene.findings());
                });
        add(tools, "project.get_history", "Undo/redo state",
                "Read whether the project can be undone or redone and which revision each would restore.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA)), args -> api.history(args.uuid("projectId")));
        add(tools, "project.preview_changes", "Preview change set",
                "Dry-run an atomic list of operations and return the resulting changes and diagnostics without saving. "
                        + "Selectors accept UUIDs, references (R1), REF.PIN pins and net names.",
                Kind.READ, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("operations", operationsSchema()), opt("includeSnapshot", Map.of("type", "boolean"))),
                args -> {
                    UUID projectId = args.uuid("projectId");
                    var changes = changeSet(args, false);
                    var result = trim(api.previewChanges(projectId, changes),
                            args.has("includeSnapshot") && args.bool("includeSnapshot"));
                    Map<String, Object> response = mapper.convertValue(result, new TypeReference<>() { });
                    response.put("previewToken", previewToken(projectId, changes));
                    response.put("approval", "Show these changes to the user; pass previewToken to "
                            + "project.apply_changes with the same expectedRevision and operations to apply them.");
                    return response;
                });
        // ---- Live simulation (server-side sessions; the design itself is never modified) ----
        add(tools, "simulation.live_start", "Start live simulation",
                "Start a live (interactive) transient simulation of the current revision on the server. It keeps "
                        + "running at timeScale simulated seconds per wall-clock second (default 0.01) until stopped "
                        + "or idle for 60 s. For deterministic experiments start with paused=true, then use "
                        + "simulation.live_input and simulation.live_control action=step. Traces are the probe "
                        + "parts (probe-voltage, probe-current, probe-logic) or the first nets.",
                Kind.SESSION, List.of(req("projectId", UUID_SCHEMA),
                        opt("timeScale", Map.of("type", "number", "minimum", 1e-7, "maximum", 10)),
                        opt("timeStepS", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("zeroInitialConditions", Map.of("type", "boolean")),
                        opt("paused", Map.of("type", "boolean"))),
                args -> liveSummary(api.startLive(args.uuid("projectId"), new LiveStart(args.optionalNumber("timeStepS"),
                        args.optionalNumber("timeScale"),
                        args.has("zeroInitialConditions") ? args.bool("zeroInitialConditions") : null,
                        args.has("paused") ? args.bool("paused") : null)), 0));
        add(tools, "simulation.live_state", "Live simulation state",
                "Poll a live session: status, simulated time, node voltages, part states (LEDs lit, buzzers "
                        + "sounding, switch positions, probe readings), alerts (LED overcurrent, resistor "
                        + "overpower, short circuits) plus the events and waveform samples after the sinceEvent/"
                        + "sinceSample cursors (pass back lastEvent/lastSample). Samples are thinned to maxSamples "
                        + "(default 50).",
                Kind.READ, List.of(req("sessionId", UUID_SCHEMA),
                        opt("sinceEvent", Map.of("type", "integer", "minimum", 0)),
                        opt("sinceSample", Map.of("type", "integer", "minimum", 0)),
                        opt("maxSamples", Map.of("type", "integer", "minimum", 0, "maximum", 2000))),
                args -> liveSummary(api.liveFrame(args.uuid("sessionId"),
                        args.has("sinceEvent") ? args.longValue("sinceEvent") : 0,
                        args.has("sinceSample") ? args.longValue("sinceSample") : 0),
                        args.integer("maxSamples", 0, 2000, 50)));
        add(tools, "simulation.live_input", "Interact with live simulation",
                "Operate an interactive part in a running live session, like a user clicking it: toggle/open/close "
                        + "a switch, press/release a push button, high/low/toggle a logic input. The change takes "
                        + "effect on the next simulation step; it is not saved to the design.",
                Kind.SESSION, List.of(req("sessionId", UUID_SCHEMA), req("reference", TEXT),
                        req("action", Map.of("type", "string", "enum", LIVE_INPUTS))),
                args -> liveSummary(api.liveInput(args.uuid("sessionId"), new LiveInput(args.string("reference"),
                        args.choice("action", LIVE_INPUTS))), 0));
        add(tools, "simulation.live_control", "Control live simulation",
                "pause or resume a live session, step it by stepS simulated seconds (default one time step; works "
                        + "while paused) or change its speed (timeScale simulated seconds per wall second).",
                Kind.SESSION, List.of(req("sessionId", UUID_SCHEMA),
                        req("action", Map.of("type", "string", "enum", LIVE_CONTROLS)),
                        opt("timeScale", Map.of("type", "number", "minimum", 1e-7, "maximum", 10)),
                        opt("stepS", Map.of("type", "number", "exclusiveMinimum", 0))),
                args -> liveSummary(api.liveControl(args.uuid("sessionId"), new LiveControl(args.choice("action", LIVE_CONTROLS),
                        args.optionalNumber("timeScale"), args.optionalNumber("stepS"))), 0));
        add(tools, "simulation.live_stop", "Stop live simulation", "Stop a live session and free its resources.",
                Kind.SESSION, List.of(req("sessionId", UUID_SCHEMA)), args -> {
                    UUID sessionId = args.uuid("sessionId");
                    api.stopLive(sessionId);
                    return Map.of("sessionId", sessionId, "stopped", true);
                });
        if (!policy.allowMutations()) {
            return List.copyOf(tools);
        }
        // ---- Mutations (one revision per call, all-or-nothing) ----
        add(tools, "project.create", "Create project", "Create an empty project with one sheet and a default board.",
                Kind.WRITE, List.of(req("name", TEXT)), args -> api.create(new CreateProject(args.string("name"))));
        add(tools, "project.create_from_sample", "Create project from sample",
                "Create a new project as a copy of a built-in sample (see project.list_samples): schematic, placed "
                        + "and routed board, ground pour and silkscreen.",
                Kind.WRITE, List.of(req("sampleId", TEXT)), args -> api.createFromSample(args.string("sampleId")));
        add(tools, "project.apply_changes", "Apply change set",
                "Atomically apply a list of operations as a single new revision. "
                        + (policy.allowDestructive() ? "" : "Destructive operations are disabled by policy. ")
                        + (policy.requirePreview() ? "Every change set must first be previewed with "
                        + "project.preview_changes and approved by the user; pass the returned previewToken. "
                        : "Change sets with destructive operations must first be previewed with "
                        + "project.preview_changes and approved by the user; pass the returned previewToken. "
                        + "Use project.preview_changes first for large edits."),
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("operations", operationsSchema()), opt("previewToken", TEXT),
                        opt("includeSnapshot", Map.of("type", "boolean"))),
                args -> trim(api.applyChanges(args.uuid("projectId"), changeSet(args, true)),
                        args.has("includeSnapshot") && args.bool("includeSnapshot")));
        add(tools, "schematic.place_component", "Place component",
                "Place a library part on the schematic. Properties default to the part defaults.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("definitionId", TEXT), req("reference", TEXT), req("xMm", NUMBER), req("yMm", NUMBER),
                        opt("rotation", ROTATION), opt("properties", PROPERTIES)),
                args -> single(args, new PlaceOp(args.string("definitionId"), args.string("reference"),
                        args.number("xMm"), args.number("yMm"), args.optionalInteger("rotation"),
                        args.has("properties") ? args.properties("properties") : null, null)));
        add(tools, "schematic.move_component", "Move component", "Move and optionally rotate a schematic symbol.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("component", SELECTOR), req("xMm", NUMBER), req("yMm", NUMBER), opt("rotation", ROTATION)),
                args -> single(args, new MoveOp(args.string("component"), args.number("xMm"), args.number("yMm"),
                        args.optionalInteger("rotation"))));
        add(tools, "schematic.connect_pins", "Connect pins",
                "Connect two or more pins into one net, merging existing nets. Name is optional.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("pins", Map.of("type", "array", "minItems", 2, "maxItems", 1000, "items", PIN)),
                        opt("name", TEXT)),
                args -> single(args, new ConnectOp(args.optionalString("name"), args.strings("pins"))));
        add(tools, "schematic.set_properties", "Set properties",
                "Set component parameter values such as resistance, capacitance, voltage or switch state.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("component", SELECTOR), req("properties", PROPERTIES)),
                args -> single(args, new SetPropertiesOp(args.string("component"), args.properties("properties"))));
        add(tools, "schematic.draw_wire", "Draw wire",
                "Draw a schematic wire (graphics) from a pin to a pin through optional bend points (mm). Leave from "
                        + "or to empty for a free end at the first/last point, for example a T on a wire of net. "
                        + "The pins (and net) are connected as with schematic.connect_pins. A wire with two free ends "
                        + "goes on sheet (ID or name; default first sheet); wires cannot join pins on different sheets.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        opt("from", PIN), opt("to", PIN), opt("net", TEXT),
                        opt("points", schema(new TypeReference<List<PointView>>() { }.getType())), opt("name", TEXT),
                        opt("sheet", TEXT)),
                args -> single(args, new DrawWireOp(args.optionalString("from"), args.optionalString("to"),
                        args.optionalString("net"), args.has("points") ? operationReader.convertValue(
                        args.values.get("points"), new TypeReference<List<PointView>>() { }) : null,
                        args.optionalString("name"), args.optionalString("sheet"))));
        add(tools, "schematic.place_net_label", "Place net label",
                "Label a pin (or a point on net) with a net name. The net is renamed to name, or merged into an "
                        + "existing net of that name, so equal labels connect pins without wires. An unconnected "
                        + "labelled pin becomes a one-pin net. Labels are global: equal labels on different sheets "
                        + "connect too. A point label is shown on sheet (ID or name; default first sheet). port=true "
                        + "makes it a hierarchical port of a child sheet, shown as a sheet pin on the child's symbol in "
                        + "the parent; connect a parent pin to it with draw_wire from=<pin> net=<port net>. Manage "
                        + "sheets with add_sheet (parent makes a child sheet), rename_sheet, move_to_sheet, "
                        + "move_sheet_symbol and delete_sheet in project.apply_changes.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("name", TEXT), opt("pin", PIN), opt("net", TEXT), opt("xMm", NUMBER), opt("yMm", NUMBER),
                        opt("sheet", TEXT), opt("port", Map.of("type", "boolean"))),
                args -> single(args, new PlaceNetLabelOp(args.string("name"), args.optionalString("pin"),
                        args.optionalString("net"), args.optionalNumber("xMm"), args.optionalNumber("yMm"),
                        args.optionalString("sheet"), args.has("port") ? args.bool("port") : null)));
        add(tools, "parts.define", "Define custom part",
                "Create or replace a project part: pins, optional parameters, pads (a physical footprint; omit for "
                        + "a schematic-only part), courtyard and body. Kind defaults to generic (no simulation model). "
                        + "Existing instances are re-pinned by pin number.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("part", schema(PartSpec.class))),
                args -> single(args, new DefinePartOp(operationReader.convertValue(args.values.get("part"),
                        PartSpec.class))));
        add(tools, "pcb.sync_board", "Sync board", "Place every physical schematic component that is not on the board.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION)),
                args -> single(args, new SyncBoardOp()));
        add(tools, "pcb.place_footprint", "Place footprint", "Move a footprint on the board (mm, rotation in degrees).",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("component", SELECTOR), req("xMm", NUMBER), req("yMm", NUMBER), opt("rotation", ROTATION)),
                args -> single(args, new PlaceFootprintOp(args.string("component"), args.number("xMm"),
                        args.number("yMm"), args.optionalInteger("rotation"))));
        add(tools, "pcb.route", "Route connection",
                "Route an orthogonal trace between two placed pads on the same net.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("from", PIN), req("to", PIN),
                        opt("layer", Map.of("type", "string", "enum", List.of("top", "bottom"))),
                        opt("widthMm", Map.of("type", "number", "exclusiveMinimum", 0))),
                args -> single(args, new RouteOp(args.string("from"), args.string("to"),
                        args.optionalString("layer"), args.optionalNumber("widthMm"))));
        add(tools, "pcb.add_via", "Add via",
                "Add a through via on a net at (xMm, yMm); diameter defaults to 0.8 mm and drill to 0.4 mm.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("net", TEXT), req("xMm", NUMBER), req("yMm", NUMBER),
                        opt("diameterMm", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("drillMm", Map.of("type", "number", "exclusiveMinimum", 0))),
                args -> single(args, new AddViaOp(args.string("net"), args.number("xMm"), args.number("yMm"),
                        args.optionalNumber("diameterMm"), args.optionalNumber("drillMm"))));
        add(tools, "pcb.add_zone", "Add copper zone",
                "Add a copper pour on a net bounded by a polygon (board mm, at least 3 points). The fill keeps "
                        + "clearanceMm (default 0.3) from other nets and only keeps islands touching the net; it "
                        + "connects same-net pads like traces. Layer defaults to bottom.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("net", TEXT), req("outline", schema(new TypeReference<List<PointView>>() { }.getType())),
                        opt("layer", Map.of("type", "string", "enum", List.of("top", "bottom"))),
                        opt("clearanceMm", Map.of("type", "number", "exclusiveMinimum", 0))),
                args -> single(args, new AddZoneOp(args.string("net"), args.optionalString("layer"),
                        operationReader.convertValue(args.values.get("outline"),
                                new TypeReference<List<PointView>>() { }), args.optionalNumber("clearanceMm"))));
        add(tools, "pcb.autoroute", "Autoroute",
                "Route the unrouted connections (all nets, or only nets) on both layers with vias, keeping the "
                        + "board clearance. Connections that cannot be routed stay as airwires and are listed in "
                        + "the changes. Check pcb.get_analysis afterwards.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        opt("nets", Map.of("type", "array", "maxItems", 1000, "items", TEXT)),
                        opt("widthMm", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("viaDiameterMm", Map.of("type", "number", "exclusiveMinimum", 0)),
                        opt("viaDrillMm", Map.of("type", "number", "exclusiveMinimum", 0))),
                args -> single(args, new AutorouteOp(args.has("nets") ? args.strings("nets") : null,
                        args.optionalNumber("widthMm"), args.optionalNumber("viaDiameterMm"),
                        args.optionalNumber("viaDrillMm"))));
        add(tools, "pcb.set_trace_layer", "Move traces to layer",
                "Move traces to the top or bottom copper layer: either the listed trace IDs or every trace of net. "
                        + "Vias are kept; check pcb.get_analysis for connections that now need a via.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("layer", Map.of("type", "string", "enum", List.of("top", "bottom"))),
                        opt("traces", Map.of("type", "array", "maxItems", 10_000, "items", UUID_SCHEMA)),
                        opt("net", TEXT)),
                args -> single(args, new SetTraceLayerOp(args.has("traces") ? operationReader.convertValue(
                        args.values.get("traces"), new TypeReference<List<UUID>>() { }) : null,
                        args.optionalString("net"), args.string("layer"))));
        add(tools, "pcb.add_text", "Add silkscreen text",
                "Add silkscreen text centred on (xMm, yMm): printable ASCII up to 100 characters, layer top or "
                        + "bottom (mirrored) defaulting to top, height 0.5-20 mm (default 1.5), rotation 0/90/180/270. "
                        + "Edit or delete it with update_board_text / delete_board_text in project.apply_changes.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("text", Map.of("type", "string", "minLength", 1, "maxLength", 100)),
                        req("xMm", NUMBER), req("yMm", NUMBER),
                        opt("layer", Map.of("type", "string", "enum", List.of("top", "bottom"))),
                        opt("heightMm", Map.of("type", "number", "minimum", 0.5, "maximum", 20)),
                        opt("rotation", ROTATION)),
                args -> single(args, new AddBoardTextOp(args.string("text"), args.optionalString("layer"),
                        args.number("xMm"), args.number("yMm"), args.optionalNumber("heightMm"),
                        args.optionalInteger("rotation"))));
        add(tools, "project.import_spice", "Import SPICE netlist",
                "Create a new project from a SPICE netlist (R, C, L, DC V sources, D, Q, M and .model cards). "
                        + "Node 0 gets a ground symbol; other nodes become nets. Returns the snapshot and warnings.",
                Kind.WRITE, List.of(req("netlist", Map.of("type", "string", "minLength", 1, "maxLength", 1_048_576)),
                        opt("name", TEXT)),
                args -> api.importSpice(new SpiceImport(args.optionalString("name"), args.string("netlist"))));
        add(tools, "project.undo", "Undo",
                "Undo the latest edit (by anyone: the app, REST or MCP) by restoring the previous content as a new "
                        + "revision. Reversible with project.redo.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION)),
                args -> trim(api.undo(args.uuid("projectId"), new HistoryStep(args.longValue("expectedRevision"))),
                        false));
        add(tools, "project.redo", "Redo", "Reapply the most recently undone edit as a new revision.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION)),
                args -> trim(api.redo(args.uuid("projectId"), new HistoryStep(args.longValue("expectedRevision"))),
                        false));
        add(tools, "comment.add", "Add comment",
                "Leave a review comment pinned to a component (UUID or reference such as R1), on the whole project "
                        + "(omit component), or reply to a thread (parentId of its first comment). Comments do not "
                        + "change the design or its revision.",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), opt("component", TEXT), opt("parentId", UUID_SCHEMA),
                        req("body", COMMENT)),
                args -> {
                    UUID projectId = args.uuid("projectId");
                    UUID component = args.has("component") ? componentId(projectId, args.string("component")) : null;
                    return api.addComment(projectId, new NewComment(component,
                            args.has("parentId") ? args.uuid("parentId") : null, args.string("body")));
                });
        add(tools, "comment.update", "Edit or resolve comment",
                "Change a comment's text (author only) and/or resolve or reopen its thread (author or editor; "
                        + "first comment of the thread).",
                Kind.WRITE, List.of(req("projectId", UUID_SCHEMA), req("commentId", UUID_SCHEMA), opt("body", COMMENT),
                        opt("resolved", Map.of("type", "boolean"))),
                args -> api.updateComment(args.uuid("projectId"), args.uuid("commentId"), new CommentUpdate(
                        args.has("body") ? args.string("body") : null,
                        args.has("resolved") ? args.bool("resolved") : null)));
        if (!policy.allowDestructive()) {
            return List.copyOf(tools);
        }
        add(tools, "schematic.delete_component", "Delete component",
                "Delete a component, its pins from nets and its board placement.",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("component", SELECTOR)),
                args -> single(args, new DeleteComponentOp(args.string("component"))));
        add(tools, "pcb.import_kicad", "Import KiCad board",
                "Replace the board layout with a KiCad .kicad_pcb (KiCad 6 to 9) as one undoable revision. "
                        + "Footprints are matched to components by reference and tracks, vias and zones to nets by "
                        + "name; the outline comes from the Edge.Cuts bounding box. Only F.Cu and B.Cu copper and "
                        + "silkscreen texts are imported; skipped items are listed in warnings. The schematic is "
                        + "unchanged.",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION),
                        req("content", Map.of("type", "string", "minLength", 1, "maxLength", 20_000_000))),
                args -> {
                    var imported = api.importKiCad(args.uuid("projectId"),
                            new KiCadImport(args.longValue("expectedRevision"), args.string("content")));
                    return new KiCadImportResult(trim(imported.result(), false), imported.placements(),
                            imported.traces(), imported.vias(), imported.zones(), imported.texts(),
                            imported.warnings());
                });
        add(tools, "comment.delete", "Delete comment",
                "Delete a comment, and all replies when it starts a thread (author or project owner).",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("commentId", UUID_SCHEMA)), args -> {
                    api.deleteComment(args.uuid("projectId"), args.uuid("commentId"));
                    return Map.of("deleted", args.uuid("commentId"));
                });
        // Changing who can see a project is as sensitive as deleting it, so it shares the destructive gate.
        add(tools, "project.share", "Share project",
                "Give a user (principal ID from user.search) a role on a project, or change their role: VIEWER "
                        + "reads and simulates, EDITOR also edits, OWNER also shares and deletes. Owners only; "
                        + "OAuth2 mode only.",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("principalId", TEXT),
                        req("role", Map.of("type", "string", "enum", List.of("OWNER", "EDITOR", "VIEWER")))),
                args -> api.grantMember(args.uuid("projectId"),
                        new MemberGrant(args.string("principalId"), args.string("role"))));
        add(tools, "project.unshare", "Remove project member",
                "Remove a user's access to a project (owners), or leave it by passing your own principal ID. The "
                        + "last owner cannot be removed.",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("principalId", TEXT)),
                args -> api.revokeMember(args.uuid("projectId"), args.string("principalId")));
        add(tools, "project.delete", "Delete project", "Permanently delete a project at the expected revision.",
                Kind.DESTRUCTIVE, List.of(req("projectId", UUID_SCHEMA), req("expectedRevision", REVISION)), args -> {
                    api.delete(args.uuid("projectId"), args.longValue("expectedRevision"));
                    return Map.of("deleted", args.uuid("projectId"));
                });
        return List.copyOf(tools);
    }

    /** A component UUID, or the component with that reference (case-insensitive). */
    private UUID componentId(UUID projectId, String selector) {
        try {
            return UUID.fromString(selector.strip());
        } catch (IllegalArgumentException notAUuid) {
            return api.project(projectId).components().stream()
                    .filter(c -> c.reference().equalsIgnoreCase(selector.strip())).map(ComponentView::id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("No component with reference " + selector));
        }
    }

    private ChangeResult single(Args args, Operation operation) {
        var result = api.applyChanges(args.uuid("projectId"),
                new ChangeSet(args.longValue("expectedRevision"), List.of(operation)));
        return trim(result, false);
    }

    private ChangeSet changeSet(Args args, boolean applying) {
        List<Operation> operations;
        try {
            operations = operationReader.convertValue(args.values.get("operations"),
                    new TypeReference<List<Operation>>() { });
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid operations: " + rootMessage(e));
        }
        if (operations == null || operations.isEmpty() || operations.size() > 500) {
            throw new IllegalArgumentException("operations must contain 1..500 items");
        }
        if (applying && !policy.allowDestructive()) {
            for (int i = 0; i < operations.size(); i++) {
                if (operations.get(i).destructive()) {
                    throw new PolicyException("Operation " + (i + 1) + " is destructive and destructive MCP edits are "
                            + "disabled; ask the user to enable expanse.mcp.allow-destructive or perform it in the app.");
                }
            }
        }
        var changes = new ChangeSet(args.longValue("expectedRevision"), operations);
        if (applying && (policy.requirePreview() || operations.stream().anyMatch(Operation::destructive))) {
            String token = args.has("previewToken") ? args.string("previewToken") : "";
            if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
                    previewToken(args.uuid("projectId"), changes).getBytes(StandardCharsets.UTF_8))) {
                throw new PolicyException((token.isEmpty() ? "This change set needs approval: "
                        : "previewToken does not match this project revision and operation list: ")
                        + "call project.preview_changes with the same expectedRevision and operations, show the "
                        + "result to the user and pass its previewToken.");
            }
        }
        return changes;
    }

    private static byte[] randomKey() {
        var key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    /** HMAC of project, base revision and canonical operations: binds an approval to exactly what was previewed. */
    String previewToken(UUID projectId, ChangeSet changes) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(previewKey, "HmacSHA256"));
            mac.update((projectId + "|" + changes.expectedRevision() + "|").getBytes(StandardCharsets.UTF_8));
            mac.update(operationReader.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsBytes(changes.operations()));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal());
        } catch (GeneralSecurityException | JsonProcessingException e) {
            throw new IllegalStateException("Cannot compute preview token", e);
        }
    }

    private static ChangeResult trim(ChangeResult result, boolean includeSnapshot) {
        return includeSnapshot ? result : new ChangeResult(result.projectId(), result.baseRevision(), result.revision(),
                result.applied(), result.changes(), result.created(), result.diagnostics(), null);
    }

    /** A live frame with its samples evenly thinned to at most maxSamples (always keeping the latest). */
    static LiveFrame liveSummary(LiveFrame frame, int maxSamples) {
        var samples = frame.samples();
        if (samples.size() > maxSamples) {
            var kept = new ArrayList<LiveSampleView>();
            for (int i = 0; i < maxSamples; i++) {
                kept.add(samples.get(maxSamples == 1 ? samples.size() - 1
                        : (int) Math.round(i * (samples.size() - 1.0) / (maxSamples - 1))));
            }
            samples = kept;
        }
        return new LiveFrame(frame.sessionId(), frame.projectId(), frame.revision(), frame.status(), frame.message(),
                frame.timeScale(), frame.timeStepS(), frame.simTimeS(), frame.steps(), frame.lagging(),
                frame.lastEvent(), frame.lastSample(), frame.nodeVoltages(), frame.parts(), frame.alerts(),
                frame.events(), frame.traces(), List.copyOf(samples), frame.warnings());
    }

    static SimulationReport downsample(SimulationReport report, int maxPoints) {
        if (report.logicSeries() != null && !report.logicSeries().isEmpty()) {
            var series = new LinkedHashMap<String, List<LogicTransitionView>>();
            var truncated = new ArrayList<String>();
            report.logicSeries().forEach((net, transitions) -> {
                series.put(net, transitions.size() <= maxPoints ? transitions : transitions.subList(0, maxPoints));
                if (transitions.size() > maxPoints) {
                    truncated.add(net);
                }
            });
            if (truncated.isEmpty()) {
                return report;
            }
            var warnings = new ArrayList<>(report.warnings());
            warnings.add("Logic transitions truncated to the first " + maxPoints + " for " + String.join(", ",
                    truncated) + "; logicLevels still reports the final levels.");
            return new SimulationReport(report.projectId(), report.revision(), report.analysis(), report.engine(),
                    report.models(), report.nodeVoltages(), report.pinCurrents(), report.componentPower(),
                    report.time(), report.voltageSeries(), report.currentSeries(), report.logicLevels(), series,
                    warnings, report.diagnostics());
        }
        if (report.frequencyHz() != null && report.frequencyHz().size() > maxPoints) {
            int n = report.frequencyHz().size();
            Function<List<Double>, List<Double>> pick = evenly(n, maxPoints);
            var magnitude = new LinkedHashMap<String, List<Double>>();
            report.magnitudeDb().forEach((k, v) -> magnitude.put(k, pick.apply(v)));
            var phase = new LinkedHashMap<String, List<Double>>();
            report.phaseDeg().forEach((k, v) -> phase.put(k, pick.apply(v)));
            var warnings = new ArrayList<>(report.warnings());
            warnings.add("AC sweep down-sampled from " + n + " to " + maxPoints + " points.");
            return new SimulationReport(report.projectId(), report.revision(), report.analysis(), report.engine(),
                    report.models(), report.nodeVoltages(), report.pinCurrents(), report.componentPower(),
                    report.time(), report.voltageSeries(), report.currentSeries(), report.logicLevels(),
                    report.logicSeries(), warnings, report.diagnostics(), report.acSource(),
                    pick.apply(report.frequencyHz()), magnitude, phase);
        }
        if (report.time() == null || report.time().size() <= maxPoints) {
            return report;
        }
        int n = report.time().size();
        Function<List<Double>, List<Double>> pick = evenly(n, maxPoints);
        var voltages = new LinkedHashMap<String, List<Double>>();
        report.voltageSeries().forEach((k, v) -> voltages.put(k, pick.apply(v)));
        var currents = new LinkedHashMap<String, List<Double>>();
        report.currentSeries().forEach((k, v) -> currents.put(k, pick.apply(v)));
        var warnings = new ArrayList<>(report.warnings());
        warnings.add("Series down-sampled from " + n + " to " + maxPoints + " points.");
        return new SimulationReport(report.projectId(), report.revision(), report.analysis(), report.engine(),
                report.models(), report.nodeVoltages(), report.pinCurrents(), report.componentPower(),
                pick.apply(report.time()), voltages, currents, report.logicLevels(), report.logicSeries(), warnings,
                report.diagnostics());
    }

    private static Function<List<Double>, List<Double>> evenly(int n, int maxPoints) {
        var indices = new ArrayList<Integer>();
        for (int i = 0; i < maxPoints; i++) {
            indices.add((int) Math.round((double) i * (n - 1) / (maxPoints - 1)));
        }
        return series -> indices.stream().map(series::get).toList();
    }

    // ---- Tool plumbing ----

    private static Arg req(String name, Map<String, Object> schema) {
        return new Arg(name, schema, true);
    }

    private static Arg opt(String name, Map<String, Object> schema) {
        return new Arg(name, schema, false);
    }

    private void add(List<SyncToolSpecification> tools, String name, String title, String description, Kind kind,
                     List<Arg> arguments, Function<Args, Object> handler) {
        var properties = new LinkedHashMap<String, Object>();
        arguments.forEach(a -> properties.put(a.name(), a.schema()));
        var required = arguments.stream().filter(Arg::required).map(Arg::name).toList();
        String schema = serialize(Map.of("type", "object", "properties", properties, "required", required,
                "additionalProperties", false));
        var annotations = new McpSchema.ToolAnnotations(title, kind == Kind.READ, kind == Kind.DESTRUCTIVE
                || name.equals("project.apply_changes"), kind == Kind.READ, false, null);
        var tool = McpSchema.Tool.builder().name(name).title(title).description(description)
                .inputSchema(new JacksonMcpJsonMapper(mapper), schema).annotations(annotations).build();
        tools.add(SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> {
            Map<String, Object> values = request.arguments() == null ? Map.of() : request.arguments();
            try {
                for (String key : values.keySet()) {
                    if (!properties.containsKey(key)) {
                        throw new IllegalArgumentException("Unknown argument '" + key + "'; allowed: "
                                + properties.keySet());
                    }
                }
                for (String key : required) {
                    if (values.get(key) == null) {
                        throw new IllegalArgumentException("Missing required argument '" + key + "'");
                    }
                }
                return result(Map.of("data", handler.apply(new Args(values))), false);
            } catch (ConnectorException e) {
                return result(e.error(), true);
            } catch (PolicyException e) {
                return result(new ApiError("POLICY_DENIED", e.getMessage(), null), true);
            } catch (IllegalArgumentException e) {
                return result(new ApiError("INVALID_ARGUMENT", e.getMessage(), null), true);
            } catch (FeignException e) {
                return result(new ApiError("SERVER_UNAVAILABLE",
                        "Cannot contact the configured server; check URL, server state and credentials.", null), true);
            }
        }).build());
    }

    private McpSchema.CallToolResult result(Object value, boolean error) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(new McpSchema.TextContent(serialize(value)))).isError(error).build();
    }

    private String serialize(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize MCP response", e);
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? root.toString() : root.getMessage();
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    // ---- JSON schema for operations, derived from the shared DTO records ----

    static Map<String, Object> operationsSchema() {
        var variants = new ArrayList<Object>();
        for (JsonSubTypes.Type type : Operation.class.getAnnotation(JsonSubTypes.class).value()) {
            var object = new LinkedHashMap<>(recordSchema(type.value()));
            @SuppressWarnings("unchecked")
            var properties = new LinkedHashMap<>((Map<String, Object>) object.get("properties"));
            properties.put("op", Map.of("const", type.name()));
            var required = new ArrayList<String>();
            required.add("op");
            @SuppressWarnings("unchecked")
            var rest = (List<String>) object.get("required");
            required.addAll(rest);
            object.put("properties", properties);
            object.put("required", required);
            variants.add(object);
        }
        return Map.of("type", "array", "minItems", 1, "maxItems", 500, "items", Map.of("oneOf", variants),
                "description", "Operations applied in order as one atomic revision.");
    }

    private static Map<String, Object> recordSchema(Class<?> type) {
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();
        for (RecordComponent component : type.getRecordComponents()) {
            properties.put(component.getName(), schema(component.getGenericType()));
            var accessor = component.getAccessor();
            if (component.getType().isPrimitive() || accessor.isAnnotationPresent(NotBlank.class)
                    || accessor.isAnnotationPresent(NotNull.class)) {
                required.add(component.getName());
            }
        }
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> schema(Type type) {
        if (type == String.class) {
            return Map.of("type", "string");
        }
        if (type == UUID.class) {
            return UUID_SCHEMA;
        }
        if (type == double.class || type == Double.class) {
            return NUMBER;
        }
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class) {
            return Map.of("type", "integer");
        }
        if (type == boolean.class || type == Boolean.class) {
            return Map.of("type", "boolean");
        }
        if (type instanceof ParameterizedType parameterized) {
            Type raw = parameterized.getRawType();
            Type[] arguments = parameterized.getActualTypeArguments();
            if (raw == List.class) {
                return Map.of("type", "array", "items", schema(arguments[0]));
            }
            if (raw == Map.class) {
                return Map.of("type", "object", "additionalProperties", schema(arguments[1]));
            }
        }
        if (type instanceof Class<?> record && record.isRecord()) {
            return recordSchema(record);
        }
        throw new IllegalStateException("No JSON schema mapping for " + type);
    }

    private static final class PolicyException extends RuntimeException {
        PolicyException(String message) {
            super(message);
        }
    }

    /** Typed, validated access to raw tool arguments. */
    private static final class Args {
        private final Map<String, Object> values;

        Args(Map<String, Object> values) {
            this.values = values;
        }

        boolean has(String key) {
            return values.get(key) != null;
        }

        UUID uuid(String key) {
            Object value = values.get(key);
            if (!(value instanceof String text) || text.length() != 36) {
                throw new IllegalArgumentException(key + " must be a canonical UUID");
            }
            try {
                UUID id = UUID.fromString(text);
                if (id.toString().equalsIgnoreCase(text)) {
                    return id;
                }
            } catch (IllegalArgumentException ignored) {
                // reported below
            }
            throw new IllegalArgumentException(key + " must be a canonical UUID");
        }

        String string(String key) {
            String value = optionalString(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(key + " must be a non-blank string");
            }
            return value;
        }

        String choice(String key, List<String> allowed) {
            String value = string(key);
            if (!allowed.contains(value)) {
                throw new IllegalArgumentException(key + " must be one of " + allowed);
            }
            return value;
        }

        String optionalString(String key) {
            Object value = values.get(key);
            if (value == null) {
                return null;
            }
            if (!(value instanceof String text) || text.length() > 240) {
                throw new IllegalArgumentException(key + " must be a string of at most 240 characters");
            }
            return text;
        }

        double number(String key) {
            Double value = optionalNumber(key);
            if (value == null) {
                throw new IllegalArgumentException(key + " must be a number");
            }
            return value;
        }

        Double optionalNumber(String key) {
            Object value = values.get(key);
            if (value == null) {
                return null;
            }
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                throw new IllegalArgumentException(key + " must be a finite number");
            }
            return number.doubleValue();
        }

        Integer optionalInteger(String key) {
            return has(key) ? integer(key, Integer.MIN_VALUE, Integer.MAX_VALUE, 0) : null;
        }

        int integer(String key, int minimum, int maximum, int fallback) {
            Object value = values.get(key);
            if (value == null) {
                return fallback;
            }
            if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                    || number.doubleValue() != Math.rint(number.doubleValue())
                    || number.doubleValue() < minimum || number.doubleValue() > maximum) {
                throw new IllegalArgumentException(key + " must be an integer between " + minimum + " and " + maximum);
            }
            return number.intValue();
        }

        long longValue(String key) {
            Object value = values.get(key);
            if (!(value instanceof Number number) || number.doubleValue() < 0
                    || number.doubleValue() != Math.rint(number.doubleValue())) {
                throw new IllegalArgumentException(key + " must be a non-negative integer");
            }
            return number.longValue();
        }

        boolean bool(String key) {
            if (!(values.get(key) instanceof Boolean value)) {
                throw new IllegalArgumentException(key + " must be a boolean");
            }
            return value;
        }

        List<String> strings(String key) {
            if (!(values.get(key) instanceof List<?> list)) {
                throw new IllegalArgumentException(key + " must be an array of strings");
            }
            return list.stream().map(item -> {
                if (!(item instanceof String text) || text.isBlank()) {
                    throw new IllegalArgumentException(key + " must contain only non-blank strings");
                }
                return text;
            }).toList();
        }

        Map<String, String> properties(String key) {
            if (!(values.get(key) instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException(key + " must be an object of string values");
            }
            var result = new LinkedHashMap<String, String>();
            map.forEach((k, v) -> {
                if (!(v instanceof String) && !(v instanceof Number) && !(v instanceof Boolean)) {
                    throw new IllegalArgumentException(key + "." + k + " must be a string");
                }
                result.put(String.valueOf(k), String.valueOf(v));
            });
            return result;
        }

        <T> List<T> page(List<T> items) {
            int offset = integer("offset", 0, Integer.MAX_VALUE, 0);
            int limit = integer("limit", 1, 100, 50);
            return items.stream().skip(offset).limit(limit).toList();
        }
    }
}
