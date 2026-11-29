package net.talaatharb.expanse.pcb;

import static org.assertj.core.api.Assertions.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.talaatharb.expanse.domain.Design;
import net.talaatharb.expanse.domain.Design.Point;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Via;
import net.talaatharb.expanse.domain.Design.Zone;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.library.ComponentLibrary;
import net.talaatharb.expanse.schematic.SchematicEditor;
import org.junit.jupiter.api.Test;

class CopperTest {
    private final ComponentLibrary library = new ComponentLibrary();
    private final SchematicEditor editor = new SchematicEditor();
    private final BoardEditor board = new BoardEditor();
    private final BoardAnalyzer analyzer = new BoardAnalyzer();
    private Project project = Project.create("Copper Demo");

    @Test
    void zoneFillConnectsSameNetPadsAndKeepsClearanceFromOtherNets() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("GND", "R1.1", "R2.1");
        connect("SIG", "R1.2", "R2.2");
        project = board.place(project, project.component("R1").id(), 20, 20, 0);
        project = board.place(project, project.component("R2").id(), 20, 40, 0);
        assertThat(analyzer.analyze(project).airwires()).hasSize(2);

        UUID gnd = net("GND");
        project = board.addZone(project, new Zone(UUID.randomUUID(), gnd, "bottom",
                List.of(new Point(2, 2), new Point(78, 2), new Point(78, 58), new Point(2, 58)), 0.3));
        var report = analyzer.analyze(project);
        assertThat(report.airwires()).extracting(BoardAnalyzer.Airwire::netName).containsExactly("SIG");
        assertThat(report.findings()).extracting(BoardAnalyzer.Finding::code)
                .doesNotContain("PCB_SHORT", "PCB_CLEARANCE", "PCB_ZONE_EMPTY");

