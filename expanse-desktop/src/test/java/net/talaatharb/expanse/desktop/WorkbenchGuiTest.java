package net.talaatharb.expanse.desktop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testfx.api.FxRobot;
import org.testfx.api.FxToolkit;
import org.testfx.util.WaitForAsyncUtils;

/**
 * End-to-end GUI journeys: the real desktop, driven by a robot (headless Monocle by default), against the real server
 * started as the local-mode child process. Run with {@code -Dexpanse.ui-tests.headless=false} to watch.
 */
@Tag("gui")
class WorkbenchGuiTest extends FxRobot {
    @TempDir
    static Path temp;
    private static WorkbenchApplication app;

    @BeforeAll
    static void launch() throws Exception {
        Path jar = Path.of(System.getProperty("expanse.ui-tests.server-jar",
                "../expanse-server/target/expanse-server-0.1.0-SNAPSHOT.jar")).toAbsolutePath();
        Assumptions.assumeTrue(Files.isRegularFile(jar), "Build expanse-server first; missing " + jar);
        if (!"false".equals(System.getProperty("expanse.ui-tests.headless"))) {
            Map.of("testfx.robot", "glass", "testfx.headless", "true", "glass.platform", "Monocle",
                    "monocle.platform", "Headless", "prism.order", "sw", "java.awt.headless", "true",
                    "headless.geometry", "1600x1000-32").forEach(System::setProperty);
        }
        System.setProperty("testfx.setup.timeout", "120000");
        int port;
        try (var socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        FxToolkit.registerPrimaryStage();
        app = (WorkbenchApplication) FxToolkit.setupApplication(WorkbenchApplication.class,
                "--expanse.server-url=http://127.0.0.1:" + port, "--expanse.data-dir=" + temp.resolve("data"),
                "--expanse.settings-file=" + temp.resolve("settings.properties"),
                "--expanse.local-server-jar=" + jar, "--expanse.collaboration.local=true");
        settle();
        WaitForAsyncUtils.waitFor(30, TimeUnit.SECONDS, () -> !palette().getItems().isEmpty());
    }

    @AfterAll
    static void close() throws Exception {
        WorkbenchApplication.fileDialog = null;
        if (app != null) {
            FxToolkit.cleanupApplication(app);
            FxToolkit.cleanupStages();
        }
    }

    @Test
    void buildSimulateSaveAndReopenACircuit() throws Exception {
        newProject("Divider");
        placePart("DC voltage source", 10, 20);
        placePart("Resistor", 30, 10);
        placePart("Resistor", 30, 30);
        placePart("Ground", 10, 45);
        assertThat(project().components()).extracting(ComponentView::reference)
                .containsExactly("V1", "R1", "R2", "GND1");

        wire("V1", 0, "R1", 0);
        wire("R1", 1, "R2", 0);
        wire("R2", 1, "GND1", 0);
        wire("V1", 1, "GND1", 0);
        assertThat(project().nets()).hasSize(3);
        assertThat(project().nets()).flatExtracting(NetView::wires).hasSize(4);
        assertThat(netOf("V1", 1).pinIds()).hasSize(3);

        push(KeyCode.F9);
        settle();
        assertThat(status()).startsWith("Simulation finished");
        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(0));

        Path file = temp.resolve("divider.json");
        WorkbenchApplication.fileDialog = save -> file.toFile();
        push(KeyCode.SHORTCUT, KeyCode.S);
        settle();
        assertThat(Files.readString(file)).contains("\"R2\"", "\"GND1\"");

        placePart("Resistor", 50, 10);
        assertThat(project().components()).hasSize(5);
        push(KeyCode.SHORTCUT, KeyCode.O);
        clickButton("Don't save");
        clickButton("Use the file");
        settle();
        assertThat(project().components()).extracting(ComponentView::reference)
                .containsExactly("V1", "R1", "R2", "GND1");
        assertThat(project().nets()).flatExtracting(NetView::wires).hasSize(4);
    }

