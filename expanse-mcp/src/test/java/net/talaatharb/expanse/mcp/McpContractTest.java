package net.talaatharb.expanse.mcp;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.junit.jupiter.api.Test;

class McpContractTest {
    @Test
    void readOnlyPolicyOverRealStdioExposesOnlyAnnotatedQueryTools() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        when(api.project(id)).thenReturn(new Snapshot(id, "MCP circuit", 7, List.of(), List.of(), List.of(),
                new BoardView(100, 80, 1.6, 0.2, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of()));
        try (var serverInput = new PipedInputStream(65536);
             var clientWrite = new PipedOutputStream(serverInput);
             var clientInput = new PipedInputStream(65536);
             var serverOutput = new PipedOutputStream(clientInput);
             var reader = new BufferedReader(new InputStreamReader(clientInput, StandardCharsets.UTF_8));
             var reads = Executors.newSingleThreadExecutor()) {
            var transport = new StdioServerTransportProvider(new JacksonMcpJsonMapper(mapper), serverInput, serverOutput);
            var server = McpServer.sync(transport).serverInfo("expanse-test", "0.1.0")
                    .tools(new WorkbenchTools(api, mapper, McpPolicy.readOnly()).specifications()).build();
            try {
                send(clientWrite, """
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"independent-test-peer","version":"1"}}}
                        """);
                JsonNode initialized = mapper.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                assertThat(initialized.path("result").path("serverInfo").path("name").asText()).isEqualTo("expanse-test");
                send(clientWrite, """
                        {"jsonrpc":"2.0","method":"notifications/initialized"}
                        {"jsonrpc":"2.0","id":2,"method":"tools/list"}
                        """);
                JsonNode discovered = mapper.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                JsonNode tools = discovered.path("result").path("tools");
                assertThat(tools.size()).isEqualTo(34);
                for (JsonNode tool : tools) {
                    assertThat(tool.path("name").asText()).doesNotContain("place", "apply", "connect", "delete", "create",
                            "share", "comment.add", "comment.update");
                    boolean liveSession = tool.path("name").asText().startsWith("simulation.live_")
                            && !tool.path("name").asText().equals("simulation.live_state");
                    assertThat(tool.path("annotations").path("readOnlyHint").asBoolean()).as(tool.toString())
                            .isEqualTo(!liveSession);
                    assertThat(tool.path("annotations").path("destructiveHint").asBoolean()).isFalse();
                    assertThat(tool.path("inputSchema").path("additionalProperties").asBoolean()).isFalse();
                }
                send(clientWrite, """
                        {"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"project.get_summary","arguments":{"projectId":"00000000-0000-0000-0000-000000000001"}}}
                        """);
                JsonNode queried = mapper.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                JsonNode summary = mapper.readTree(queried.path("result").path("content").get(0).path("text").asText());
                assertThat(summary.path("data").path("revision").asLong()).isEqualTo(7);
                verify(api).project(id);
                send(clientWrite, """
                        {"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"project.get_summary","arguments":{"projectId":"bad","unexpected":true}}}
                        """);
                JsonNode rejected = mapper.readTree(reads.submit(reader::readLine).get(10, TimeUnit.SECONDS));
                assertThat(rejected.has("error") || rejected.path("result").path("isError").asBoolean()).isTrue();
                verifyNoMoreInteractions(api);
            } finally {
                server.closeGracefully();
            }
        }
    }

    @Test
    void editingPolicyDispatchesChangeSetsAndRefusesDestructiveOperations() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000002");
        var applied = new ChangeResult(id, 3, 4, true, List.of("Placed R1"), List.of(), List.of(), null);
        when(api.applyChanges(eq(id), any())).thenReturn(applied);
        var tools = byName(new WorkbenchTools(api, mapper, McpPolicy.editing()).specifications());
        assertThat(tools).containsKeys("project.apply_changes", "schematic.place_component", "pcb.route",
                        "project.undo", "project.redo", "project.get_history", "schematic.draw_wire", "parts.define",
                        "parts.list")
                .doesNotContainKeys("project.delete", "schematic.delete_component", "pcb.import_kicad");
        assertThat(tools.get("project.apply_changes").tool().annotations().destructiveHint()).isTrue();
        assertThat(tools.get("schematic.place_component").tool().annotations().readOnlyHint()).isFalse();