        var fill = report.fills().getFirst();
        assertThat(fill.islands()).hasSize(1);
        double clearance = 0.3;
        for (var pad : report.pads()) {
            if (pad.netId().equals(gnd)) {
                continue;
            }
            var padRect = new PcbGeometry.Rect(pad.xMm(), pad.yMm(), pad.widthMm(), pad.heightMm());
            for (var rect : fill.rects()) {
                assertThat(PcbGeometry.rectToRect(rect.rect(), padRect)).isGreaterThanOrEqualTo(clearance - 1e-9);
            }
        }
    }

    @Test
    void zoneWithoutSameNetCopperIsReportedEmpty() {
        place("R1", "builtin.resistor");
        connect("GND", "R1.1", "R1.2");
        project = board.place(project, project.component("R1").id(), 60, 50, 0);
        project = board.addZone(project, new Zone(UUID.randomUUID(), net("GND"), "top",
                List.of(new Point(2, 2), new Point(20, 2), new Point(20, 20)), 0.3));
        assertThat(codes()).contains("PCB_ZONE_EMPTY");
    }

    @Test
    void viasJoinTracesOnBothLayersAndAreCheckedForClearance() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A", "R1.1", "R2.1");
        connect("B", "R1.2", "R2.2");
        project = board.place(project, project.component("R1").id(), 20, 20, 0);
        project = board.place(project, project.component("R2").id(), 20, 40, 0);
        var r1 = pad("R1", "1");
        var r2 = pad("R2", "1");
        UUID a = net("A");
        project = board.addTrace(project, UUID.randomUUID(), a, "top", 0.4,
                List.of(new Point(r1.xMm(), r1.yMm()), new Point(r1.xMm() - 5, r1.yMm()),
                        new Point(r1.xMm() - 5, 30)));
        project = board.addTrace(project, UUID.randomUUID(), a, "bottom", 0.4,
                List.of(new Point(r2.xMm() - 5, 30), new Point(r2.xMm() - 5, r2.yMm()),
                        new Point(r2.xMm(), r2.yMm())));
        assertThat(analyzer.analyze(project).airwires()).extracting(BoardAnalyzer.Airwire::netName).contains("A");
        project = board.addVia(project, new Via(UUID.randomUUID(), a, r1.xMm() - 5, 30, 0.8, 0.4));
        assertThat(analyzer.analyze(project).airwires()).extracting(BoardAnalyzer.Airwire::netName)
                .containsExactly("B");

        project = board.addVia(project, new Via(UUID.randomUUID(), net("B"), r1.xMm() - 5.5, 30, 0.8, 0.4));
        assertThat(codes()).contains("PCB_SHORT");
        project = board.addVia(project, new Via(UUID.randomUUID(), a, 200, 30, 0.8, 0.4));
        assertThat(codes()).contains("PCB_VIA_OUTSIDE_BOARD");
        assertThatThrownBy(() -> board.deleteVia(project, UUID.randomUUID()))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("VIA_NOT_FOUND"));
    }

    @Test
    void autorouterRoutesEveryConnectionWithoutDesignRuleErrors() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        place("R3", "builtin.resistor");
        place("Q1", "builtin.npn");
        connect("A", "R1.2", "R2.1", "Q1.B");
        connect("B", "R2.2", "R3.1");
        connect("C", "R1.1", "R3.2", "Q1.C");
        project = board.syncFromSchematic(project);
        var routed = board.autoroute(project, new AutoRouter.Options(Set.of(), 0.4, 0.8, 0.4));
        assertThat(routed.result().unrouted()).isEmpty();
        assertThat(routed.result().routed()).isEqualTo(routed.result().attempted()).isEqualTo(5);
        project = routed.project();
        var report = analyzer.analyze(project);
        assertThat(report.airwires()).isEmpty();
        assertThat(report.findings()).filteredOn(f -> f.severity().equals("ERROR")).isEmpty();
        assertThat(report.findings()).extracting(BoardAnalyzer.Finding::code).doesNotContain("PCB_CLEARANCE");
        assertThat(board.autoroute(project, new AutoRouter.Options(Set.of(), 0.4, 0.8, 0.4)).result().attempted())
                .isZero();
    }

    @Test
    void autorouterUsesTheBottomLayerAndViasAroundBlockingCopper() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A", "R1.1", "R2.1");
        connect("WALL", "R1.2", "R2.2");
        project = board.setBoard(project, 60, 40, 1.6, 0.2);
        project = board.place(project, project.component("R1").id(), 15, 20, 0);
        project = board.place(project, project.component("R2").id(), 45, 20, 0);
        // A top-layer wall across the board forces net A onto the bottom layer.
        project = board.addTrace(project, UUID.randomUUID(), net("WALL"), "top", 1.0,
                List.of(new Point(30, 0.8), new Point(30, 39.2)));
        project = board.addTrace(project, UUID.randomUUID(), net("WALL"), "bottom", 1.0,
                List.of(new Point(30, 0.8), new Point(30, 19)));
        var routed = board.autoroute(project, new AutoRouter.Options(Set.of(net("A")), 0.3, 0.8, 0.4));
        assertThat(routed.result().unrouted()).isEmpty();
        assertThat(routed.result().traces()).extracting(t -> t.layer()).contains("bottom");
        var report = analyzer.analyze(routed.project());
        assertThat(report.airwires()).extracting(BoardAnalyzer.Airwire::netName).containsOnly("WALL");
        assertThat(report.findings()).extracting(BoardAnalyzer.Finding::code)
                .doesNotContain("PCB_SHORT", "PCB_CLEARANCE");
    }

    @Test
    void fabricationExportContainsGerbersDrillBomAndPlacement() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        place("Q1", "builtin.npn");
        connect("A", "R1.1", "R2.1", "Q1.B");
        project = editor.setProperties(project, project.component("R2").id(), Map.of("resistance", "10k"));
        project = board.syncFromSchematic(project);
        project = board.autoroute(project, new AutoRouter.Options(Set.of(), 0.4, 0.8, 0.4)).project();
        UUID a = net("A");
        project = board.addVia(project, new Via(UUID.randomUUID(), a, 70, 50, 0.8, 0.4));
        project = board.addZone(project, new Zone(UUID.randomUUID(), a, "bottom",
                List.of(new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)), 0.3));

        var files = new FabricationExporter().export(project);
        assertThat(files).extracting(FabricationExporter.FabricationFile::name).containsExactly(
                "Copper_Demo-F_Cu.gbr", "Copper_Demo-B_Cu.gbr", "Copper_Demo-F_Mask.gbr", "Copper_Demo-B_Mask.gbr",
                "Copper_Demo-F_SilkS.gbr", "Copper_Demo-B_SilkS.gbr", "Copper_Demo-Edge_Cuts.gbr",
                "Copper_Demo.drl", "Copper_Demo-BOM.csv", "Copper_Demo-positions.csv", "Copper_Demo-netlist.ipc",
                "Copper_Demo-job.gbrjob");
        Map<String, String> byName = new java.util.HashMap<>();
        files.forEach(f -> byName.put(f.name(), f.content()));

        String top = byName.get("Copper_Demo-F_Cu.gbr");
        assertThat(top).startsWith("%TF.GenerationSoftware").contains("%FSLAX46Y46*%", "%MOMM*%", "%ADD10")
                .endsWith("M02*\n");
        String bottom = byName.get("Copper_Demo-B_Cu.gbr");
        assertThat(bottom).contains("G36*", "G37*");
        assertThat(byName.get("Copper_Demo-F_Mask.gbr")).contains("%LPD*%");
        assertThat(byName.get("Copper_Demo-Edge_Cuts.gbr")).contains("X80000000Y60000000D01*");

        String drill = byName.get("Copper_Demo.drl");
        assertThat(drill).startsWith("M48").contains("METRIC", "T1C", "X70.000Y50.000").endsWith("M30\n");
        long holes = drill.lines().filter(l -> l.startsWith("X")).count();
        assertThat(holes).isEqualTo(PcbGeometry.pads(project).size() + project.board().vias().size());

        assertThat(byName.get("Copper_Demo-BOM.csv").lines()).containsExactly(
                "Item,Quantity,References,Value,Part,Footprint",
                "1,1,Q1,NPN transistor (TO-92),NPN transistor (TO-92),TO-92_Inline",
                "2,1,R1,1k,Resistor,R_Axial_P10.16mm",
                "3,1,R2,10k,Resistor,R_Axial_P10.16mm");
        assertThat(byName.get("Copper_Demo-positions.csv").lines()).hasSize(4)
                .first().isEqualTo("Designator,Value,Package,PosX,PosY,Rotation,Side");
    }

    @Test
    void ipcNetlistAndGerberJobDescribeTheBoard() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A very long net name", "R1.1", "R2.1");
        project = board.syncFromSchematic(project);
        UUID a = net("A very long net name");
        project = board.addVia(project, new Via(UUID.randomUUID(), a, 70, 50, 0.8, 0.4));
        var files = new FabricationExporter().export(project);
        String ipc = files.stream().filter(f -> f.name().endsWith(".ipc")).findFirst().orElseThrow().content();
        var r1 = pad("R1", "1");
        assertThat(ipc.lines()).contains("P  UNITS CUST 1", "P  NNAME1     A very long net name").last()
                .isEqualTo("999");
        String record = ipc.lines().filter(l -> l.startsWith("317NNAME1") && l.contains("R1    -1")).findFirst()
                .orElseThrow();
        assertThat(record.substring(20, 26)).isEqualTo("R1    ");
        assertThat(record.substring(26, 31)).isEqualTo("-1   ");
        assertThat(record.substring(32, 41)).isEqualTo(String.format(java.util.Locale.ROOT, "D%04dPA00",
                Math.round(r1.drillMm() * 1000)));
        assertThat(record.substring(41, 57)).isEqualTo(String.format(java.util.Locale.ROOT, "X+%06dY+%06d",
                Math.round(r1.xMm() * 1000), Math.round(r1.yMm() * 1000)));
        assertThat(record.substring(57, 71)).matches("X\\d{4}Y\\d{4}R000");
        assertThat(record.substring(72, 74)).isEqualTo("S0");
        assertThat(ipc.lines().filter(l -> l.startsWith("317") && l.substring(20, 26).equals("VIA   "))).singleElement()
                .satisfies(l -> assertThat(l).contains("X+070000Y+050000").endsWith("S3"));
        assertThat(ipc.lines().filter(l -> l.startsWith("317N/C"))).hasSize(2);

        String job = files.stream().filter(f -> f.name().endsWith(".gbrjob")).findFirst().orElseThrow().content();
        assertThat(job).contains("\"LayerNumber\": 2", "\"Size\": {\"X\": 80.0000, \"Y\": 60.0000}",
                "{\"Path\": \"Copper_Demo-F_Cu.gbr\", \"FileFunction\": \"Copper,L1,Top\", \"FilePolarity\": \"Positive\"}",
                "\"FileFunction\": \"Soldermask,Bot\", \"FilePolarity\": \"Negative\"");
        assertThat(job.chars().filter(c -> c == '{').count()).isEqualTo(job.chars().filter(c -> c == '}').count());
    }

    @Test
    void kicadBoardRoundTripsPlacementsCopperZonesAndTexts() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        place("Q1", "builtin.npn");
        connect("A", "R1.1", "R2.1", "Q1.B");
        connect("B", "R1.2", "Q1.C");
        project = board.syncFromSchematic(project);
        project = board.place(project, project.component("Q1").id(), 60, 30, 90);
        project = board.autoroute(project, new AutoRouter.Options(Set.of(), 0.4, 0.8, 0.4)).project();
        UUID a = net("A");
        project = board.addVia(project, new Via(UUID.randomUUID(), a, 70, 50, 0.8, 0.4));
        project = board.addZone(project, new Zone(UUID.randomUUID(), a, "bottom",
                List.of(new Point(1, 1), new Point(79, 1), new Point(79, 59), new Point(1, 59)), 0.3));
        project = board.addText(project, new Design.BoardText(UUID.randomUUID(), "Rev \"2\"", "bottom", 40, 5, 2,
                180));
        Project original = project;

        String kicad = new KiCadExporter().export(original);
        assertThat(kicad).startsWith("(kicad_pcb (version 20240108)").contains("(net 1 \"A\")",
                "(property \"Reference\" \"Q1\"", "(at 60 30 90)", "(layer \"Edge.Cuts\")",
                "(gr_text \"Rev \\\"2\\\"\" (at 40 55 180) (layer \"B.SilkS\")", "(justify mirror)");
        SExpression.parse(kicad);

        Project moved = board.place(original, original.component("R1").id(), 5, 5, 0);
        moved = moved.withBoard(moved.board().withCopper(List.of(), List.of(), List.of()).withTexts(List.of())
                .resized(100, 100, 1.0, original.board().clearanceMm()));
        var result = new KiCadImporter().apply(moved, kicad);
        Design.Board imported = result.project().board();
        Design.Board expected = original.board();
        assertThat(result.warnings()).isEmpty();
        assertThat(imported.widthMm()).isEqualTo(80);
        assertThat(imported.heightMm()).isEqualTo(60);
        assertThat(imported.thicknessMm()).isEqualTo(1.6);
        java.util.Comparator<Double> close = (x, y) -> Math.abs(x - y) < 1e-6 ? 0 : Double.compare(x, y);
        assertThat(imported).usingRecursiveComparison().withComparatorForType(close, Double.class)
                .ignoringCollectionOrderInFields("placements").isEqualTo(expected);
        assertThat(result.placements()).isEqualTo(3);
    }

    @Test
    void kicadImportMapsForeignBoardsAndWarnsAboutUnsupportedItems() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("GND", "R1.1", "R2.1");
        String foreign = """
                (kicad_pcb (version 20221018) (generator pcbnew)
                  (general (thickness 1.2))
                  (net 0 "")
                  (net 1 "gnd")
                  (net 2 "VCC")
                  (module "R" (layer "F.Cu") (at 120 80 30)
                    (fp_text reference "R1" (at 0 0) (layer "F.SilkS")))
                  (footprint "X" (layer "B.Cu") (at 140 90)
                    (property "Reference" "U9"))
                  (gr_line (start 100 50) (end 150 50) (layer "Edge.Cuts") (width 0.1))
                  (gr_line (start 150 50) (end 150 100) (layer "Edge.Cuts") (width 0.1))
                  (gr_arc (start 100 100) (mid 95 75) (end 100 50) (layer "Edge.Cuts") (width 0.1))
                  (segment (start 110 60) (end 120 60) (width 0.3) (layer "F.Cu") (net 1))
                  (segment (start 120 60) (end 120 70) (width 0.3) (layer "F.Cu") (net 1))
                  (segment (start 110 60) (end 120 60) (width 0.3) (layer "In1.Cu") (net 1))
                  (segment (start 110 65) (end 120 65) (width 0.3) (layer "F.Cu") (net 2))
                  (arc (start 130 60) (mid 135 65) (end 140 60) (width 0.25) (layer "B.Cu") (net 1))
                  (via (at 125 75) (size 0.9) (drill 0.45) (layers "F.Cu" "B.Cu") (net 1))
                  (zone (net 1) (net_name "gnd") (layers "F&B.Cu") (connect_pads (clearance 0.4))
                    (polygon (pts (xy 101 51) (xy 149 51) (xy 149 99) (xy 101 99))))
                  (zone (net 0) (net_name "") (layer "F.Cu") (keepout (tracks not_allowed))
                    (polygon (pts (xy 101 51) (xy 102 51) (xy 102 52))))
                  (gr_text "Hello\\nworld" (at 125 95 0) (layer "F.SilkS") (effects (font (size 1.2 1.2))))
                  (gr_text "fab note" (at 125 95) (layer "F.Fab"))
                  (dimension (type aligned))
                )
                """;
        var result = new KiCadImporter().apply(project, foreign);
        var b = result.project().board();
        assertThat(b.widthMm()).isCloseTo(55, within(1e-6));
        assertThat(b.heightMm()).isEqualTo(50);
        assertThat(b.thicknessMm()).isEqualTo(1.2);
        assertThat(b.placements()).singleElement().satisfies(p -> {
            assertThat(p.xMm()).isCloseTo(25, within(1e-6));
            assertThat(p.yMm()).isCloseTo(20, within(1e-6));
            assertThat(p.rotation()).isEqualTo(0);
        });
        UUID gnd = net("GND");
        assertThat(b.traces()).hasSize(2);
        assertThat(b.traces().getFirst().points()).hasSize(3);
        assertThat(b.traces().getFirst().points().getFirst()).isEqualTo(new Point(15, 40));
        assertThat(b.traces().get(1).layer()).isEqualTo("bottom");
        assertThat(b.traces().get(1).points().size()).isGreaterThan(3);
        assertThat(b.vias()).singleElement().satisfies(v -> assertThat(v.netId()).isEqualTo(gnd));
        assertThat(b.zones()).extracting(Zone::layer).containsExactly("top", "bottom");
        assertThat(b.zones().getFirst().clearanceMm()).isEqualTo(0.4);
        assertThat(b.texts()).singleElement().satisfies(t -> assertThat(t.text()).isEqualTo("Hello world"));
        assertThat(String.join("\n", result.warnings())).contains("rotated 30", "U9", "VCC", "inner layers",
                "keepout", "not on a silkscreen layer", "1 dimension");

        assertThatThrownBy(() -> new KiCadImporter().apply(project, "(not_a_board)"))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("KICAD_INVALID"));
        assertThatThrownBy(() -> new KiCadImporter().apply(project, "(kicad_pcb (version 1)"))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("KICAD_INVALID"));
    }

    @Test
    void dxfAndZipExportsAreWellFormed() throws Exception {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A", "R1.1", "R2.1");
        project = board.syncFromSchematic(project);
        project = board.route(project, UUID.randomUUID(), pin("R1", "1"), pin("R2", "1"), "top", 0.4);
        project = board.addText(project, new Design.BoardText(UUID.randomUUID(), "DXF", "top", 40, 50, 2, 0));
        var exports = new BoardExports();

        var dxf = exports.export(project, "dxf");
        assertThat(dxf.name()).isEqualTo("Copper_Demo.dxf");
        List<String> lines = new String(dxf.bytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList();
        assertThat(lines.size() % 2).isZero();
        for (int i = 0; i < lines.size(); i += 2) {
            assertThat(lines.get(i).strip()).as("group code at line %d", i + 1).matches("\\d+");
        }
        assertThat(lines).startsWith("0", "SECTION", "2", "HEADER").endsWith("0", "EOF")
                .contains("AC1009", "EDGE", "F_CU", "B_CU", "F_SILK", "B_SILK", "DRILL", "SOLID", "CIRCLE");
        long polylines = lines.stream().filter("POLYLINE"::equals).count();
        assertThat(polylines).isEqualTo(lines.stream().filter("SEQEND"::equals).count()).isGreaterThan(3);

        var zip = exports.export(project, "fabrication-zip");
        assertThat(zip.binary()).isTrue();
        assertThat(zip.name()).isEqualTo("Copper_Demo-fabrication.zip");
        List<String> entries = new java.util.ArrayList<>();
        try (var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip.bytes()))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.add(entry.getName());
                assertThat(in.readAllBytes()).isNotEmpty();
            }
        }
        assertThat(entries).hasSize(12).contains("Copper_Demo-F_Cu.gbr", "Copper_Demo-job.gbrjob");
        assertThat(exports.export(project, "fabrication-zip").bytes()).isEqualTo(zip.bytes());
        assertThat(exports.export(project, "kicad").name()).isEqualTo("Copper_Demo.kicad_pcb");
        assertThatThrownBy(() -> exports.export(project, "eagle"))
                .isInstanceOfSatisfying(DesignException.class,
                        e -> assertThat(e.code()).isEqualTo("EXPORT_UNKNOWN_FORMAT"));
    }

    @Test
    void tracesMoveBetweenLayersAndSilkscreenTextIsEditedPlottedAndChecked() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A", "R1.1", "R2.1");
        project = board.syncFromSchematic(project);
        UUID trace = UUID.randomUUID();
        project = board.route(project, trace, pin("R1", "1"), pin("R2", "1"), "top", 0.4);

        project = board.setTraceLayer(project, Set.of(trace), "bottom");
        assertThat(project.board().traces()).singleElement().satisfies(t -> assertThat(t.layer()).isEqualTo("bottom"));
        assertThatThrownBy(() -> board.setTraceLayer(project, Set.of(UUID.randomUUID()), "top"))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("TRACE_NOT_FOUND"));

        UUID top = UUID.randomUUID();
        UUID bottom = UUID.randomUUID();
        project = board.addText(project, new Design.BoardText(top, "Rev a", "top", 40, 50, 2, 0));
        project = board.addText(project, new Design.BoardText(bottom, "BACK", "bottom", 40, 10, 1.5, 0));
        assertThat(codes()).doesNotContain("PCB_SILK_OUTSIDE_BOARD");
        project = board.updateText(project, new Design.BoardText(top, "Rev a", "top", 79, 50, 2, 90));
        assertThat(codes()).doesNotContain("PCB_SILK_OUTSIDE_BOARD");
        project = board.updateText(project, new Design.BoardText(top, "Rev a", "top", 79, 50, 2, 0));
        assertThat(codes()).contains("PCB_SILK_OUTSIDE_BOARD");

        var files = new FabricationExporter().export(project);
        String front = files.stream().filter(f -> f.name().endsWith("-F_SilkS.gbr")).findFirst().orElseThrow()
                .content();
        String back = files.stream().filter(f -> f.name().endsWith("-B_SilkS.gbr")).findFirst().orElseThrow()
                .content();
        assertThat(front).contains("%TF.FileFunction,Legend,Top*%", "C,0.120000*%", "C,0.240000*%");
        assertThat(back).contains("%TF.FileFunction,Legend,Bot*%", "%ADD10C,0.180000*%").contains("D01*");

        project = board.deleteText(project, bottom);
        assertThat(project.board().texts()).extracting(Design.BoardText::id).containsExactly(top);
        assertThatThrownBy(() -> board.deleteText(project, bottom))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("TEXT_NOT_FOUND"));
    }

    @Test
    void artworkPrintsSelectedLayersAtOneToOneMirroredAndNegative() {
        place("R1", "builtin.resistor");
        place("R2", "builtin.resistor");
        connect("A", "R1.1", "R2.1");
        project = board.syncFromSchematic(project);
        project = board.route(project, UUID.randomUUID(), pin("R1", "1"), pin("R2", "1"), "bottom", 0.5);
        project = board.addText(project, new Design.BoardText(UUID.randomUUID(), "TOP", "top", 40, 50, 2, 0));
        var renderer = new ArtworkRenderer();
        var r1 = pad("R1", "1");
        int padCount = PcbGeometry.pads(project).size();

        var plain = renderer.render(project, new ArtworkRenderer.Options(List.of("bottom-copper"), false, false,
                true, 5));
        assertThat(plain.widthMm()).isEqualTo(90);
        assertThat(plain.heightMm()).isEqualTo(70);
        assertThat(plain.shapes()).filteredOn(s -> s.kind().equals("line")).singleElement()
                .satisfies(s -> assertThat(s.widthMm()).isEqualTo(0.5));
        assertThat(plain.shapes()).filteredOn(s -> s.kind().equals("rect")).hasSize(padCount)
                .anySatisfy(s -> {
                    assertThat(s.xMm() + s.widthMm() / 2).isCloseTo(5 + r1.xMm(), within(1e-9));
                    assertThat(s.yMm() + s.heightMm() / 2).isCloseTo(5 + 60 - r1.yMm(), within(1e-9));
                });
        assertThat(plain.shapes()).filteredOn(ArtworkRenderer.Shape::clear).hasSize(padCount)
                .allSatisfy(s -> assertThat(s.kind()).isEqualTo("circle"));
        assertThat(plain.svg()).startsWith("<?xml").contains("width=\"90mm\" height=\"70mm\"",
                "viewBox=\"0 0 90 70\"", "stroke-width=\"0.5\"").endsWith("</svg>\n");

        var mirrored = renderer.render(project, new ArtworkRenderer.Options(List.of("bottom-copper"), true, true,
                false, 0));
        assertThat(mirrored.shapes().getFirst()).satisfies(s -> {
            assertThat(s.kind()).isEqualTo("rect");
            assertThat(s.clear()).isFalse();
            assertThat(s.widthMm()).isEqualTo(80);
        });
        assertThat(mirrored.shapes().subList(1, mirrored.shapes().size())).allSatisfy(s ->
                assertThat(s.clear()).isTrue());
        assertThat(mirrored.shapes()).anySatisfy(s -> assertThat(s.xMm() + s.widthMm() / 2)
                .isCloseTo(80 - r1.xMm(), within(1e-9)));

        var silk = renderer.render(project, new ArtworkRenderer.Options(List.of("top-silk", "outline"), false,
                false, true, 2));
        assertThat(silk.shapes()).isNotEmpty().allSatisfy(s -> assertThat(s.kind()).isEqualTo("line"));
        assertThat(silk.shapes().getLast().points()).hasSize(5);

        assertThatThrownBy(() -> new ArtworkRenderer.Options(List.of("inner-1"), false, false, false, 5))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("inner-1");
        assertThatThrownBy(() -> new ArtworkRenderer.Options(List.of(), false, false, false, 5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void strokeFontCentresRotatesAndMirrorsEveryPrintableCharacter() {
        StringBuilder all = new StringBuilder();
        for (char c = 32; c < 127; c++) {
            all.append(c);
        }
        var strokes = StrokeFont.strokes(all.toString(), 0, 0, 6, 0, false);
        assertThat(strokes).isNotEmpty().allSatisfy(s -> assertThat(s).hasSizeGreaterThanOrEqualTo(2));

        var plain = StrokeFont.strokes("L", 10, 20, 6, 0, false);
        assertThat(plain.getFirst()).containsExactly(new Point(8, 23), new Point(8, 17), new Point(12, 17));
        var mirrored = StrokeFont.strokes("L", 10, 20, 6, 0, true);
        assertThat(mirrored.getFirst()).containsExactly(new Point(12, 23), new Point(12, 17), new Point(8, 17));
        var rotated = StrokeFont.strokes("L", 10, 20, 6, 90, false);
        assertThat(rotated.getFirst()).containsExactly(new Point(7, 18), new Point(13, 18), new Point(13, 22));
        assertThat(StrokeFont.strokes("abc", 0, 0, 3, 0, false)).isEqualTo(StrokeFont.strokes("ABC", 0, 0, 3, 0, false));
    }

    private UUID pin(String reference, String number) {
        return pad(reference, number).pinId();
    }

    private List<String> codes() {
        return analyzer.analyze(project).findings().stream().map(BoardAnalyzer.Finding::code).toList();
    }

    private UUID net(String name) {
        return project.nets().stream().filter(n -> n.name().equals(name)).findFirst().orElseThrow().id();
    }

    private PcbGeometry.PlacedPad pad(String reference, String number) {
        return PcbGeometry.pads(project).stream()
                .filter(p -> p.reference().equals(reference) && p.pinNumber().equals(number)).findFirst()
                .orElseThrow();
    }

    private void place(String reference, String definition) {
        project = editor.place(project, project.sheets().getFirst().id(), library.get(definition), reference,
                project.components().size() * 20.0, 0, 0, Map.of());
    }

    private UUID pin(String selector) {
        int dot = selector.lastIndexOf('.');
        return project.component(selector.substring(0, dot)).pin(selector.substring(dot + 1)).id();
    }

    private void connect(String name, String... pins) {
        project = editor.connect(project, name, Arrays.stream(pins).map(this::pin).toList());
    }

    @Test
    void footprintLegendsDrawBodyGraphicsAndKeepInkOffThePads() {
        for (var definition : library.all()) {
            var pads = definition.footprint().pads();
            var legend = FootprintLegend.local(definition);
            if (pads.isEmpty()) {
                assertThat(legend).as(definition.id()).isEmpty();
                continue;
            }
            assertThat(legend).as(definition.id()).hasSizeGreaterThan(1);
            for (var stroke : legend.subList(1, legend.size())) {
                for (var pad : pads) {
                    var rect = new PcbGeometry.Rect(pad.xMm(), pad.yMm(), pad.widthMm(), pad.heightMm());
                    for (int i = 0; i + 1 < stroke.size(); i++) {
                        assertThat(PcbGeometry.segmentToRect(stroke.get(i), stroke.get(i + 1), rect))
                                .as(definition.id()).isGreaterThanOrEqualTo(FootprintLegend.PAD_CLEARANCE_MM);
                    }
                }
            }
        }
        // resistor: courtyard, body and two leads; diode adds a two-line cathode band on the K (pin 2, +X) side
        assertThat(FootprintLegend.local(library.get("builtin.resistor"))).hasSize(4);
        var diode = FootprintLegend.local(library.get("builtin.diode"));
        assertThat(diode).hasSize(6);
        assertThat(diode.getLast().getFirst().xMm()).isPositive();
        // DIP: pin-1 notch on the top edge and a dot near pin 1 (top left)
        var dip = FootprintLegend.local(library.get("builtin.74hc00"));
        assertThat(dip).anySatisfy(s -> assertThat(s).allSatisfy(p -> assertThat(p.yMm()).isLessThanOrEqualTo(9.8 + 1e-6)
                .isGreaterThan(8.7)));
        assertThat(dip.getLast()).allSatisfy(p -> assertThat(p.xMm()).isNegative());

        place("D1", "builtin.diode");
        var component = project.component("D1");
        var rotated = new Design.Placement(component.id(), 20, 30, 90);
        var local = FootprintLegend.local(component.definition());
        var board = FootprintLegend.strokes(component, rotated);
        double[] offset = PcbGeometry.rotate(local.get(1).getFirst().xMm(), local.get(1).getFirst().yMm(), 90);
        assertThat(board.get(1).getFirst().xMm()).isCloseTo(20 + offset[0], within(1e-9));
        assertThat(board.get(1).getFirst().yMm()).isCloseTo(30 + offset[1], within(1e-9));
    }
}