    @Test
    void undoAndRedoRestoreTheSchematic() throws Exception {
        newProject("History");
        placePart("Resistor", 20, 20);
        assertThat(project().components()).hasSize(1);
        push(KeyCode.SHORTCUT, KeyCode.Z);
        settle();
        assertThat(project().components()).isEmpty();
        push(KeyCode.SHORTCUT, KeyCode.Y);
        settle();
        assertThat(project().components()).extracting(ComponentView::reference).containsExactly("R1");
    }

    @Test
    void keyboardSelectsAndNudgesPartsAndTheCanvasDescribesThem() throws Exception {
        newProject("Keyboard");
        placePart("Resistor", 20, 20);
        placePart("Capacitor", 40, 20);
        push(KeyCode.ESCAPE);
        clickOn(screen(80, 60));
        settle();
        push(KeyCode.PAGE_DOWN);
        settle();
        assertThat(selected()).containsExactly("C1");
        push(KeyCode.PAGE_DOWN);
        settle();
        assertThat(selected()).containsExactly("R1");
        double x = component("R1").xMm();
        push(KeyCode.RIGHT);
        settle();
        assertThat(component("R1").xMm()).isCloseTo(x + Symbols.GRID, within(1e-6));
        var canvas = lookup("#schematic-canvas").query();
        assertThat(fx(canvas::getAccessibleText)).startsWith("Schematic of Keyboard: 2 components")
                .contains("Selected R1");
        assertThat(fx(canvas::getAccessibleHelp)).contains("Page Down");
        assertThat(fx(() -> lookup("#workbench-status").query().getScene().getRoot().lookupAll(".button").stream()
                .filter(n -> n instanceof Button b && "\u25b6 Run live".equals(b.getText()))
                .map(Node::getAccessibleText).findFirst().orElseThrow())).isEqualTo("Run live");
    }

    @Test
    void boxSelectMoveCopyPasteAndDeleteAGroup() throws Exception {
        newProject("Clipboard");
        placePart("Resistor", 20, 20);
        placePart("Resistor", 40, 20);
        wire("R1", 1, "R2", 0);

        drag(screen(5, 8), MouseButton.PRIMARY).moveTo(screen(55, 32)).drop();
        settle();
        assertThat(selected()).containsExactly("R1", "R2");

        double r1x = component("R1").xMm();
        double r2x = component("R2").xMm();
        drag(screen(20, 20), MouseButton.PRIMARY).moveTo(screen(30, 30)).drop();
        settle();
        assertThat(component("R1").xMm()).isCloseTo(r1x + 10.16, within(1e-6));
        assertThat(component("R2").xMm()).isCloseTo(r2x + 10.16, within(1e-6));
        assertThat(component("R2").yMm()).isCloseTo(component("R1").yMm(), within(1e-6));

        push(KeyCode.SHORTCUT, KeyCode.C);
        moveTo(screen(30, 60));
        push(KeyCode.SHORTCUT, KeyCode.V);
        settle();
        assertThat(project().components()).extracting(ComponentView::reference)
                .containsExactly("R1", "R2", "R3", "R4");
        assertThat(selected()).containsExactly("R3", "R4");
        assertThat(netOf("R3", 1).pinIds()).containsExactlyInAnyOrder(pinId("R3", 1), pinId("R4", 0));
        assertThat(netOf("R3", 1).wires()).hasSize(1);

        push(KeyCode.SHORTCUT, KeyCode.A);
        settle();
        assertThat(selected()).containsExactly("R1", "R2", "R3", "R4");
        push(KeyCode.DELETE);
        settle();
        assertThat(project().components()).isEmpty();
        assertThat(project().nets()).isEmpty();
    }