        var placed = call(mapper, tools, "schematic.place_component", Map.of("projectId", id.toString(),
                "expectedRevision", 3, "definitionId", "builtin.resistor", "reference", "R1", "xMm", 10, "yMm", 5,
                "properties", Map.of("resistance", "4.7k")));
        assertThat(placed.path("data").path("revision").asLong()).isEqualTo(4);
        verify(api).applyChanges(id, new ChangeSet(3, List.of(new PlaceOp("builtin.resistor", "R1", 10, 5, null,
                Map.of("resistance", "4.7k"), null))));

        var operations = mapper.readValue("""
                [{"op":"connect_pins","pins":["R1.1","V1.+"]},{"op":"delete_component","component":"C1"}]""", List.class);
        var denied = call(mapper, tools, "project.apply_changes",
                Map.of("projectId", id.toString(), "expectedRevision", 4, "operations", operations));
        assertThat(denied.path("code").asText()).isEqualTo("POLICY_DENIED");

        var unknownField = mapper.readValue("[{\"op\":\"sync_board\",\"force\":true}]", List.class);
        assertThat(call(mapper, tools, "project.preview_changes", Map.of("projectId", id.toString(),
                "expectedRevision", 4, "operations", unknownField)).path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(call(mapper, tools, "schematic.place_component", Map.of("projectId", id.toString()))
                .path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        when(api.undo(id, new HistoryStep(4))).thenReturn(new ChangeResult(id, 4, 5, true,
                List.of("Undid revision 4; restored the content of revision 3"), List.of(), List.of(), null));
        assertThat(tools.get("project.undo").tool().annotations().destructiveHint()).isFalse();
        var undone = call(mapper, tools, "project.undo", Map.of("projectId", id.toString(), "expectedRevision", 4));
        assertThat(undone.path("data").path("revision").asLong()).isEqualTo(5);
        verify(api).undo(id, new HistoryStep(4));

        call(mapper, tools, "schematic.draw_wire", Map.of("projectId", id.toString(), "expectedRevision", 5,
                "from", "R1.2", "net", "VIN", "points", List.of(Map.of("xMm", 5, "yMm", 0))));
        verify(api).applyChanges(id, new ChangeSet(5, List.of(new DrawWireOp("R1.2", null, "VIN",
                List.of(new PointView(5, 0)), null))));
        call(mapper, tools, "parts.define", Map.of("projectId", id.toString(), "expectedRevision", 6, "part",
                Map.of("id", "sensor", "name", "Sensor", "pins", List.of(Map.of("number", "1", "name", "OUT",
                        "required", true)))));
        verify(api).applyChanges(id, new ChangeSet(6, List.of(new DefinePartOp(new PartSpec("sensor", null, "Sensor",
                null, List.of(new PinSpec("1", "OUT", true)), null, null, null, 0, 0, null, null)))));
        call(mapper, tools, "pcb.add_zone", Map.of("projectId", id.toString(), "expectedRevision", 7, "net", "GND",
                "outline", List.of(Map.of("xMm", 0, "yMm", 0), Map.of("xMm", 10, "yMm", 0),
                        Map.of("xMm", 10, "yMm", 10))));
        verify(api).applyChanges(id, new ChangeSet(7, List.of(new AddZoneOp("GND", null,
                List.of(new PointView(0, 0), new PointView(10, 0), new PointView(10, 10)), null))));
        call(mapper, tools, "pcb.autoroute", Map.of("projectId", id.toString(), "expectedRevision", 8,
                "nets", List.of("GND"), "widthMm", 0.3));
        verify(api).applyChanges(id, new ChangeSet(8, List.of(new AutorouteOp(List.of("GND"), 0.3, null, null))));
        UUID trace = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
        call(mapper, tools, "pcb.set_trace_layer", Map.of("projectId", id.toString(), "expectedRevision", 9,
                "traces", List.of(trace.toString()), "layer", "bottom"));
        verify(api).applyChanges(id, new ChangeSet(9, List.of(new SetTraceLayerOp(List.of(trace), null, "bottom"))));
        call(mapper, tools, "pcb.add_text", Map.of("projectId", id.toString(), "expectedRevision", 10,
                "text", "REV A", "xMm", 20, "yMm", 5, "layer", "bottom"));
        verify(api).applyChanges(id, new ChangeSet(10, List.of(new AddBoardTextOp("REV A", "bottom", 20, 5, null,
                null))));
        when(api.createFromSample("basic-rlc")).thenReturn(new Snapshot(id, "Basic RLC", 0, List.of(), List.of(),
                List.of(), null, List.of()));
        call(mapper, tools, "project.create_from_sample", Map.of("sampleId", "basic-rlc"));
        verify(api).createFromSample("basic-rlc");
        verifyNoMoreInteractions(api);

        var full = byName(new WorkbenchTools(api, mapper, McpPolicy.full()).specifications());
        assertThat(full).containsKeys("project.delete", "schematic.delete_component");
        assertThat(full.get("project.delete").tool().annotations().destructiveHint()).isTrue();
    }

    @Test
    void destructiveAndRequiredPreviewEditsNeedAMatchingPreviewToken() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000003");
        var result = new ChangeResult(id, 4, 5, true, List.of("Deleted C1"), List.of(), List.of(), null);
        when(api.previewChanges(eq(id), any())).thenReturn(result);
        when(api.applyChanges(eq(id), any())).thenReturn(result);
        var tools = byName(new WorkbenchTools(api, mapper, McpPolicy.full()).specifications());
        var deletion = mapper.readValue("[{\"op\":\"delete_component\",\"component\":\"C1\"}]", List.class);
        Map<String, Object> request = Map.of("projectId", id.toString(), "expectedRevision", 4, "operations", deletion);

        assertThat(call(mapper, tools, "project.apply_changes", request).path("code").asText())
                .isEqualTo("POLICY_DENIED");
        String token = call(mapper, tools, "project.preview_changes", request).path("data").path("previewToken")
                .asText();
        assertThat(token).isNotBlank();
        var stale = new java.util.HashMap<>(request);
        stale.put("expectedRevision", 5);
        stale.put("previewToken", token);
        assertThat(call(mapper, tools, "project.apply_changes", stale).path("code").asText())
                .isEqualTo("POLICY_DENIED");
        var approved = new java.util.HashMap<>(request);
        approved.put("previewToken", token);
        assertThat(call(mapper, tools, "project.apply_changes", approved).path("data").path("revision").asLong())
                .isEqualTo(5);
        verify(api).applyChanges(eq(id), any());

        var strict = byName(new WorkbenchTools(api, mapper, new McpPolicy(true, false, true)).specifications());
        var move = mapper.readValue("[{\"op\":\"move_component\",\"component\":\"R1\",\"xMm\":1,\"yMm\":2}]",
                List.class);
        Map<String, Object> moveRequest = Map.of("projectId", id.toString(), "expectedRevision", 4, "operations", move);
        assertThat(call(mapper, strict, "project.apply_changes", moveRequest).path("code").asText())
                .isEqualTo("POLICY_DENIED");
        assertThat(call(mapper, tools, "project.apply_changes", moveRequest).path("data").path("applied").asBoolean())
                .isTrue();
    }