    @Test
    void netLabelsConnectPinsWithoutWires() throws Exception {
        newProject("Labels");
        placePart("Resistor", 20, 20);
        placePart("Resistor", 20, 40);
        clickOn("#schematic-label");
        clickOn(pin("R1", 0));
        answer("VIN");
        clickOn(pin("R2", 0));
        answer("VIN");
        NetView vin = netOf("R1", 0);
        assertThat(vin.name()).isEqualTo("VIN");
        assertThat(vin.pinIds()).containsExactlyInAnyOrder(pinId("R1", 0), pinId("R2", 0));
        assertThat(vin.labels()).hasSize(2);
        assertThat(vin.wires()).isEmpty();

        clickOn("#schematic-select");
        clickOn(pin("R1", 0).add(-14, 0));
        push(KeyCode.DELETE);
        settle();
        assertThat(netOf("R1", 0).labels()).hasSize(1);
        assertThat(netOf("R1", 0).pinIds()).hasSize(2);
    }

    @Test
    void layoutAutorouteZoneFabricationSpiceAnd3d() throws Exception {
        newProject("Board");
        placePart("DC voltage source", 10, 20);
        placePart("Resistor", 30, 10);
        placePart("Resistor", 30, 30);
        placePart("Ground", 10, 45);
        wire("V1", 0, "R1", 0);
        wire("R1", 1, "R2", 0);
        wire("R2", 1, "GND1", 0);
        wire("V1", 1, "GND1", 0);

        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(2));
        clickButton("Sync from schematic");
        settle();
        assertThat(project().board().placements()).isNotEmpty();
        clickOn("#pcb-autoroute");
        settle();
        assertThat(project().board().traces()).isNotEmpty();

        String ground = netOf("GND1", 0).name();
        interact(() -> lookup("#pcb-net").queryComboBox().getSelectionModel().select(ground));
        clickOn("#pcb-pour");
        settle();
        assertThat(project().board().zones()).as(() -> lookup(".dialog-pane").tryQuery()
                .map(n -> ((javafx.scene.control.DialogPane) n).getContentText()).orElse(status()))
                .singleElement().satisfies(zone -> {
            assertThat(zone.netId()).isEqualTo(netOf("GND1", 0).id());
            assertThat(zone.fill()).isNotEmpty();
        });
        clickOn("#pcb-delete-all-traces");
        clickButton("Yes");
        settle();
        assertThat(project().board().traces()).isEmpty();
        push(KeyCode.SHORTCUT, KeyCode.Z);
        settle();
        assertThat(project().board().traces()).isNotEmpty();

        Path fab = temp.resolve("fab");
        WorkbenchApplication.fileDialog = save -> fab.toFile();
        menuItem("Export fabrication files...");
        settle();
        try (var files = Files.list(fab)) {
            assertThat(files.map(f -> f.getFileName().toString()))
                    .hasSize(12).anyMatch(n -> n.endsWith(".drl")).anyMatch(n -> n.endsWith("-BOM.csv"))
                    .anyMatch(n -> n.endsWith(".gbrjob")).anyMatch(n -> n.endsWith("-netlist.ipc"));
        }

        Path zip = temp.resolve("board-fab");
        WorkbenchApplication.fileDialog = save -> zip.toFile();
        menuItem("Fabrication zip (.zip)...");
        settle();
        try (var archive = new java.util.zip.ZipFile(temp.resolve("board-fab.zip").toFile())) {
            assertThat(archive.size()).isEqualTo(12);
        }

        Path kicad = temp.resolve("board.kicad_pcb");
        WorkbenchApplication.fileDialog = save -> kicad.toFile();
        menuItem("KiCad board (.kicad_pcb)...");
        settle();
        assertThat(Files.readString(kicad)).startsWith("(kicad_pcb").contains("(segment", "(zone");
        var routed = project().board().traces();
        clickOn("#pcb-delete-all-traces");
        clickButton("Yes");
        settle();
        assertThat(project().board().traces()).isEmpty();
        menuItem("Import KiCad board layout...");
        settle();
        assertThat(project().board().traces()).usingRecursiveComparison()
                .withComparatorForType((Double a, Double b) -> Math.abs(a - b) < 1e-5 ? 0 : Double.compare(a, b),
                        Double.class)
                .isEqualTo(routed);
        assertThat(status()).contains("Imported KiCad board");

        Path spice = temp.resolve("board.cir");
        WorkbenchApplication.fileDialog = save -> spice.toFile();
        menuItem("Export SPICE netlist...");
        settle();
        assertThat(Files.readString(spice)).contains("R1 ", "R2 ", ".op", ".end");

        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(3));
        settle();
        assertThat(status()).doesNotContainIgnoringCase("error");
        assertThat(project().board().placements()).allSatisfy(p -> assertThat(p.legend()).isNotEmpty());

        Path obj = temp.resolve("board-model.obj");
        WorkbenchApplication.fileDialog = save -> obj.toFile();
        clickButton("Export model...");
        settle();
        assertThat(Files.readString(obj)).contains("mtllib board-model.mtl", "o R1_body", "usemtl ");
        assertThat(Files.readString(temp.resolve("board-model.mtl"))).contains("newmtl ", "Kd ");
        Path stl = temp.resolve("board-model.stl");
        WorkbenchApplication.fileDialog = save -> stl.toFile();
        menuItem("Export 3D model...");
        settle();
        assertThat(Files.size(stl)).isGreaterThan(84).satisfies(size -> assertThat((size - 84) % 50).isZero());
        Path render = temp.resolve("board-render.png");
        WorkbenchApplication.fileDialog = save -> render.toFile();
        clickButton("Save render...");
        settle();
        var image = javax.imageio.ImageIO.read(render.toFile());
        assertThat(image.getWidth()).isGreaterThan(100);
        WorkbenchApplication.fileDialog = save -> spice.toFile();

        menuItem("Import SPICE netlist...");
        if (lookup(button("Don't save")).tryQuery().isPresent()) {
            clickButton("Don't save");
        }
        settle();
        assertThat(project().components()).extracting(ComponentView::reference).contains("R1", "R2", "V1");
        assertThat(project().nets()).anySatisfy(n -> assertThat(n.name()).isEqualTo("GND"));
        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(0));
    }

    @Test
    void sampleProjectLayersFlipAndSilkscreenText() throws Exception {
        menuItem("New from sample...");
        if (lookup(button("Don't save")).tryQuery().isPresent()) {
            clickButton("Don't save");
        }
        settle();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup(".dialog-pane .combo-box").tryQuery().isPresent());
        interact(() -> lookup(".dialog-pane .combo-box").queryComboBox().getSelectionModel().select("BJT LED switch"));
        clickButton("OK");
        settle();
        assertThat(project().name()).isEqualTo("BJT LED switch");
        assertThat(project().board().texts()).isNotEmpty();
        assertThat(project().board().traces()).isNotEmpty();

        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(2));
        settle();
        var top = project().board().traces().stream().filter(t -> t.layer().equals("top")).findFirst().orElseThrow();
        String netName = project().nets().stream().filter(n -> n.id().equals(top.netId())).findFirst().orElseThrow()
                .name();
        interact(() -> {
            lookup("#pcb-net").queryComboBox().getSelectionModel().select(netName);
            lookup("#pcb-layer").queryComboBox().getSelectionModel().select("bottom");
        });
        clickOn("#pcb-move-net");
        settle();
        assertThat(project().board().traces()).filteredOn(t -> t.netId().equals(top.netId()))
                .isNotEmpty().allSatisfy(t -> assertThat(t.layer()).isEqualTo("bottom"));

        // Hidden silkscreen cannot be picked, so the click lands on free board and adds bottom-side text
        clickOn("#pcb-show-top-silk");
        clickOn("#pcb-show-bottom-silk");
        assertThat(lookup("#pcb-show-top-silk").queryAs(javafx.scene.control.CheckBox.class).isSelected()).isFalse();
        int texts = project().board().texts().size();
        clickOn("#pcb-text-tool");
        clickOn("#pcb-canvas");
        answer("REV A");
        assertThat(project().board().texts()).hasSize(texts + 1).anySatisfy(t -> {
            assertThat(t.text()).isEqualTo("REV A");
            assertThat(t.layer()).isEqualTo("bottom");
            assertThat(t.strokes()).isNotEmpty();
        });
        push(KeyCode.SHORTCUT, KeyCode.Z);
        settle();
        assertThat(project().board().texts()).hasSize(texts);
        clickOn("#pcb-show-top-silk");
        clickOn("#pcb-show-bottom-silk");
        interact(() -> {
            lookup("#pcb-layer").queryComboBox().getSelectionModel().select("top");
            lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(0);
        });
    }

    @Test
    void liveSimulationRespondsToButtonsAndSwitches() throws Exception {
        menuItem("New from sample...");
        if (lookup(button("Don't save")).tryQuery().isPresent()) {
            clickButton("Don't save");
        }
        settle();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup(".dialog-pane .combo-box").tryQuery().isPresent());
        interact(() -> lookup(".dialog-pane .combo-box").queryComboBox().getSelectionModel()
                .select("Interactive live demo"));
        clickButton("OK");
        settle();
        clickOn("#live-run");
        WaitForAsyncUtils.waitFor(15, TimeUnit.SECONDS, () -> livePart("D1") != null);
        assertThat(lookup("#live-panel").tryQuery()).isPresent();
        assertThat(livePart("D1").active()).isFalse();

        moveTo(screen(component("B1").xMm(), component("B1").yMm()));
        press(javafx.scene.input.MouseButton.PRIMARY);
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> livePart("D1").active());
        assertThat(livePart("PI").level()).isBetween(0.01, 0.02);
        release(javafx.scene.input.MouseButton.PRIMARY);
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> !livePart("D1").active());

        clickOn(screen(component("S1").xMm(), component("S1").yMm()));
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> livePart("BZ1").active());
        assertThat(livePart("PL").text()).isEqualTo("H");
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> fx(() -> app.schematicView().live().events())
                .stream().anyMatch(e -> e.message().equals("S1 closed")));
        assertThat(project().components()).as("live clicks never edit the design")
                .filteredOn(c -> c.reference().equals("S1")).allSatisfy(c ->
                        assertThat(c.properties().get("state")).isEqualTo("open"));

        clickOn("#live-pause");
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> fx(() -> app.schematicView().live().paused()));
        clickOn("#live-run");
        settle();
        assertThat(fx(() -> app.schematicView().live().active())).isFalse();
        assertThat(lookup("#live-panel").tryQuery()).isEmpty();
    }

    @Test
    void exportSchematicAndChartImagesAndPrintableArtwork() throws Exception {
        menuItem("New from sample...");
        if (lookup(button("Don't save")).tryQuery().isPresent()) {
            clickButton("Don't save");
        }
        settle();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup(".dialog-pane .combo-box").tryQuery().isPresent());
        interact(() -> lookup(".dialog-pane .combo-box").queryComboBox().getSelectionModel().select("BJT LED switch"));
        clickButton("OK");
        settle();

        Path schematicPng = temp.resolve("schematic.png");
        WorkbenchApplication.fileDialog = save -> schematicPng.toFile();
        clickOn("#schematic-export-image");
        settle();
        var schematicImage = javax.imageio.ImageIO.read(schematicPng.toFile());
        assertThat(schematicImage.getWidth()).isGreaterThan(400);
        assertThat(schematicImage.getRGB(0, 0)).isEqualTo(0xffffffff);
        assertThat(status()).startsWith("Saved image schematic.png");

        push(KeyCode.F9);
        settle();
        Path chartPng = temp.resolve("chart.png");
        WorkbenchApplication.fileDialog = save -> chartPng.toFile();
        clickOn("#save-chart");
        settle();
        assertThat(javax.imageio.ImageIO.read(chartPng.toFile()).getWidth()).isGreaterThan(200);

        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(2));
        clickOn("#pcb-artwork");
        settle();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup("#artwork-preview").tryQuery().isPresent());
        assertThat(lookup("#artwork-mirror").queryAs(javafx.scene.control.CheckBox.class).isSelected()).isTrue();
        assertThat(lookup("#artwork-top-copper").queryAs(javafx.scene.control.CheckBox.class).isSelected()).isTrue();
        clickOn("#artwork-negative");
        settle();
        Path svg = temp.resolve("artwork.svg");
        WorkbenchApplication.fileDialog = save -> svg.toFile();
        clickOn("#artwork-save-svg");
        settle();
        var board = project().board();
        assertThat(Files.readString(svg)).contains("<rect x=\"5\" y=\"5\" width=\"" + fmt(board.widthMm())
                + "\" height=\"" + fmt(board.heightMm()) + "\" fill=\"#000\"/>", "stroke=\"#fff\"");

        Path png = temp.resolve("artwork.png");
        WorkbenchApplication.fileDialog = save -> png.toFile();
        interact(() -> lookup("#artwork-dpi").queryComboBox().getSelectionModel().select(Integer.valueOf(300)));
        clickOn("#artwork-save-png");
        settle();
        try (var input = javax.imageio.ImageIO.createImageInputStream(png.toFile())) {
            var reader = javax.imageio.ImageIO.getImageReaders(input).next();
            reader.setInput(input);
            assertThat(reader.getWidth(0)).isEqualTo((int) Math.ceil((board.widthMm() + 10) * 300 / 25.4));
            var tree = (org.w3c.dom.Element) reader.getImageMetadata(0).getAsTree("javax_imageio_png_1.0");
            var physical = (org.w3c.dom.Element) tree.getElementsByTagName("pHYs").item(0);
            assertThat(physical.getAttribute("pixelsPerUnitXAxis")).isEqualTo("11811");
            reader.dispose();
        }
        interact(() -> ((javafx.stage.Stage) lookup("#artwork-dialog").query().getScene().getWindow()).close());
        interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(0));
    }

    @Test
    void commentsPinToComponentsAndPresenceAndActivityShow() throws Exception {
        newProject("Review");
        placePart("Resistor", 20, 20);
        WaitForAsyncUtils.waitFor(20, TimeUnit.SECONDS, () -> fx(() -> lookup("#presence-label").query().isVisible()));
        assertThat(lookup("#presence-label").queryAs(Label.class).getText()).isEqualTo("only you");

        menuItem("Comments...");
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup("#comments-compose").tryQuery().isPresent());
        interact(() -> lookup("#comments-scope").queryComboBox().getSelectionModel().select("R1"));
        clickOn("#comments-compose").write("Is 10k right?");
        clickOn("#comments-add");
        settle();
        WaitForAsyncUtils.waitFor(15, TimeUnit.SECONDS, () -> fx(() -> app.schematicView().commentBadgeCount()) == 1);
        var threads = lookup("#comments-threads").<javafx.scene.control.TreeView<
                net.talaatharb.expanse.dto.ApiModels.CommentView>>query();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> fx(() -> threads.getRoot().getChildren().size()) == 1);
        var comment = fx(() -> threads.getRoot().getChildren().getFirst().getValue());
        assertThat(comment.body()).isEqualTo("Is 10k right?");
        assertThat(comment.componentId()).isEqualTo(project().components().getFirst().id());
        assertThat(comment.authorId()).isEqualTo("token:owner");

        interact(() -> threads.getSelectionModel().select(threads.getRoot().getChildren().getFirst()));
        clickOn("#comments-resolve");
        settle();
        WaitForAsyncUtils.waitFor(15, TimeUnit.SECONDS, () -> fx(() -> app.schematicView().commentBadgeCount()) == 0);
        interact(() -> ((javafx.stage.Stage) lookup("#comments-threads").query().getScene().getWindow()).close());

        menuItem("Project activity...");
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup("#activity-table").tryQuery().isPresent());
        var activity = lookup("#activity-table").<javafx.scene.control.TableView<
                net.talaatharb.expanse.dto.ApiModels.RevisionView>>query();
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> fx(() -> activity.getItems().size()) == 2);
        assertThat(fx(() -> activity.getItems().getFirst().summary())).contains("R1");
        interact(() -> ((javafx.stage.Stage) activity.getScene().getWindow()).close());
    }

    @Test
    void childSheetsNestUnderTheirParentAndOpenFromTheirSymbol() throws Exception {
        newProject("Hierarchy");
        clickOn(lookup((Node n) -> n instanceof javafx.scene.control.MenuButton b && "Sheets".equals(b.getText()))
                .queryAs(Node.class));
        clickOn("Add child sheet...");
        answer("Amp");
        var sheets = project().sheets();
        assertThat(sheets).hasSize(2);
        assertThat(sheets.get(1).name()).isEqualTo("Amp");
        assertThat(sheets.get(1).parentId()).isEqualTo(sheets.getFirst().id());

        doubleClickOn(screen(35, 30));
        settle();
        assertThat(lookup("#sheet-selector").<SheetView>queryComboBox().getValue().name()).isEqualTo("Amp");
        placePart("Resistor", 30, 20);
        assertThat(component("R1").sheetId()).isEqualTo(sheets.get(1).id());
        clickOn(lookup((Node n) -> n instanceof javafx.scene.control.MenuButton b && "Sheets".equals(b.getText()))
                .queryAs(Node.class));
        clickOn("Open parent sheet");
        settle();
        assertThat(lookup("#sheet-selector").<SheetView>queryComboBox().getValue().name()).isEqualTo(sheets
                .getFirst().name());
    }

    @Test
    void acAnalysisPlotsAFrequencyResponse() throws Exception {
        newProject("Filter");
        placePart("DC voltage source", 10, 20);
        placePart("Resistor", 30, 10);
        placePart("Capacitor", 50, 25);
        placePart("Ground", 10, 45);
        wire("V1", 0, "R1", 0);
        wire("R1", 1, "C1", 0);
        wire("C1", 1, "GND1", 0);
        wire("V1", 1, "GND1", 0);
        var analysis = lookup("#simulation-analysis").<String>queryComboBox();
        try {
            interact(() -> analysis.setValue("ac"));
            push(KeyCode.F9);
            settle();
            WaitForAsyncUtils.waitFor(30, TimeUnit.SECONDS, () -> fx(() -> status().startsWith("Simulation finished")));
            var chart = lookup(".chart").queryAs(javafx.scene.chart.LineChart.class);
            assertThat(chart.getXAxis().getLabel()).startsWith("frequency");
            assertThat(fx(() -> chart.getData().size())).isPositive();
        } finally {
            interact(() -> analysis.setValue("transient"));
            interact(() -> lookup(".tab-pane").queryAs(TabPane.class).getSelectionModel().select(0));
        }
    }

    @Test
    void changesMadeElsewhereReloadAutomatically() throws Exception {
        newProject("Shared");
        Snapshot before = project();
        app.api().applyChanges(before.id(), new net.talaatharb.expanse.dto.ApiModels.ChangeSet(before.revision(),
                List.of(new net.talaatharb.expanse.dto.ApiModels.RenameProjectOp("Shared elsewhere"))));
        WaitForAsyncUtils.waitFor(40, TimeUnit.SECONDS, () -> "Shared elsewhere".equals(project().name()));
        assertThat(project().revision()).isGreaterThan(before.revision());
        assertThat(status()).startsWith("Reloaded revision");
    }

    private static String fmt(double mm) {
        return mm == Math.rint(mm) ? Long.toString((long) mm) : Double.toString(mm);
    }

    private static net.talaatharb.expanse.dto.ApiModels.LivePartView livePart(String reference) throws Exception {
        return fx(() -> app.schematicView().live().part(reference));
    }

    // ---- Helpers ----

    private void menuItem(String text) throws Exception {
        var item = lookup(".menu-bar").queryAs(javafx.scene.control.MenuBar.class).getMenus().stream()
                .flatMap(m -> m.getItems().stream())
                .flatMap(i -> i instanceof javafx.scene.control.Menu sub
                        ? java.util.stream.Stream.concat(java.util.stream.Stream.of(i), sub.getItems().stream())
                        : java.util.stream.Stream.of(i))
                .filter(i -> text.equals(i.getText())).findFirst().orElseThrow();
        // runLater, not interact: the action may open a modal confirmation that the test answers afterwards
        javafx.application.Platform.runLater(item::fire);
        WaitForAsyncUtils.waitForFxEvents();
        WaitForAsyncUtils.sleep(300, TimeUnit.MILLISECONDS);
    }

    private static void settle() throws Exception {
        WaitForAsyncUtils.waitForFxEvents();
        WaitForAsyncUtils.waitFor(60, TimeUnit.SECONDS, () -> fx(app::idle));
        WaitForAsyncUtils.waitForFxEvents();
    }

    private static <T> T fx(Callable<T> call) throws Exception {
        return WaitForAsyncUtils.asyncFx(call).get(30, TimeUnit.SECONDS);
    }

    private static Snapshot project() throws Exception {
        return fx(app::project);
    }

    private static ListView<DefinitionView> palette() {
        return new FxRobot().lookup("#schematic-palette").queryListView();
    }

    private String status() {
        return lookup("#workbench-status").queryAs(Label.class).getText();
    }

    private void newProject(String name) throws Exception {
        push(KeyCode.SHORTCUT, KeyCode.N);
        WaitForAsyncUtils.waitForFxEvents();
        if (lookup(button("Don't save")).tryQuery().isPresent()) {
            clickButton("Don't save");
        }
        answer(name);
        assertThat(project().name()).isEqualTo(name);
        assertThat(project().components()).isEmpty();
    }

    /** Types into the open text-input dialog and confirms it. */
    private void answer(String text) throws Exception {
        WaitForAsyncUtils.waitForFxEvents();
        TextField field = lookup(".dialog-pane .text-field").queryAs(TextField.class);
        clickOn(field);
        push(KeyCode.SHORTCUT, KeyCode.A);
        write(text);
        push(KeyCode.ENTER);
        settle();
    }

    private static java.util.function.Predicate<Node> button(String text) {
        return node -> node instanceof Button b && text.equals(b.getText()) && b.isVisible();
    }

    private void clickButton(String text) throws Exception {
        WaitForAsyncUtils.waitFor(10, TimeUnit.SECONDS, () -> lookup(button(text)).tryQuery().isPresent());
        clickOn(lookup(button(text)).queryAs(Button.class));
        settle();
    }

    private void placePart(String name, double xMm, double yMm) throws Exception {
        DefinitionView definition = palette().getItems().stream().filter(d -> d.name().equals(name)).findFirst()
                .orElseThrow();
        interact(() -> palette().scrollTo(definition));
        clickOn(lookup((Node n) -> n instanceof ListCell<?> cell && definition.equals(cell.getItem()))
                .queryAs(Node.class));
        clickOn(screen(xMm, yMm));
        settle();
    }

    private static Point2D screen(double xMm, double yMm) throws Exception {
        return fx(() -> app.schematicView().toScreen(xMm, yMm));
    }

    private static ComponentView component(String reference) throws Exception {
        return project().components().stream().filter(c -> c.reference().equals(reference)).findFirst().orElseThrow();
    }

    private static java.util.UUID pinId(String reference, int index) throws Exception {
        return component(reference).pins().get(index).id();
    }

    private static Point2D pin(String reference, int index) throws Exception {
        ComponentView c = component(reference);
        double[] at = Symbols.pin(c, c.pins().get(index));
        return screen(at[0], at[1]);
    }

    private void wire(String from, int fromPin, String to, int toPin) throws Exception {
        clickOn(pin(from, fromPin));
        clickOn(pin(to, toPin));
        settle();
    }

    private static NetView netOf(String reference, int index) throws Exception {
        var id = pinId(reference, index);
        return project().nets().stream().filter(n -> n.pinIds().contains(id)).findFirst().orElseThrow();
    }

    private static List<String> selected() throws Exception {
        return fx(() -> app.schematicView().selectedComponents().stream().map(ComponentView::reference).toList());
    }
}