    @Test
    void liveSimulationToolsDriveSessionsAndThinSamples() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID project = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID session = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
        var samples = java.util.stream.LongStream.rangeClosed(1, 100)
                .mapToObj(i -> new LiveSampleView(i, i * 1e-4, List.of(1.0 * i))).toList();
        var frame = new LiveFrame(session, project, 2, "paused", null, 0.01, 1e-5, 0.01, 1000, false, 3, 100,
                Map.of("VCC", 5.0), Map.of("D1", new LivePartView("D1", "led", true, 0.68, "13.6mA")), List.of(),
                List.of(new LiveEventView(3, 0.004, "B1", "input", "B1 pressed")), List.of("PI"), samples, List.of());
        when(api.startLive(project, new LiveStart(null, null, null, true))).thenReturn(frame);
        when(api.liveInput(session, new LiveInput("B1", "press"))).thenReturn(frame);
        when(api.liveControl(session, new LiveControl("step", null, 1e-3))).thenReturn(frame);
        when(api.liveFrame(session, 2, 50)).thenReturn(frame);
        var tools = byName(new WorkbenchTools(api, mapper, McpPolicy.readOnly()).specifications());

        var started = call(mapper, tools, "simulation.live_start", Map.of("projectId", project.toString(),
                "paused", true));
        assertThat(started.path("data").path("sessionId").asText()).isEqualTo(session.toString());
        assertThat(started.path("data").path("samples")).isEmpty();
        call(mapper, tools, "simulation.live_input", Map.of("sessionId", session.toString(), "reference", "B1",
                "action", "press"));
        call(mapper, tools, "simulation.live_control", Map.of("sessionId", session.toString(), "action", "step",
                "stepS", 1e-3));
        var state = call(mapper, tools, "simulation.live_state", Map.of("sessionId", session.toString(),
                "sinceEvent", 2, "sinceSample", 50, "maxSamples", 10));
        assertThat(state.path("data").path("parts").path("D1").path("active").asBoolean()).isTrue();
        assertThat(state.path("data").path("samples")).hasSize(10);
        assertThat(state.path("data").path("samples").get(9).path("seq").asLong()).isEqualTo(100);
        assertThat(call(mapper, tools, "simulation.live_input", Map.of("sessionId", session.toString(),
                "reference", "B1", "action", "smash")).path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        var stopped = call(mapper, tools, "simulation.live_stop", Map.of("sessionId", session.toString()));
        assertThat(stopped.path("data").path("stopped").asBoolean()).isTrue();
        verify(api).stopLive(session);
    }

    @Test
    void commentToolsPinCommentsByReferenceAndAreGatedByPolicy() throws Exception {
        var mapper = JsonMapper.builder().findAndAddModules().build();
        var api = mock(WorkbenchApi.class);
        UUID project = UUID.fromString("00000000-0000-0000-0000-000000000005");
        UUID r1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
        var component = new ComponentView(r1, null, "R1", "basic.resistor", "1", "Resistor", "resistor", 0, 0, 0,
                Map.of(), List.of(), true, List.of());
        when(api.project(project)).thenReturn(new Snapshot(project, "Review", 3, List.of(), List.of(component),
                List.of(), null, List.of()));
        var created = new CommentView(UUID.randomUUID(), project, null, r1, "token:owner", "owner", "Check the value",
                java.time.Instant.EPOCH, null, false, null);
        when(api.addComment(project, new NewComment(r1, null, "Check the value"))).thenReturn(created);
        var editing = byName(new WorkbenchTools(api, mapper, McpPolicy.editing()).specifications());
        assertThat(editing).containsKeys("comment.add", "comment.update", "comment.list", "project.list_revisions",
                "project.get_presence").doesNotContainKey("comment.delete");

        var added = call(mapper, editing, "comment.add", Map.of("projectId", project.toString(), "component", "r1",
                "body", "Check the value"));
        assertThat(added.path("data").path("componentId").asText()).isEqualTo(r1.toString());
        assertThat(call(mapper, editing, "comment.add", Map.of("projectId", project.toString(), "component", "C9",
                "body", "x")).path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void artworkToolReturnsSvgSummaryAndRejectsUnknownLayers() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID project = UUID.fromString("00000000-0000-0000-0000-000000000004");
        var view = new ArtworkView(project, 5, List.of("top-copper"), true, false, 90, 70, 80, 60,
                List.of(new ArtworkShapeView("circle", false, 10, 10, 1, 1, List.of())), "<svg/>");
        when(api.artwork(project, new ArtworkRequest(List.of("top-copper"), true, false, true, null)))
                .thenReturn(view);
        var tools = byName(new WorkbenchTools(api, mapper, McpPolicy.readOnly()).specifications());
        assertThat(tools.get("pcb.export_artwork").tool().annotations().readOnlyHint()).isTrue();

        var summary = call(mapper, tools, "pcb.export_artwork", Map.of("projectId", project.toString(),
                "layers", List.of("top-copper"), "mirror", true));
        assertThat(summary.path("data").path("svg").asText()).isEqualTo("<svg/>");
        assertThat(summary.path("data").path("shapeCount").asInt()).isEqualTo(1);
        assertThat(summary.path("data").has("shapes")).isFalse();
        var full = call(mapper, tools, "pcb.export_artwork", Map.of("projectId", project.toString(),
                "layers", List.of("top-copper"), "mirror", true, "includeShapes", true));
        assertThat(full.path("data").path("shapes")).hasSize(1);
        assertThat(call(mapper, tools, "pcb.export_artwork", Map.of("projectId", project.toString(),
                "layers", List.of("inner-1"))).path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void boardFileToolsExportFormatsAndImportKiCadOnlyWhenDestructiveEditsAreAllowed() throws Exception {
        var mapper = JsonMapper.builder().build();
        var api = mock(WorkbenchApi.class);
        UUID project = UUID.fromString("00000000-0000-0000-0000-000000000005");
        when(api.exportBoard(project, "kicad")).thenReturn(new BoardExportView(project, 3, "kicad", "b.kicad_pcb",
                "application/x-kicad-pcb", false, "(kicad_pcb)"));
        var tools = byName(new WorkbenchTools(api, mapper, McpPolicy.readOnly()).specifications());
        assertThat(tools.get("pcb.export_file").tool().annotations().readOnlyHint()).isTrue();
        var full = call(mapper, tools, "pcb.export_file", Map.of("projectId", project.toString(), "format", "kicad"));
        assertThat(full.path("data").path("content").asText()).isEqualTo("(kicad_pcb)");
        var brief = call(mapper, tools, "pcb.export_file", Map.of("projectId", project.toString(), "format", "kicad",
                "includeContent", false));
        assertThat(brief.path("data").path("characters").asInt()).isEqualTo(11);
        assertThat(brief.path("data").has("content")).isFalse();
        assertThat(call(mapper, tools, "pcb.export_file", Map.of("projectId", project.toString(), "format",
                "eagle")).path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        var change = new ChangeResult(project, 3, 4, true, List.of("Imported KiCad board"), List.of(), List.of(),
                null);
        when(api.importKiCad(project, new KiCadImport(3, "(kicad_pcb)")))
                .thenReturn(new KiCadImportResult(change, 2, 1, 0, 0, 0, List.of("Skipped U9")));
        var destructive = byName(new WorkbenchTools(api, mapper, McpPolicy.full()).specifications());
        assertThat(destructive.get("pcb.import_kicad").tool().annotations().destructiveHint()).isTrue();
        var imported = call(mapper, destructive, "pcb.import_kicad", Map.of("projectId", project.toString(),
                "expectedRevision", 3, "content", "(kicad_pcb)"));
        assertThat(imported.path("data").path("result").path("revision").asLong()).isEqualTo(4);
        assertThat(imported.path("data").path("warnings").get(0).asText()).isEqualTo("Skipped U9");
    }

    @Test
    @SuppressWarnings("unchecked")
    void operationSchemaIsDerivedFromTheSharedContractAndSeriesAreDownSampled() {
        var schema = WorkbenchTools.operationsSchema();
        @SuppressWarnings("unchecked")
        var variants = (List<Map<String, Object>>) ((Map<String, Object>) schema.get("items")).get("oneOf");
        assertThat(variants).hasSize(36);
        var place = variants.stream().filter(v -> ((Map<?, ?>) v.get("properties")).get("op")
                .equals(Map.of("const", "place_component"))).findFirst().orElseThrow();
        assertThat((List<Object>) place.get("required"))
                .containsExactly("op", "definitionId", "reference", "xMm", "yMm");

        var time = java.util.stream.IntStream.range(0, 1001).mapToObj(i -> i * 1e-3).toList();
        var report = new SimulationReport(UUID.randomUUID(), 1, "transient", "e", "m", Map.of(), Map.of(), Map.of(),
                time, Map.of("OUT", time), Map.of(), Map.of(), Map.of(), List.of(), List.of());
        var small = WorkbenchTools.downsample(report, 11);
        assertThat(small.time()).hasSize(11).startsWith(0.0).endsWith(1.0);
        assertThat(small.voltageSeries().get("OUT")).isEqualTo(small.time());
        assertThat(small.warnings()).hasSize(1);

        var transitions = time.stream().map(t -> new LogicTransitionView(t, "1")).toList();
        var logic = new SimulationReport(UUID.randomUUID(), 1, "logic", "e", "m", Map.of(), Map.of(), Map.of(),
                List.of(), Map.of(), Map.of(), Map.of("CLK", "1", "Q", "0"),
                Map.of("CLK", transitions, "Q", transitions.subList(0, 3)), List.of(), List.of());
        var trimmed = WorkbenchTools.downsample(logic, 11);
        assertThat(trimmed.logicSeries().get("CLK")).hasSize(11);
        assertThat(trimmed.logicSeries().get("Q")).hasSize(3);
        assertThat(trimmed.logicLevels()).containsEntry("CLK", "1");
        assertThat(trimmed.warnings()).singleElement().asString().contains("CLK").doesNotContain("Q,");

        var ac = new SimulationReport(UUID.randomUUID(), 1, "ac", "e", "m", Map.of("OUT", 0.0), Map.of(), Map.of(),
                List.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of(), List.of(), "V1", time,
                Map.of("OUT", time), Map.of("OUT", time));
        var sweep = WorkbenchTools.downsample(ac, 11);
        assertThat(sweep.frequencyHz()).hasSize(11).startsWith(0.0).endsWith(1.0);
        assertThat(sweep.magnitudeDb().get("OUT")).isEqualTo(sweep.frequencyHz());
        assertThat(sweep.phaseDeg().get("OUT")).isEqualTo(sweep.frequencyHz());
        assertThat(sweep.acSource()).isEqualTo("V1");
        assertThat(sweep.warnings()).singleElement().asString().contains("AC sweep");
    }

    private static Map<String, SyncToolSpecification> byName(List<SyncToolSpecification> specifications) {
        var map = new java.util.LinkedHashMap<String, SyncToolSpecification>();
        specifications.forEach(s -> map.put(s.tool().name(), s));
        return map;
    }

    @SuppressWarnings("unchecked")
    private static JsonNode call(com.fasterxml.jackson.databind.ObjectMapper mapper,
                                 Map<String, SyncToolSpecification> tools, String name, Map<String, ?> arguments)
            throws Exception {
        var result = tools.get(name).callHandler().apply(null,
                new McpSchema.CallToolRequest(name, (Map<String, Object>) arguments));
        return mapper.readTree(((McpSchema.TextContent) result.content().getFirst()).text());
    }

    private static void send(PipedOutputStream stream, String message) throws Exception {
        stream.write(message.getBytes(StandardCharsets.UTF_8));
        stream.flush();
    }
}
