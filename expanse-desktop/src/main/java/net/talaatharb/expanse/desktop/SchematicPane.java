package net.talaatharb.expanse.desktop;

import java.util.Comparator;
import javafx.scene.AccessibleRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.WritableImage;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.Text;
import net.talaatharb.expanse.dto.ApiModels.*;

/** Schematic editor: palette, canvas with place/move/rotate/wire tools, property sheet and diagnostics. */
final class SchematicPane {
    private enum Tool { SELECT, PLACE, WIRE, LABEL }

    /** A drawn net label in screen coordinates, kept from the last redraw for hit testing. */
    private record LabelBox(NetLabelView label, NetView net, double x, double y, double width, double height) {
        boolean contains(double px, double py) {
            return px >= x && px <= x + width && py >= y && py <= y + height;
        }
    }

    private record PinHit(ComponentView component, PinView pin, double x, double y) {
        String label() {
            return component.reference() + "." + pin.number();
        }
    }

    private record WireHit(NetView net, WireView wire, double x, double y) {
    }

    /** A wire end: either a pin or a point on an existing wire of a net (a tee). */
    private record Anchor(UUID pinId, UUID netId, double x, double y, String label) {
        static Anchor of(PinHit pin) {
            return new Anchor(pin.pin().id(), null, pin.x(), pin.y(), pin.label());
        }

        static Anchor of(WireHit hit) {
            return new Anchor(null, hit.net().id(), hit.x(), hit.y(), hit.net().name());
        }

        static Anchor of(SheetPinHit hit) {
            return new Anchor(null, hit.pin().netId(), hit.pin().point().xMm(), hit.pin().point().yMm(),
                    hit.sheet().name() + "." + hit.pin().net());
        }
    }

    /** A sheet pin on a child sheet's symbol drawn on the current sheet. */
    private record SheetPinHit(SheetView sheet, SheetPinView pin) {
    }

    private record LabelChoice(String name, boolean port) {
    }

    private static final Color WIRE = Color.web("#1b7f3b");
    private static final Color INK = Color.web("#263238");
    private static final Color SELECTED = Color.web("#1565c0");
    private final Workbench workbench;
    private final BorderPane root = new BorderPane();
    private final Canvas canvas = new Canvas(800, 600);
    private final ListView<DefinitionView> palette = new ListView<>();
    private final VBox properties = new VBox(6);
    private final ListView<Diagnostic> diagnostics = new ListView<>();
    private final ToggleGroup toolGroup = new ToggleGroup();
    private final ToggleButton selectTool = new ToggleButton("Select");
    private final ToggleButton placeTool = new ToggleButton("Place");
    private final ToggleButton wireTool = new ToggleButton("Wire");
    private final ToggleButton labelTool = new ToggleButton("Label");
    private final Label hint = new Label();
    /** Selected components in selection order; the first is the workbench (primary) selection. */
    private final LinkedHashSet<UUID> selection = new LinkedHashSet<>();
    private final List<LabelBox> labelBoxes = new ArrayList<>();
    private UUID selectedLabel;
    private boolean rubberBand;
    private boolean spaceDown;
    private boolean mouseInside;
    private SchematicClipboard.Clip clip;
    private int pasteCount;
    private List<String> pendingSelection;
    /** The current sheet's view of {@link #full}: its components, and the pins, wires and labels on it. */
    private Snapshot project;
    private Snapshot full;
    private UUID sheet;
    private String pendingSheet;
    private Set<UUID> globalNets = Set.of();
    private boolean updatingSheets;
    private SheetView draggingSymbol;
    private double symbolDx;
    private double symbolDy;
    private final ComboBox<SheetView> sheetBox = new ComboBox<>();
    private final MenuButton sheetMenu = new MenuButton("Sheets");
    private List<DefinitionView> library = List.of();
    private Map<UUID, NetView> netByPin = Map.of();
    static final double MAX_EXPORT_PX = 6000;
    static final double EXPORT_PX_PER_MM = 16;
    private double scale = 7;
    private boolean exporting;
    /** Unresolved comment threads per component; badges and comment actions only show with an opener. */
    private Map<UUID, Integer> commentCounts = Map.of();
    private java.util.function.Consumer<UUID> commentOpener;
    private final Map<UUID, double[]> commentBadges = new HashMap<>();
    private double offsetX = 80;
    private double offsetY = 80;
    private Tool tool = Tool.SELECT;
    private Anchor wireStart;
    private final List<double[]> bends = new ArrayList<>();
    private UUID selectedWire;
    private double mouseX;
    private double mouseY;
    private ComponentView dragging;
    private double dragDx;
    private double dragDy;
    private double pressX;
    private double pressY;
    private boolean dragMoved;
    private boolean panning;
    private ContextMenu menu;
    private UUID fittedProject;
    private final LiveController live;
    private final LivePanel livePanel;
    private final Button liveRun = new Button("\u25b6 Run live");
    private final Button livePause = new Button("\u23f8 Pause");
    private final Button liveStep = new Button("Step");
    private final ComboBox<Double> liveSpeed = new ComboBox<>();
    private SplitPane center;
    private String heldButton;

    SchematicPane(Workbench workbench) {
        this.workbench = workbench;
        live = new LiveController(workbench, this::liveChanged);
        livePanel = new LivePanel(live, this::saveScope);
        selectTool.setToggleGroup(toolGroup);
        placeTool.setToggleGroup(toolGroup);
        wireTool.setToggleGroup(toolGroup);
        labelTool.setToggleGroup(toolGroup);
        selectTool.setSelected(true);
        selectTool.setTooltip(new Tooltip("Select (S): click or drag a box to select, Shift/Ctrl-click to add or "
                + "remove, drag to move; pan with the middle button or Space+drag"));
        labelTool.setTooltip(new Tooltip("Net labels (L): click a pin or wire and type a net name; pins with the same "
                + "label are connected without a wire"));
        placeTool.setTooltip(new Tooltip("Click to place the part selected in the palette (P)"));
        wireTool.setTooltip(new Tooltip("Draw wires (W): click a pin or wire, click empty space to add bends, click a "
                + "pin or wire to finish. Pins can also be wired in Select mode."));
        toolGroup.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                old.setSelected(true);
                return;
            }
            tool = now == placeTool ? Tool.PLACE : now == wireTool ? Tool.WIRE : now == labelTool ? Tool.LABEL
                    : Tool.SELECT;
            cancelWire();
            updateHint();
            redraw();
        });
        Button rotate = new Button("Rotate");
        rotate.setOnAction(e -> rotateSelected());
        Button delete = new Button("Delete");
        delete.setOnAction(e -> deleteSelected());
        Button fit = new Button("Fit");
        fit.setOnAction(e -> {
            fit();
            redraw();
        });
        Button validate = new Button("Check (ERC)");
        validate.setOnAction(e -> validate());
        Button image = new Button("Image...");
        image.setId("schematic-export-image");
        image.setTooltip(new Tooltip("Save the whole schematic as a PNG image"));
        image.setOnAction(e -> exportImage());
        selectTool.setId("schematic-select");
        placeTool.setId("schematic-place");
        wireTool.setId("schematic-wire");
        labelTool.setId("schematic-label");
        canvas.setId("schematic-canvas");
        palette.setId("schematic-palette");
        properties.setId("schematic-properties");
        liveRun.setId("live-run");
        livePause.setId("live-pause");
        liveStep.setId("live-step");
        liveSpeed.setId("live-speed");
        liveRun.setTooltip(new Tooltip("Run the circuit live (F10): the server simulates continuously while you click "
                + "switches, push buttons and logic inputs; LEDs, buzzers, probes and wire voltages update as it runs"));
        liveRun.setOnAction(e -> toggleLive());
        livePause.setOnAction(e -> live.togglePause());
        liveStep.setTooltip(new Tooltip("Advance the simulation by a tenth of a second at the current speed"));
        liveStep.setOnAction(e -> live.step());
        liveSpeed.getItems().setAll(LiveController.SPEEDS);
        liveSpeed.setValue(LiveController.DEFAULT_SPEED);
        liveSpeed.setTooltip(new Tooltip("Simulated time per wall-clock second"));
        liveSpeed.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Double value) {
                return value == null ? "" : LiveController.speedLabel(value);
            }

            @Override
            public Double fromString(String text) {
                return LiveController.DEFAULT_SPEED;
            }
        });
        liveSpeed.valueProperty().addListener((o, old, now) -> {
            if (now != null && now != live.timeScale()) {
                live.speed(now);
            }
        });
        configureSheets();
        var toolbar = new HBox(6, selectTool, placeTool, wireTool, labelTool, new Separator(Orientation.VERTICAL),
                sheetBox, sheetMenu, new Separator(Orientation.VERTICAL), rotate, delete,
                fit, validate, image, new Separator(Orientation.VERTICAL), liveRun, livePause, liveStep, liveSpeed,
                new Separator(Orientation.VERTICAL), hint);
        toolbar.setPadding(new Insets(4));
        toolbar.getStyleClass().add("workbench-toolbar");
        // The hint gives way first so tool buttons never truncate to "..."
        toolbar.getChildren().forEach(n -> {
            if (n instanceof javafx.scene.layout.Region region && n != hint) {
                region.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
            }
        });
        hint.setMinWidth(0);

        palette.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(DefinitionView item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name());
                setGraphic(empty || item == null ? null : new javafx.scene.image.ImageView(Symbols.thumbnail(item)));
                setTooltip(empty || item == null ? null : new Tooltip(item.id() + " v" + item.version()
                        + (item.pcbReady() ? "" : " (schematic only, no footprint)")));
            }
        });
        palette.getSelectionModel().selectedItemProperty().addListener((o, old, now) -> {
            if (now != null) {
                placeTool.setSelected(true);
            }
        });
        palette.setOnMouseClicked(e -> {
            if (palette.getSelectionModel().getSelectedItem() != null) {
                placeTool.setSelected(true);
            }
        });
        palette.setPrefWidth(240);
        var newPart = new Button("Part editor...");
        newPart.setTooltip(new Tooltip("Create or edit project parts (custom symbols, footprints and 3D bodies)"));
        newPart.setMaxWidth(Double.MAX_VALUE);
        newPart.setOnAction(e -> openPartEditor(null));
        var left = new VBox(4, new Label("Parts"), palette, newPart);
        VBox.setVgrow(palette, Priority.ALWAYS);
        left.setPadding(new Insets(4));

        var holder = new Pane(canvas);
        holder.setMinSize(200, 200);
        canvas.widthProperty().bind(holder.widthProperty());
        canvas.heightProperty().bind(holder.heightProperty());
        canvas.widthProperty().addListener(o -> redraw());
        canvas.heightProperty().addListener(o -> redraw());
        canvas.setFocusTraversable(true);
        canvas.setOnMousePressed(this::pressed);
        canvas.setOnMouseDragged(this::dragged);
        canvas.setOnMouseReleased(this::released);
        canvas.setOnMouseMoved(e -> {
            mouseX = e.getX();
            mouseY = e.getY();
            if (wireStart != null || tool == Tool.PLACE) {
                redraw();
            }
        });
        canvas.setOnMouseEntered(e -> mouseInside = true);
        canvas.setOnMouseExited(e -> mouseInside = false);
        canvas.setOnScroll(this::zoom);
        canvas.setOnKeyReleased(e -> {
            if (e.getCode() == KeyCode.SPACE) {
                spaceDown = false;
            }
        });
        canvas.setOnKeyPressed(e -> {
            if (e.isShortcutDown() || e.isAltDown()) {
                return;
            }
            switch (e.getCode()) {
                case SPACE -> spaceDown = true;
                case R -> rotateSelected();
                case DELETE -> deleteSelected();
                case BACK_SPACE -> {
                    if (wireStart != null) {
                        if (!bends.isEmpty()) {
                            bends.removeLast();
                        }
                        redraw();
                    } else {
                        deleteSelected();
                    }
                }
                case ESCAPE -> {
                    if (wireStart != null) {
                        cancelWire();
                    } else if (tool != Tool.SELECT) {
                        selectTool.setSelected(true);
                    } else {
                        clearSelection();
                    }
                    redraw();
                }
                case S -> selectTool.setSelected(true);
                case P -> placeTool.setSelected(true);
                case W -> wireTool.setSelected(true);
                case L -> labelTool.setSelected(true);
                case F -> {
                    fit();
                    redraw();
                }
                case PAGE_DOWN, PAGE_UP -> cycleSelection(e.getCode() == KeyCode.PAGE_DOWN ? 1 : -1);
                case LEFT, RIGHT, UP, DOWN -> {
                    if (selection.isEmpty()) {
                        return;
                    }
                    double step = Symbols.GRID * (e.isShiftDown() ? 4 : 1);
                    nudgeSelection(e.getCode() == KeyCode.LEFT ? -step : e.getCode() == KeyCode.RIGHT ? step : 0,
                            e.getCode() == KeyCode.UP ? -step : e.getCode() == KeyCode.DOWN ? step : 0);
                }
                default -> {
                    return;
                }
            }
            e.consume();
        });
        canvas.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        canvas.setAccessibleRoleDescription("schematic editor");
        canvas.setAccessibleHelp("Page Down and Page Up select the next or previous component; arrow keys move the "
                + "selection by one grid step (Shift: four); R rotates, Delete removes; S select, P place, W wire, "
                + "L label tools; F fits the view; Escape cancels.");

        properties.setPadding(new Insets(6));
        properties.setPrefWidth(260);
        var propertiesScroll = new ScrollPane(properties);
        propertiesScroll.setFitToWidth(true);
        diagnostics.setPrefHeight(110);
        diagnostics.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Diagnostic item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.severity() + "  " + item.code() + "  " + item.message());
                setTextFill(item != null && item.severity().equals("ERROR") ? Color.FIREBRICK : Color.BLACK);
            }
        });
        diagnostics.getSelectionModel().selectedItemProperty().addListener((o, old, now) -> {
            if (now != null && !now.affectedIds().isEmpty() && project != null) {
                UUID id = now.affectedIds().getFirst();
                if (project.components().stream().anyMatch(c -> c.id().equals(id))) {
                    workbench.select(id);
                }
            }
        });
        center = new SplitPane(holder, diagnostics);
        center.setOrientation(Orientation.VERTICAL);
        center.setDividerPositions(0.84);
        root.setTop(toolbar);
        root.setLeft(left);
        root.setCenter(center);
        root.setRight(propertiesScroll);
        updateHint();
        showProperties();
        liveChanged();
    }

    /** Starts the live simulation, or stops it when it is running. */
    void toggleLive() {
        if (live.active()) {
            live.stop();
        } else {
            live.start();
        }
    }

    LiveController live() {
        return live;
    }

    void closeLive() {
        live.close();
    }

    private void liveChanged() {
        boolean active = live.active();
        liveRun.setText(active ? "\u23f9 Stop live" : "\u25b6 Run live");
        livePause.setDisable(live.frame() == null);
        liveStep.setDisable(live.frame() == null);
        livePause.setText(live.paused() ? "\u25b6 Resume" : "\u23f8 Pause");
        if (liveSpeed.getValue() == null || liveSpeed.getValue() != live.timeScale()) {
            liveSpeed.setValue(live.timeScale());
        }
        Node dock = active ? livePanel.node() : diagnostics;
        if (center.getItems().get(1) != dock) {
            double[] dividers = center.getDividerPositions();
            center.getItems().set(1, dock);
            center.setDividerPositions(active ? Math.min(dividers[0], 0.7) : 0.84);
        }
        if (active) {
            livePanel.update();
        }
        redraw();
    }

    Node node() {
        return root;
    }

    void setLibrary(List<DefinitionView> definitions) {
        library = List.copyOf(definitions);
        refreshPalette();
    }

    /** Project parts first, then the built-in library; the selection survives refreshes by ID. */
    private void refreshPalette() {
        var items = new ArrayList<DefinitionView>();
        if (project != null) {
            project.parts().forEach(part -> items.add(PartForms.definition(part)));
        }
        items.addAll(library);
        if (items.equals(palette.getItems())) {
            return;
        }
        DefinitionView selected = palette.getSelectionModel().getSelectedItem();
        boolean placing = tool == Tool.PLACE;
        palette.getItems().setAll(items);
        if (selected != null) {
            items.stream().filter(d -> d.id().equals(selected.id())).findFirst()
                    .ifPresent(d -> palette.getSelectionModel().select(d));
        }
        if (!placing && tool == Tool.PLACE) {
            selectTool.setSelected(true);
        }
    }

    /** Opens the part editor, optionally on an existing project part, and applies the result. */
    void openPartEditor(String partId) {
        if (project == null) {
            workbench.status("Open or create a project first; custom parts are stored in the project");
            return;
        }
        PartEditor.show(canvas.getScene().getWindow(), project.parts(), library, partId).ifPresent(operation -> {
            workbench.apply(List.of(operation));
            workbench.status(operation instanceof DefinePartOp define ? "Saved part " + define.part().name()
                    + "; it is at the top of the palette" : "Deleted part " + ((DeletePartOp) operation).partId());
        });
    }

    void show(Snapshot whole, List<Diagnostic> latestDiagnostics) {
        boolean newProject = whole == null || full == null || !whole.id().equals(full.id());
        full = whole;
        Symbols.useParts(whole == null ? null : whole.parts());
        if (whole == null) {
            sheet = null;
        } else {
            UUID requested = pendingSheet == null ? null : whole.sheets().stream()
                    .filter(s -> s.name().equalsIgnoreCase(pendingSheet)).map(SheetView::id).findFirst().orElse(null);
            pendingSheet = null;
            if (requested != null) {
                sheet = requested;
            } else if (newProject || whole.sheets().stream().noneMatch(s -> s.id().equals(sheet))) {
                sheet = whole.sheets().getFirst().id();
            }
        }
        globalNets = globalNets(whole);
        Snapshot snapshot = onSheet(whole, sheet);
        project = snapshot;
        refreshSheets();
        live.projectChanged(whole);
        refreshPalette();
        var index = new HashMap<UUID, NetView>();
        if (snapshot != null) {
            snapshot.nets().forEach(net -> net.pinIds().forEach(pin -> index.put(pin, net)));
        }
        netByPin = index;
        dragging = null;
        if (wireStart != null && (snapshot == null || (wireStart.pinId() != null
                ? snapshot.components().stream().flatMap(c -> c.pins().stream()).noneMatch(p -> p.id().equals(wireStart.pinId()))
                : snapshot.nets().stream().noneMatch(n -> n.id().equals(wireStart.netId()))))) {
            cancelWire();
        }
        if (selectedWire != null && (snapshot == null || snapshot.nets().stream()
                .flatMap(n -> n.wires().stream()).noneMatch(w -> w.id().equals(selectedWire)))) {
            selectedWire = null;
        }
        if (selectedLabel != null && (snapshot == null || snapshot.nets().stream()
                .flatMap(n -> n.labels().stream()).noneMatch(l -> l.id().equals(selectedLabel)))) {
            selectedLabel = null;
        }
        var existing = new HashSet<UUID>();
        if (snapshot != null) {
            snapshot.components().forEach(c -> existing.add(c.id()));
        }
        selection.retainAll(existing);
        if (snapshot != null && !snapshot.id().equals(fittedProject)) {
            fittedProject = snapshot.id();
            selection.clear();
            fit();
        }
        if (latestDiagnostics != null) {
            diagnostics.getItems().setAll(latestDiagnostics);
        } else if (snapshot == null) {
            diagnostics.getItems().clear();
        }
        showProperties();
        redraw();
        if (pendingSelection != null && snapshot != null) {
            var references = new HashSet<>(pendingSelection);
            pendingSelection = null;
            setSelection(snapshot.components().stream().filter(c -> references.contains(c.reference()))
                    .map(ComponentView::id).toList());
        }
    }

    void selectionChanged() {
        UUID primary = workbench.selected();
        if (primary == null) {
            selection.clear();
        } else {
            selectedWire = null;
            selectedLabel = null;
            if (!selection.contains(primary)) {
                selection.clear();
                selection.add(primary);
            }
        }
        showProperties();
        redraw();
    }

    /** Replaces the component selection; the first ID becomes the workbench selection shared with the PCB view. */
    private void setSelection(Collection<UUID> ids) {
        selection.clear();
        selection.addAll(ids);
        if (!selection.isEmpty()) {
            selectedWire = null;
            selectedLabel = null;
        }
        UUID primary = selection.isEmpty() ? null : selection.iterator().next();
        if (Objects.equals(primary, workbench.selected())) {
            showProperties();
            redraw();
        } else {
            workbench.select(primary);
        }
    }

    private void clearSelection() {
        selectedWire = null;
        selectedLabel = null;
        setSelection(List.of());
    }

    /** Selected components in selection order. */
    List<ComponentView> selectedComponents() {
        if (project == null) {
            return List.of();
        }
        var byId = new HashMap<UUID, ComponentView>();
        project.components().forEach(c -> byId.put(c.id(), c));
        return selection.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    /** Keyboard selection: steps through the components in reference order. */
    private void cycleSelection(int direction) {
        if (project == null || project.components().isEmpty()) {
            return;
        }
        var ordered = project.components().stream()
                .sorted(Comparator.comparing(ComponentView::reference, String.CASE_INSENSITIVE_ORDER)).toList();
        int current = -1;
        UUID primary = selection.isEmpty() ? null : selection.iterator().next();
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).id().equals(primary)) {
                current = i;
            }
        }
        int next = current < 0 ? (direction > 0 ? 0 : ordered.size() - 1)
                : Math.floorMod(current + direction, ordered.size());
        ComponentView c = ordered.get(next);
        setSelection(List.of(c.id()));
        workbench.status("Selected " + describe(c));
    }

    private void nudgeSelection(double dxMm, double dyMm) {
        var moves = new ArrayList<Operation>();
        for (ComponentView c : selectedComponents()) {
            moves.add(new MoveOp(c.id().toString(), c.xMm() + dxMm, c.yMm() + dyMm, null));
        }
        if (!moves.isEmpty()) {
            workbench.apply(moves);
        }
    }

    private static String describe(ComponentView c) {
        String value = Symbols.value(c);
        return c.reference() + " (" + c.name() + (value == null || value.isBlank() ? "" : " " + value) + ") at "
                + Math.round(c.xMm()) + ", " + Math.round(c.yMm()) + " mm";
    }

    /** Screen-reader summary of what the canvas shows. */
    private void updateAccessibleText() {
        if (project == null) {
            canvas.setAccessibleText("Schematic: no project open");
            return;
        }
        var text = new StringBuilder("Schematic of ").append(project.name()).append(": ")
                .append(project.components().size()).append(" components, ").append(project.nets().size())
                .append(" nets.");
        var selected = selectedComponents();
        if (selected.size() == 1) {
            text.append(" Selected ").append(describe(selected.getFirst())).append('.');
        } else if (!selected.isEmpty()) {
            text.append(' ').append(selected.size()).append(" components selected.");
        }
        canvas.setAccessibleText(text.toString());
    }

    void selectAll() {
        if (project != null) {
            setSelection(project.components().stream().map(ComponentView::id).toList());
            workbench.status(selection.size() + " component(s) selected");
        }
    }

    // ---- Clipboard ----

    /** Copies the selected components with their internal connections; false when nothing is selected. */
    boolean copy() {
        var copied = project == null ? null : SchematicClipboard.copy(project, selection);
        if (copied == null) {
            workbench.status("Select components to copy");
            return false;
        }
        clip = copied;
        pasteCount = 0;
        workbench.status("Copied " + copied.components().size() + " component(s)");
        return true;
    }

    void cut() {
        if (copy()) {
            deleteComponents(selectedComponents());
        }
    }

    /** Pastes at the mouse when it is over the canvas, otherwise offset from the copied position. */
    void paste() {
        if (project == null || clip == null) {
            workbench.status(project == null ? "Open a project first" : "Nothing to paste; copy components first");
            return;
        }
        double dx;
        double dy;
        if (mouseInside) {
            dx = snap(mmX(mouseX)) - clip.originX();
            dy = snap(mmY(mouseY)) - clip.originY();
        } else {
            pasteCount++;
            dx = dy = 4 * Symbols.GRID * pasteCount;
        }
        var paste = SchematicClipboard.paste(clip, full, dx, dy, sheet);
        pendingSelection = paste.references();
        workbench.apply(paste.operations());
        workbench.status("Pasted " + String.join(", ", paste.references()));
    }

    void duplicate() {
        if (copy()) {
            boolean inside = mouseInside;
            mouseInside = false;
            paste();
            mouseInside = inside;
        }
    }

    void validate() {
        if (project != null) {
            UUID id = project.id();
            workbench.run(() -> workbench.api().validate(id), report -> {
                diagnostics.getItems().setAll(report.diagnostics());
                workbench.status("ERC on revision " + report.revision() + ": " + report.diagnostics().size()
                        + " finding(s)");
            });
        }
    }

    // ---- Coordinates ----

    private double sx(double xMm) {
        return offsetX + xMm * scale;
    }

    private double sy(double yMm) {
        return offsetY + yMm * scale;
    }

    private double mmX(double sx) {
        return (sx - offsetX) / scale;
    }

    private double mmY(double sy) {
        return (sy - offsetY) / scale;
    }

    /** Screen position of a schematic point; used by the UI tests to click pins and parts. */
    javafx.geometry.Point2D toScreen(double xMm, double yMm) {
        return canvas.localToScreen(sx(xMm), sy(yMm));
    }

    private static double snap(double mm) {
        return Math.round(mm / Symbols.GRID) * Symbols.GRID;
    }

    private void fit() {
        if (project == null || (project.components().isEmpty() && childSymbols().isEmpty())) {
            scale = 7;
            offsetX = 80;
            offsetY = 80;
            return;
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (ComponentView c : project.components()) {
            double[] h = Symbols.halfExtents(c);
            minX = Math.min(minX, c.xMm() - h[0]);
            maxX = Math.max(maxX, c.xMm() + h[0]);
            minY = Math.min(minY, c.yMm() - h[1]);
            maxY = Math.max(maxY, c.yMm() + h[1]);
        }
        for (SheetView child : childSymbols()) {
            var at = child.symbol().at();
            minX = Math.min(minX, at.xMm() - 10);
            maxX = Math.max(maxX, at.xMm() + child.symbol().widthMm() + 10);
            minY = Math.min(minY, at.yMm() - 5);
            maxY = Math.max(maxY, at.yMm() + symbolHeight(child));
        }
        double width = Math.max(canvas.getWidth(), 300);
        double height = Math.max(canvas.getHeight(), 300);
        scale = Math.max(2, Math.min(20, Math.min((width - 160) / Math.max(10, maxX - minX),
                (height - 120) / Math.max(10, maxY - minY))));
        offsetX = width / 2 - (minX + maxX) / 2 * scale;
        offsetY = height / 2 - (minY + maxY) / 2 * scale;
    }

    // ---- Hit testing ----

    private ComponentView selectedComponent() {
        UUID id = workbench.selected();
        return project == null || id == null ? null
                : project.components().stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);
    }

    private PinHit pinAt(double x, double y) {
        if (project == null) {
            return null;
        }
        double radius = Math.max(1.0, 6 / scale);
        PinHit best = null;
        double bestDistance = radius;
        for (ComponentView c : project.components()) {
            for (PinView p : c.pins()) {
                if (Symbols.hidden(c.kind(), p.number())) {
                    continue;
                }
                double[] at = Symbols.pin(c, p);
                double distance = Math.hypot(at[0] - mmX(x), at[1] - mmY(y));
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    best = new PinHit(c, p, at[0], at[1]);
                }
            }
        }
        return best;
    }

    private ComponentView componentAt(double x, double y) {
        if (project == null) {
            return null;
        }
        for (int i = project.components().size() - 1; i >= 0; i--) {
            ComponentView c = project.components().get(i);
            double[] h = Symbols.halfExtents(c);
            if (Math.abs(mmX(x) - c.xMm()) <= h[0] && Math.abs(mmY(y) - c.yMm()) <= h[1]) {
                return c;
            }
        }
        return null;
    }

    private Map<UUID, double[]> pinPositions() {
        var positions = new HashMap<UUID, double[]>();
        for (ComponentView c : project.components()) {
            for (PinView p : c.pins()) {
                positions.put(p.id(), Symbols.pin(c, p));
            }
        }
        return positions;
    }

    /** Closest drawn wire within a few pixels; the hit point is snapped to the grid when it stays on the wire. */
    private WireHit wireAt(double x, double y) {
        if (project == null) {
            return null;
        }
        var positions = pinPositions();
        double radius = Math.max(0.8, 5 / scale);
        WireHit best = null;
        double bestDistance = radius;
        for (NetView net : project.nets()) {
            for (WireView wire : net.wires()) {
                var path = WireGeometry.path(wire, positions);
                if (path == null) {
                    continue;
                }
                double[] at = WireGeometry.closest(path, mmX(x), mmY(y));
                double distance = Math.hypot(at[0] - mmX(x), at[1] - mmY(y));
                if (distance <= bestDistance) {
                    double[] snapped = {snap(at[0]), snap(at[1])};
                    if (WireGeometry.distance(path, snapped[0], snapped[1]) < WireGeometry.EPSILON) {
                        at = snapped;
                    }
                    bestDistance = distance;
                    best = new WireHit(net, wire, at[0], at[1]);
                }
            }
        }
        return best;
    }

    // ---- Mouse ----

    private void pressed(MouseEvent e) {
        canvas.requestFocus();
        if (menu != null) {
            menu.hide();
        }
        if (project == null) {
            return;
        }
        pressX = e.getX();
        pressY = e.getY();
        mouseX = e.getX();
        mouseY = e.getY();
        dragMoved = false;
        if (live.active() && e.getButton() == MouseButton.PRIMARY && !spaceDown && liveClick(e)) {
            return;
        }
        UUID badge = e.getButton() == MouseButton.PRIMARY && commentOpener != null ? commentBadgeAt(e.getX(), e.getY())
                : null;
        if (badge != null) {
            commentOpener.accept(badge);
            return;
        }
        PinHit pin = pinAt(e.getX(), e.getY());
        LabelBox label = pin == null ? labelAt(e.getX(), e.getY()) : null;
        ComponentView component = componentAt(e.getX(), e.getY());
        WireHit wire = pin == null ? wireAt(e.getX(), e.getY()) : null;
        SheetPinHit sheetPin = pin == null ? sheetPinAt(e.getX(), e.getY()) : null;
        SheetView symbol = pin == null && label == null && component == null && wire == null && sheetPin == null
                ? symbolAt(e.getX(), e.getY()) : null;
        if (e.getButton() == MouseButton.SECONDARY) {
            if (symbol != null) {
                symbolMenu(e, symbol);
            } else {
                contextMenu(e, pin, label, component, wire);
            }
            return;
        }
        if (e.getButton() == MouseButton.MIDDLE || spaceDown) {
            panning = true;
            return;
        }
        if (tool == Tool.LABEL) {
            if (pin != null) {
                labelPin(pin);
            } else if (wire != null) {
                labelWire(wire);
            } else {
                workbench.status("Click a pin or a wire to label its net");
            }
            return;
        }
        if (tool == Tool.PLACE) {
            DefinitionView definition = palette.getSelectionModel().getSelectedItem();
            if (definition == null) {
                workbench.status("Choose a part in the palette first");
                return;
            }
            String reference = nextReference(definition.kind());
            workbench.apply(List.of(new PlaceOp(definition.id(), reference, snap(mmX(e.getX())), snap(mmY(e.getY())),
                    0, null, sheet)));
            workbench.status("Placed " + reference + (e.isShiftDown() ? "" : "; Shift-click to keep placing"));
            if (!e.isShiftDown()) {
                selectTool.setSelected(true);
            }
            return;
        }
        if (sheetPin != null) {
            anchorClick(Anchor.of(sheetPin));
            return;
        }
        if (wireStart != null || pin != null || (tool == Tool.WIRE && wire != null)) {
            wireClick(e, pin, wire);
            return;
        }
        if (tool == Tool.WIRE) {
            workbench.status("Start a wire on a pin or on an existing wire");
            return;
        }
        if (label != null) {
            setSelection(List.of());
            selectedWire = null;
            selectedLabel = label.label().id();
            showProperties();
            redraw();
            return;
        }
        if (symbol != null) {
            if (e.getClickCount() >= 2) {
                switchSheet(symbol.id());
                return;
            }
            setSelection(List.of());
            selectedWire = null;
            selectedLabel = null;
            draggingSymbol = symbol;
            symbolDx = mmX(e.getX()) - symbol.symbol().at().xMm();
            symbolDy = mmY(e.getY()) - symbol.symbol().at().yMm();
            workbench.status("Sheet " + symbol.name() + ": double-click to open it, drag to move its symbol");
            redraw();
            return;
        }
        boolean toggle = e.isShiftDown() || e.isShortcutDown();
        if (component != null) {
            selectedWire = null;
            selectedLabel = null;
            if (toggle) {
                var next = new ArrayList<>(selection);
                if (!next.remove(component.id())) {
                    next.add(component.id());
                }
                setSelection(next);
                return;
            }
            if (!selection.contains(component.id())) {
                setSelection(List.of(component.id()));
            }
            dragging = component;
            dragDx = mmX(e.getX()) - component.xMm();
            dragDy = mmY(e.getY()) - component.yMm();
        } else if (wire != null) {
            setSelection(List.of());
            selectedLabel = null;
            selectedWire = wire.wire().id();
            showProperties();
            redraw();
        } else {
            selectedWire = null;
            selectedLabel = null;
            if (!toggle) {
                setSelection(List.of());
            }
            rubberBand = true;
        }
    }

    private void labelPin(PinHit pin) {
        NetView net = netByPin.get(pin.pin().id());
        askLabel("Label " + pin.label(), net == null ? "" : net.name()).ifPresent(choice -> {
            workbench.apply(List.of(new PlaceNetLabelOp(choice.name(), pin.pin().id().toString(), null, null, null,
                    null, choice.port() ? true : null)));
            workbench.status("Labelled " + pin.label() + " as " + (choice.port() ? "port " : "") + choice.name());
        });
    }

    private void labelWire(WireHit wire) {
        askLabel("Label net " + wire.net().name(), wire.net().name()).ifPresent(choice -> {
            workbench.apply(List.of(new PlaceNetLabelOp(choice.name(), null, wire.net().id().toString(), wire.x(),
                    wire.y(), text(sheet), choice.port() ? true : null)));
            workbench.status("Labelled net " + wire.net().name() + " as " + (choice.port() ? "port " : "")
                    + choice.name());
        });
    }

    /** As {@link #askNetName}; on a child sheet the label can be made a hierarchical port. */
    private java.util.Optional<LabelChoice> askLabel(String header, String initial) {
        var dialog = new TextInputDialog(initial);
        dialog.setTitle("Net label");
        dialog.setHeaderText(header + "\nPins with the same label share one net.");
        dialog.setContentText("Net name:");
        dialog.getEditor().setId("net-label-name");
        var port = new CheckBox("Hierarchical port (a sheet pin on this sheet's symbol in the parent)");
        port.setId("net-label-port");
        boolean child = currentSheet().map(s -> s.parentId() != null).orElse(false);
        if (child) {
            dialog.getDialogPane().setContent(new VBox(8, dialog.getDialogPane().getContent(), port));
        }
        dialog.initOwner(canvas.getScene().getWindow());
        return dialog.showAndWait().map(String::strip).filter(name -> !name.isEmpty())
                .map(name -> new LabelChoice(name, child && port.isSelected()));
    }

    private java.util.Optional<String> askNetName(String header, String initial) {
        var dialog = new TextInputDialog(initial);
        dialog.setTitle("Net label");
        dialog.setHeaderText(header + "\nPins with the same label share one net.");
        dialog.setContentText("Net name:");
        dialog.getEditor().setId("net-label-name");
        dialog.initOwner(canvas.getScene().getWindow());
        return dialog.showAndWait().map(String::strip).filter(name -> !name.isEmpty());
    }

    private LabelBox labelAt(double x, double y) {
        for (int i = labelBoxes.size() - 1; i >= 0; i--) {
            if (labelBoxes.get(i).contains(x, y)) {
                return labelBoxes.get(i);
            }
        }
        return null;
    }

    /** Starts or finishes a wire on a non-pin anchor such as a sheet pin. */
    private void anchorClick(Anchor anchor) {
        if (wireStart == null) {
            wireStart = anchor;
            bends.clear();
            workbench.status("Wiring from " + anchor.label() + "; click a pin to connect it to this port");
        } else {
            finishWire(anchor);
        }
        redraw();
    }

    private void wireClick(MouseEvent e, PinHit pin, WireHit wire) {
        if (wireStart == null) {
            wireStart = pin != null ? Anchor.of(pin) : Anchor.of(wire);
            bends.clear();
            workbench.status("Wiring from " + wireStart.label() + "; click empty space for bends, a pin or wire to "
                    + "finish, Backspace removes a bend, Esc cancels");
        } else if (pin != null) {
            finishWire(Anchor.of(pin));
        } else if (wire != null) {
            finishWire(Anchor.of(wire));
        } else {
            double[] bend = {snap(mmX(e.getX())), snap(mmY(e.getY()))};
            double[] last = bends.isEmpty() ? new double[] {wireStart.x(), wireStart.y()} : bends.getLast();
            if (!WireGeometry.same(last, bend)) {
                bends.add(bend);
            }
        }
        redraw();
    }

    private void finishWire(Anchor end) {
        Anchor start = wireStart;
        if (start.pinId() != null && start.pinId().equals(end.pinId())) {
            workbench.status("A wire cannot start and end on the same pin");
            return;
        }
        if (start.netId() != null && end.netId() != null && !start.netId().equals(end.netId())) {
            workbench.status("Two different nets can only be joined through a pin; finish this wire on a pin");
            return;
        }
        var points = new ArrayList<PointView>();
        if (start.pinId() == null) {
            points.add(new PointView(start.x(), start.y()));
        }
        bends.forEach(b -> points.add(new PointView(b[0], b[1])));
        if (end.pinId() == null) {
            points.add(new PointView(end.x(), end.y()));
        }
        if (start.pinId() == null && end.pinId() == null
                && WireGeometry.same(new double[] {start.x(), start.y()}, new double[] {end.x(), end.y()})) {
            return;
        }
        UUID net = start.netId() != null ? start.netId() : end.netId();
        cancelWire();
        workbench.apply(List.of(new DrawWireOp(text(start.pinId()), text(end.pinId()), text(net), points, null,
                text(sheet))));
        workbench.status("Wired " + start.label() + " to " + end.label());
    }

    private static String text(UUID id) {
        return id == null ? null : id.toString();
    }

    private void cancelWire() {
        wireStart = null;
        bends.clear();
    }

    private void dragged(MouseEvent e) {
        if (Math.hypot(e.getX() - pressX, e.getY() - pressY) > 3) {
            dragMoved = true;
        }
        if (panning) {
            offsetX += e.getX() - mouseX;
            offsetY += e.getY() - mouseY;
        }
        mouseX = e.getX();
        mouseY = e.getY();
        redraw();
    }

    /** While live, a click on a switch or logic input toggles it and a push button is held until release. */
    private boolean liveClick(MouseEvent e) {
        ComponentView hit = componentAt(e.getX(), e.getY());
        if (hit == null || !LiveController.interactive(hit.kind())) {
            return false;
        }
        if (hit.kind().equals("push-button")) {
            heldButton = hit.reference();
            live.input(hit.reference(), "press");
        } else {
            live.input(hit.reference(), "toggle");
        }
        e.consume();
        return true;
    }

    private void released(MouseEvent e) {
        if (heldButton != null) {
            live.input(heldButton, "release");
            heldButton = null;
            return;
        }
        if (dragging != null && dragMoved) {
            double ddx = snap(mmX(e.getX()) - dragDx) - dragging.xMm();
            double ddy = snap(mmY(e.getY()) - dragDy) - dragging.yMm();
            if (ddx != 0 || ddy != 0) {
                var moves = new ArrayList<Operation>();
                for (ComponentView c : movingComponents()) {
                    moves.add(new MoveOp(c.id().toString(), c.xMm() + ddx, c.yMm() + ddy, null));
                }
                workbench.apply(moves);
            }
        }
        if (draggingSymbol != null && dragMoved) {
            var at = draggingSymbol.symbol().at();
            double x = snap(mmX(e.getX()) - symbolDx);
            double y = snap(mmY(e.getY()) - symbolDy);
            if (x != at.xMm() || y != at.yMm()) {
                workbench.apply(List.of(new MoveSheetSymbolOp(draggingSymbol.id().toString(), x, y, null, null)));
            }
        }
        draggingSymbol = null;
        if (rubberBand && dragMoved && project != null) {
            double x0 = mmX(Math.min(pressX, e.getX()));
            double x1 = mmX(Math.max(pressX, e.getX()));
            double y0 = mmY(Math.min(pressY, e.getY()));
            double y1 = mmY(Math.max(pressY, e.getY()));
            var next = new ArrayList<>(selection);
            project.components().stream()
                    .filter(c -> c.xMm() >= x0 && c.xMm() <= x1 && c.yMm() >= y0 && c.yMm() <= y1)
                    .map(ComponentView::id).filter(id -> !next.contains(id)).forEach(next::add);
            setSelection(next);
            workbench.status(selection.size() + " component(s) selected");
        }
        dragging = null;
        panning = false;
        rubberBand = false;
        redraw();
    }

    /** The components a drag moves: the whole selection when the dragged part is in it. */
    private List<ComponentView> movingComponents() {
        if (dragging == null) {
            return List.of();
        }
        return selection.contains(dragging.id()) ? selectedComponents() : List.of(dragging);
    }

    private void zoom(ScrollEvent e) {
        double factor = e.getDeltaY() > 0 ? 1.15 : 1 / 1.15;
        double next = Math.max(1.5, Math.min(40, scale * factor));
        double x = mmX(e.getX());
        double y = mmY(e.getY());
        scale = next;
        offsetX = e.getX() - x * scale;
        offsetY = e.getY() - y * scale;
        redraw();
    }

    private void contextMenu(MouseEvent e, PinHit pin, LabelBox label, ComponentView component, WireHit wire) {
        menu = new ContextMenu();
        if (pin != null) {
            NetView net = netByPin.get(pin.pin().id());
            var start = new MenuItem("Start wire at " + pin.label());
            start.setOnAction(a -> {
                wireStart = Anchor.of(pin);
                bends.clear();
                redraw();
            });
            var addLabel = new MenuItem("Add net label...");
            addLabel.setOnAction(a -> labelPin(pin));
            menu.getItems().addAll(start, addLabel);
            if (net != null) {
                var disconnect = new MenuItem("Disconnect " + pin.label() + " from " + net.name());
                disconnect.setOnAction(a -> workbench.apply(List.of(new DisconnectOp(pin.pin().id().toString()))));
                var rename = new MenuItem("Rename net " + net.name() + "...");
                rename.setOnAction(a -> renameNet(net));
                menu.getItems().addAll(disconnect, rename);
            }
        } else if (label != null) {
            setSelection(List.of());
            selectedWire = null;
            selectedLabel = label.label().id();
            var delete = new MenuItem("Delete label (Del)");
            delete.setOnAction(a -> deleteSelected());
            var rename = new MenuItem("Rename net " + label.net().name() + "...");
            rename.setOnAction(a -> renameNet(label.net()));
            menu.getItems().addAll(delete, rename);
            showProperties();
            redraw();
        } else if (component != null) {
            if (!selection.contains(component.id())) {
                setSelection(List.of(component.id()));
            }
            int count = selection.size();
            var rotate = new MenuItem("Rotate (R)");
            rotate.setOnAction(a -> rotateSelected());
            var delete = new MenuItem(count > 1 ? "Delete " + count + " components (Del)" : "Delete (Del)");
            delete.setOnAction(a -> deleteSelected());
            var copyItem = new MenuItem("Copy");
            copyItem.setOnAction(a -> copy());
            var duplicateItem = new MenuItem("Duplicate");
            duplicateItem.setOnAction(a -> duplicate());
            menu.getItems().addAll(rotate, delete, copyItem, duplicateItem);
            if (commentOpener != null) {
                var commentItem = new MenuItem("Comment on " + component.reference() + "...");
                commentItem.setOnAction(a -> commentOpener.accept(component.id()));
                menu.getItems().add(commentItem);
            }
            if (component.definitionId().startsWith("project.")) {
                var edit = new MenuItem("Edit part " + component.definitionId() + "...");
                edit.setOnAction(a -> openPartEditor(component.definitionId()));
                menu.getItems().add(edit);
            }
        } else if (wire != null) {
            setSelection(List.of());
            selectedLabel = null;
            selectedWire = wire.wire().id();
            var start = new MenuItem("Start wire here (tee)");
            start.setOnAction(a -> {
                wireStart = Anchor.of(wire);
                bends.clear();
                redraw();
            });
            var addLabel = new MenuItem("Add net label here...");
            addLabel.setOnAction(a -> labelWire(wire));
            var delete = new MenuItem("Delete wire (Del)");
            delete.setOnAction(a -> deleteSelected());
            var rename = new MenuItem("Rename net " + wire.net().name() + "...");
            rename.setOnAction(a -> renameNet(wire.net()));
            menu.getItems().addAll(start, addLabel, delete, rename);
            showProperties();
            redraw();
        } else if (clip != null) {
            var pasteItem = new MenuItem("Paste here");
            pasteItem.setOnAction(a -> {
                boolean inside = mouseInside;
                mouseInside = true;
                paste();
                mouseInside = inside;
            });
            menu.getItems().add(pasteItem);
        } else {
            return;
        }
        menu.show(canvas, e.getScreenX(), e.getScreenY());
    }

    /** True during a gesture (wire, drag, rubber band, pan); an automatic reload waits until it ends. */
    boolean interacting() {
        return wireStart != null || dragging != null || draggingSymbol != null || rubberBand || panning;
    }

    // ---- Sheets ----

    /** Restricts a snapshot to one sheet; nets keep only the pins, wires and labels on that sheet. */
    static Snapshot onSheet(Snapshot snapshot, UUID sheetId) {
        if (snapshot == null || sheetId == null) {
            return snapshot;
        }
        var components = snapshot.components().stream().filter(c -> sheetId.equals(c.sheetId())).toList();
        var pins = new HashSet<UUID>();
        components.forEach(c -> c.pins().forEach(p -> pins.add(p.id())));
        var nets = new ArrayList<NetView>();
        for (NetView net : snapshot.nets()) {
            var netPins = net.pinIds().stream().filter(pins::contains).toList();
            var wires = net.wires().stream().filter(w -> sheetId.equals(w.sheetId())).toList();
            var labels = net.labels().stream().filter(l -> sheetId.equals(l.sheetId())).toList();
            if (!netPins.isEmpty() || !wires.isEmpty() || !labels.isEmpty()) {
                nets.add(new NetView(net.id(), net.name(), netPins, wires, labels));
            }
        }
        return new Snapshot(snapshot.id(), snapshot.name(), snapshot.revision(), snapshot.sheets(), components, nets,
                snapshot.board(), snapshot.parts());
    }

    /** Nets with pins, wires or labels on more than one sheet. */
    static Set<UUID> globalNets(Snapshot snapshot) {
        if (snapshot == null || snapshot.sheets().size() < 2) {
            return Set.of();
        }
        var sheetOfPin = new HashMap<UUID, UUID>();
        snapshot.components().forEach(c -> c.pins().forEach(p -> sheetOfPin.put(p.id(), c.sheetId())));
        var global = new HashSet<UUID>();
        for (NetView net : snapshot.nets()) {
            var sheets = new HashSet<UUID>();
            net.pinIds().forEach(pin -> sheets.add(sheetOfPin.get(pin)));
            net.wires().forEach(w -> sheets.add(w.sheetId()));
            net.labels().forEach(l -> sheets.add(l.sheetId()));
            sheets.remove(null);
            if (sheets.size() > 1) {
                global.add(net.id());
            }
        }
        return global;
    }

    /** Sheets in tree order: each root followed by its descendants, depth first, siblings in document order. */
    static List<SheetView> treeOrder(List<SheetView> sheets) {
        var ordered = new ArrayList<SheetView>();
        var known = new HashSet<UUID>();
        sheets.forEach(s -> known.add(s.id()));
        sheets.stream().filter(s -> s.parentId() == null || !known.contains(s.parentId()))
                .forEach(root -> addSubtree(sheets, root, ordered));
        return ordered;
    }

    private static void addSubtree(List<SheetView> sheets, SheetView node, List<SheetView> ordered) {
        if (ordered.contains(node)) {
            return;
        }
        ordered.add(node);
        sheets.stream().filter(s -> node.id().equals(s.parentId())).forEach(c -> addSubtree(sheets, c, ordered));
    }

    /** Nesting depth of {@code sheet}; roots are 0. */
    static int depth(List<SheetView> sheets, SheetView sheet) {
        int depth = 0;
        UUID parent = sheet.parentId();
        while (parent != null && depth < 16) {
            UUID up = parent;
            parent = sheets.stream().filter(s -> s.id().equals(up)).findFirst().map(SheetView::parentId).orElse(null);
            depth++;
        }
        return depth;
    }

    /** The drawn symbol height; the box grows when sheet pins continue below it. */
    static double symbolHeight(SheetView child) {
        double top = child.symbol().at().yMm();
        double bottom = top + child.symbol().heightMm();
        for (SheetPinView pin : child.pins()) {
            bottom = Math.max(bottom, pin.point().yMm() + 5);
        }
        return bottom - top;
    }

    /** Child sheets of the current sheet, drawn on it as sheet symbols. */
    private List<SheetView> childSymbols() {
        if (full == null || sheet == null) {
            return List.of();
        }
        return full.sheets().stream().filter(s -> sheet.equals(s.parentId()) && s.symbol() != null).toList();
    }

    private SheetView symbolAt(double x, double y) {
        double mx = mmX(x);
        double my = mmY(y);
        var children = childSymbols();
        for (int i = children.size() - 1; i >= 0; i--) {
            var child = children.get(i);
            var at = child.symbol().at();
            if (mx >= at.xMm() && mx <= at.xMm() + child.symbol().widthMm() && my >= at.yMm()
                    && my <= at.yMm() + symbolHeight(child)) {
                return child;
            }
        }
        return null;
    }

    private SheetPinHit sheetPinAt(double x, double y) {
        double reach = Math.max(1.2, 6 / scale);
        for (SheetView child : childSymbols()) {
            for (SheetPinView pin : child.pins()) {
                if (Math.abs(mmX(x) - pin.point().xMm()) <= reach && Math.abs(mmY(y) - pin.point().yMm()) <= reach) {
                    return new SheetPinHit(child, pin);
                }
            }
        }
        return null;
    }

    private void symbolMenu(MouseEvent e, SheetView child) {
        var open = new MenuItem("Open sheet " + child.name());
        open.setOnAction(a -> switchSheet(child.id()));
        var rename = new MenuItem("Rename sheet...");
        rename.setOnAction(a -> askSheetName("Rename " + child.name(), child.name()).ifPresent(name ->
                workbench.apply(List.of(new RenameSheetOp(child.id().toString(), name)))));
        var resize = new MenuItem("Resize symbol...");
        resize.setOnAction(a -> {
            var dialog = new TextInputDialog(fmt(child.symbol().widthMm()) + " x " + fmt(child.symbol().heightMm()));
            dialog.setTitle("Sheet symbol");
            dialog.setHeaderText("Size of the " + child.name() + " symbol in mm (width x height, 10 to 1000)");
            dialog.getEditor().setId("sheet-symbol-size");
            dialog.initOwner(canvas.getScene().getWindow());
            dialog.showAndWait().ifPresent(text -> {
                String[] parts = text.toLowerCase(java.util.Locale.ROOT).split("[x\\s,]+");
                try {
                    workbench.apply(List.of(new MoveSheetSymbolOp(child.id().toString(), null, null,
                            Double.parseDouble(parts[0]), Double.parseDouble(parts[parts.length - 1]))));
                } catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) {
                    workbench.status("Enter the size as width x height, for example 40 x 30");
                }
            });
        });
        var delete = new MenuItem("Delete sheet...");
        delete.setOnAction(a -> deleteSheet(child));
        var menu = new ContextMenu(open, rename, resize, new SeparatorMenuItem(), delete);
        menu.show(canvas, e.getScreenX(), e.getScreenY());
    }

    private static String fmt(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    private void configureSheets() {
        sheetBox.setId("sheet-selector");
        sheetBox.setTooltip(new Tooltip("Schematic sheet. Nets are project-wide: equal net labels connect pins on "
                + "different sheets (shown purple). Child sheets are drawn on their parent as sheet symbols whose "
                + "pins are the child's hierarchical ports (orange)."));
        sheetBox.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(SheetView value) {
                if (value == null) {
                    return "";
                }
                int depth = full == null ? 0 : depth(full.sheets(), value);
                return "    ".repeat(depth) + (depth > 0 ? "\u21b3 " : "") + value.name();
            }

            @Override
            public SheetView fromString(String text) {
                return null;
            }
        });
        sheetBox.valueProperty().addListener((o, old, now) -> {
            if (!updatingSheets && now != null && !now.id().equals(sheet)) {
                switchSheet(now.id());
            }
        });
        var add = new MenuItem("Add sheet...");
        add.setOnAction(e -> askSheetName("Add sheet", "Sheet " + (full == null ? 1 : full.sheets().size() + 1))
                .ifPresent(name -> {
                    pendingSheet = name;
                    workbench.apply(List.of(new AddSheetOp(name)));
                }));
        var addChild = new MenuItem("Add child sheet...");
        addChild.setId("sheet-add-child");
        addChild.setOnAction(e -> currentSheet().ifPresent(current -> askSheetName("Add a child sheet to "
                + current.name(), "Sheet " + (full.sheets().size() + 1)).ifPresent(name -> {
                    int siblings = (int) full.sheets().stream().filter(s -> current.id().equals(s.parentId())).count();
                    workbench.apply(List.of(new AddSheetOp(name, current.id().toString(), 20.0 + 40.0 * siblings,
                            20.0, null, null)));
                    workbench.status("Added " + name + " under " + current.name()
                            + "; double-click its symbol to open it");
                })));
        var up = new MenuItem("Open parent sheet");
        up.setId("sheet-up");
        up.setOnAction(e -> currentSheet().map(SheetView::parentId).ifPresent(this::switchSheet));
        var rename = new MenuItem("Rename sheet...");
        rename.setOnAction(e -> currentSheet().ifPresent(current -> askSheetName("Rename " + current.name(),
                current.name()).ifPresent(name -> workbench.apply(List.of(new RenameSheetOp(current.id().toString(),
                name))))));
        var delete = new MenuItem("Delete sheet...");
        delete.setOnAction(e -> currentSheet().ifPresent(this::deleteSheet));
        var move = new Menu("Move selection to");
        sheetMenu.setOnShowing(e -> {
            move.getItems().clear();
            if (full != null) {
                full.sheets().stream().filter(s -> !s.id().equals(sheet)).forEach(target -> {
                    var item = new MenuItem(target.name());
                    item.setOnAction(a -> moveSelectionTo(target));
                    move.getItems().add(item);
                });
            }
            move.setDisable(selection.isEmpty() || move.getItems().isEmpty());
            delete.setDisable(full == null || full.sheets().stream().filter(s -> s.parentId() == null).count() < 2
                    && currentSheet().map(s -> s.parentId() == null).orElse(true));
            up.setDisable(currentSheet().map(s -> s.parentId() == null).orElse(true));
            addChild.setDisable(full == null);
        });
        sheetMenu.getItems().setAll(add, addChild, up, rename, move, new SeparatorMenuItem(), delete);
        sheetMenu.setTooltip(new Tooltip("Add root or child sheets, go up to the parent, rename or delete sheets, or "
                + "move the selected parts to another sheet"));
    }

    private void refreshSheets() {
        updatingSheets = true;
        try {
            if (full == null) {
                sheetBox.getItems().clear();
            } else {
                sheetBox.getItems().setAll(treeOrder(full.sheets()));
                currentSheet().ifPresent(sheetBox::setValue);
            }
        } finally {
            updatingSheets = false;
        }
    }

    private java.util.Optional<SheetView> currentSheet() {
        return full == null ? java.util.Optional.empty()
                : full.sheets().stream().filter(s -> s.id().equals(sheet)).findFirst();
    }

    void switchSheet(UUID sheetId) {
        sheet = sheetId;
        selection.clear();
        selectedWire = null;
        selectedLabel = null;
        cancelWire();
        show(full, null);
        fit();
        currentSheet().ifPresent(s -> workbench.status("Sheet " + s.name() + ": " + project.components().size()
                + " component(s)"));
    }

    private void deleteSheet(SheetView target) {
        var doomed = new HashSet<UUID>();
        doomed.add(target.id());
        for (boolean grew = true; grew; ) {
            grew = full.sheets().stream().filter(s -> s.parentId() != null && doomed.contains(s.parentId()))
                    .map(SheetView::id).toList().stream().map(doomed::add).reduce(false, Boolean::logicalOr);
        }
        long count = full.components().stream().filter(c -> doomed.contains(c.sheetId())).count();
        var confirm = new Alert(Alert.AlertType.CONFIRMATION, "Delete sheet " + target.name()
                + (doomed.size() > 1 ? " with " + (doomed.size() - 1) + " child sheet(s)" : "")
                + (count > 0 ? " and " + count + " component(s)" : "") + "? Undo restores it.",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(canvas.getScene().getWindow());
        confirm.setHeaderText("Delete sheet");
        if (confirm.showAndWait().filter(ButtonType.OK::equals).isPresent()) {
            workbench.apply(List.of(new DeleteSheetOp(target.id().toString())));
        }
    }

    private void moveSelectionTo(SheetView target) {
        var ids = selection.stream().map(UUID::toString).toList();
        workbench.apply(List.of(new MoveToSheetOp(ids, target.id().toString())));
        workbench.status("Moved " + ids.size() + " component(s) to " + target.name()
                + "; wires to them were removed, connections are kept");
    }

    private java.util.Optional<String> askSheetName(String header, String initial) {
        var dialog = new TextInputDialog(initial);
        dialog.setTitle("Sheet");
        dialog.setHeaderText(header);
        dialog.setContentText("Sheet name:");
        dialog.getEditor().setId("sheet-name");
        dialog.initOwner(canvas.getScene().getWindow());
        return dialog.showAndWait().map(String::strip).filter(name -> !name.isEmpty());
    }

    // ---- Commands ----

    private String nextReference(String kind) {
        String prefix = Symbols.referencePrefix(kind);
        int max = 0;
        for (ComponentView c : full.components()) {
            String reference = c.reference();
            if (reference.startsWith(prefix) && reference.length() > prefix.length()
                    && reference.substring(prefix.length()).chars().allMatch(Character::isDigit)) {
                max = Math.max(max, Integer.parseInt(reference.substring(prefix.length())));
            }
        }
        return prefix + (max + 1);
    }

    /** Rotates one part in place, or a group by 90° clockwise about its centre so the parts keep their layout. */
    private void rotateSelected() {
        List<ComponentView> group = selectedComponents();
        if (group.size() == 1) {
            ComponentView c = group.getFirst();
            workbench.apply(List.of(new MoveOp(c.id().toString(), c.xMm(), c.yMm(), (c.rotation() + 90) % 360)));
        } else if (!group.isEmpty()) {
            double cx = snap(group.stream().mapToDouble(ComponentView::xMm).average().orElse(0));
            double cy = snap(group.stream().mapToDouble(ComponentView::yMm).average().orElse(0));
            var moves = new ArrayList<Operation>();
            for (ComponentView c : group) {
                moves.add(new MoveOp(c.id().toString(), snap(cx - (c.yMm() - cy)), snap(cy + (c.xMm() - cx)),
                        (c.rotation() + 90) % 360));
            }
            workbench.apply(moves);
        }
    }

    private void deleteSelected() {
        if (selectedLabel != null) {
            UUID id = selectedLabel;
            selectedLabel = null;
            workbench.apply(List.of(new DeleteNetLabelOp(id)));
            workbench.status("Deleted net label");
            return;
        }
        if (selectedWire != null && selection.isEmpty()) {
            UUID id = selectedWire;
            selectedWire = null;
            workbench.apply(List.of(new DeleteWireOp(id)));
            workbench.status("Deleted wire (pins stay connected; disconnect pins to change the netlist)");
            return;
        }
        deleteComponents(selectedComponents());
    }

    private void deleteComponents(List<ComponentView> group) {
        if (group.isEmpty()) {
            return;
        }
        setSelection(List.of());
        workbench.apply(group.stream().<Operation>map(c -> new DeleteComponentOp(c.id().toString())).toList());
        workbench.status("Deleted " + String.join(", ", group.stream().map(ComponentView::reference).toList()));
    }

    private void renameNet(NetView net) {
        var dialog = new TextInputDialog(net.name());
        dialog.setHeaderText("Rename net " + net.name());
        dialog.initOwner(canvas.getScene().getWindow());
        dialog.showAndWait().filter(name -> !name.isBlank() && !name.equals(net.name()))
                .ifPresent(name -> workbench.apply(List.of(new RenameNetOp(net.id().toString(), name.strip()))));
    }

    private void updateHint() {
        hint.setText(switch (tool) {
            case SELECT -> "Click or box-select parts \u2022 Shift/Ctrl-click adds \u2022 drag to move \u2022 click pins "
                    + "to wire \u2022 R rotate \u2022 Del delete \u2022 Ctrl+C/V/D copy, paste, duplicate \u2022 middle "
                    + "button or Space+drag pans";
            case PLACE -> "Click to place \u2022 Shift-click places repeatedly \u2022 Esc to stop";
            case WIRE -> "Click a pin or wire \u2022 click empty space to bend \u2022 click a pin or wire to finish "
                    + "\u2022 Backspace undoes a bend \u2022 Esc cancels";
            case LABEL -> "Click a pin or wire and type a net name \u2022 equal labels connect without wires "
                    + "\u2022 Esc to stop";
        });
    }

    // ---- Property sheet ----

    private static Label wrapped(String text) {
        var label = new Label(text);
        label.setWrapText(true);
        return label;
    }

    private void showProperties() {
        properties.getChildren().clear();
        if (project == null) {
            properties.getChildren().add(new Label("No project open"));
            return;
        }
        ComponentView c = selectedComponent();
        if (selectedLabel != null) {
            for (NetView net : project.nets()) {
                for (NetLabelView label : net.labels()) {
                    if (label.id().equals(selectedLabel)) {
                        var title = new Label("Net label " + net.name());
                        title.setFont(Font.font(15));
                        var delete = new Button("Delete label");
                        delete.setOnAction(e -> deleteSelected());
                        var rename = new Button("Rename net...");
                        rename.setOnAction(e -> renameNet(net));
                        properties.getChildren().addAll(title, new Label(label.pinId() != null ? "On a pin"
                                        : "On a wire of the net"), new Label(net.pinIds().size() + " pin(s) and "
                                        + net.labels().size() + " label(s) on this net"), new HBox(6, delete, rename),
                                new Separator(), wrapped("Pins labelled with the same name are one net, with or "
                                        + "without wires between them."));
                        return;
                    }
                }
            }
        }
        if (selection.size() > 1) {
            List<ComponentView> group = selectedComponents();
            var title = new Label(group.size() + " components selected");
            title.setFont(Font.font(15));
            var rotate = new Button("Rotate");
            rotate.setOnAction(e -> rotateSelected());
            var delete = new Button("Delete");
            delete.setOnAction(e -> deleteSelected());
            var copyButton = new Button("Copy");
            copyButton.setOnAction(e -> copy());
            var duplicateButton = new Button("Duplicate");
            duplicateButton.setOnAction(e -> duplicate());
            properties.getChildren().addAll(title, wrapped(String.join(", ",
                            group.stream().map(ComponentView::reference).toList())),
                    new HBox(6, rotate, delete), new HBox(6, copyButton, duplicateButton), new Separator(),
                    wrapped("Drag any selected part to move the group. Shift/Ctrl-click adds or removes parts."));
            return;
        }
        if (c == null && selectedWire != null) {
            for (NetView net : project.nets()) {
                for (WireView wire : net.wires()) {
                    if (wire.id().equals(selectedWire)) {
                        var title = new Label("Wire on " + net.name());
                        title.setFont(Font.font(15));
                        var delete = new Button("Delete wire");
                        delete.setOnAction(e -> deleteSelected());
                        var rename = new Button("Rename net...");
                        rename.setOnAction(e -> renameNet(net));
                        properties.getChildren().addAll(title, new Label(wire.points().size() + " point(s), "
                                        + (wire.fromPinId() == null ? "free" : "pin") + " start, "
                                        + (wire.toPinId() == null ? "free" : "pin") + " end"),
                                new Label(net.pinIds().size() + " pin(s) and " + net.wires().size()
                                        + " wire(s) on this net"), new HBox(6, delete, rename), new Separator(),
                                new Label("Wires are drawing only; pin membership defines connectivity."));
                        return;
                    }
                }
            }
        }
        if (c == null) {
            var title = new Label(project.name());
            title.setFont(Font.font(15));
            var rename = new Button("Rename project...");
            rename.setOnAction(e -> {
                var dialog = new TextInputDialog(project.name());
                dialog.setHeaderText("Project name");
                dialog.initOwner(canvas.getScene().getWindow());
                dialog.showAndWait().filter(n -> !n.isBlank() && !n.equals(project.name()))
                        .ifPresent(n -> workbench.apply(List.of(new RenameProjectOp(n.strip()))));
            });
            properties.getChildren().addAll(title, new Label("Revision " + project.revision()),
                    new Label(project.components().size() + " components, " + project.nets().size() + " nets"),
                    rename, new Separator(), new Label("Select a part to edit its properties."));
            return;
        }
        var title = new Label(c.reference() + " \u2014 " + c.name());
        title.setFont(Font.font(15));
        title.setWrapText(true);
        var grid = new GridPane();
        grid.setHgap(6);
        grid.setVgap(6);
        var reference = new TextField(c.reference());
        grid.addRow(0, new Label("Reference"), reference);
        var editors = new LinkedHashMap<String, Control>();
        int row = 1;
        for (ParameterView parameter : c.parameters()) {
            String value = c.properties().getOrDefault(parameter.name(), parameter.defaultValue());
            Control editor;
            if (!parameter.allowedValues().isEmpty()) {
                var choice = new ComboBox<String>();
                choice.getItems().setAll(parameter.allowedValues());
                choice.setValue(value);
                editor = choice;
            } else {
                var field = new TextField(value);
                field.setPromptText(parameter.defaultValue());
                editor = field;
            }
            editor.setTooltip(new Tooltip(parameter.name() + (parameter.unit().isEmpty() ? "" : " [" + parameter.unit()
                    + "]") + "; SI prefixes such as p n u m k M are accepted"));
            editors.put(parameter.name(), editor);
            grid.addRow(row++, new Label(parameter.name() + (parameter.unit().isEmpty() ? "" : " (" + parameter.unit()
                    + ")")), editor);
        }
        var apply = new Button("Apply");
        apply.setDefaultButton(true);
        apply.setOnAction(e -> {
            var operations = new ArrayList<Operation>();
            var changed = new LinkedHashMap<String, String>();
            editors.forEach((name, editor) -> {
                String value = editor instanceof ComboBox<?> box ? String.valueOf(box.getValue())
                        : ((TextField) editor).getText().strip();
                if (!value.equals(c.properties().get(name))) {
                    changed.put(name, value);
                }
            });
            if (!changed.isEmpty()) {
                operations.add(new SetPropertiesOp(c.id().toString(), changed));
            }
            if (!reference.getText().strip().equals(c.reference())) {
                operations.add(new SetReferenceOp(c.id().toString(), reference.getText().strip()));
            }
            if (!operations.isEmpty()) {
                workbench.apply(operations);
            }
        });
        var rotate = new Button("Rotate");
        rotate.setOnAction(e -> rotateSelected());
        var delete = new Button("Delete");
        delete.setOnAction(e -> deleteSelected());
        properties.getChildren().addAll(title, new Label(c.definitionId() + " v" + c.definitionVersion()
                        + (c.physical() ? "" : " \u2022 virtual (no footprint)")), grid,
                new HBox(6, apply, rotate, delete), new Separator(), new Label("Pins"));
        if (c.definitionId().startsWith("project.")) {
            var editPart = new Button("Edit part " + c.definitionId() + "...");
            editPart.setOnAction(e -> openPartEditor(c.definitionId()));
            properties.getChildren().add(3, editPart);
        }
        for (PinView pin : c.pins()) {
            NetView net = netByPin.get(pin.id());
            var label = new Label(pin.number() + " (" + pin.name() + ") \u2192 " + (net == null ? "unconnected" : net.name()));
            label.setTextFill(net == null && pin.required() ? Color.FIREBRICK : Color.BLACK);
            var line = new HBox(6, label);
            if (net != null) {
                var disconnect = new Button("\u2715");
                disconnect.setTooltip(new Tooltip("Disconnect this pin"));
        disconnect.setAccessibleText("Disconnect this pin");
                disconnect.setOnAction(e -> workbench.apply(List.of(new DisconnectOp(pin.id().toString()))));
                var rename = new Button("Rename net");
                rename.setOnAction(e -> renameNet(net));
                line.getChildren().addAll(disconnect, rename);
            }
            properties.getChildren().add(line);
        }
    }

    // ---- Rendering ----

    void redraw() {
        render(canvas);
        updateAccessibleText();
    }

    void exportImage() {
        ImageExport.save(root.getScene().getWindow(), workbench, "Export schematic image", imageName("schematic"),
                () -> exportImage(EXPORT_PX_PER_MM));
    }

    private void saveScope() {
        ImageExport.save(root.getScene().getWindow(), workbench, "Save live scope image", imageName("scope"),
                livePanel::scopeImage);
    }

    private String imageName(String suffix) {
        return (project == null ? "expanse" : project.name()) + "-" + suffix;
    }

    /**
     * The whole schematic on white without grid, selection or tool previews, at {@code pxPerMm} (reduced so neither
     * side exceeds {@link #MAX_EXPORT_PX}); live state is included while a live session runs. {@code null} when empty.
     */
    WritableImage exportImage(double pxPerMm) {
        if (project == null || project.components().isEmpty()) {
            return null;
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (ComponentView c : project.components()) {
            double[] h = Symbols.halfExtents(c);
            minX = Math.min(minX, c.xMm() - h[0]);
            maxX = Math.max(maxX, c.xMm() + h[0]);
            minY = Math.min(minY, c.yMm() - h[1]);
            maxY = Math.max(maxY, c.yMm() + h[1]);
        }
        for (NetView net : project.nets()) {
            for (WireView wire : net.wires()) {
                for (PointView p : wire.points()) {
                    minX = Math.min(minX, p.xMm());
                    maxX = Math.max(maxX, p.xMm());
                    minY = Math.min(minY, p.yMm());
                    maxY = Math.max(maxY, p.yMm());
                }
            }
        }
        double margin = 10;
        minX -= margin;
        minY -= margin;
        maxX += margin;
        maxY += margin;
        double s = Math.min(pxPerMm, MAX_EXPORT_PX / Math.max(maxX - minX, maxY - minY));
        var target = new Canvas(Math.ceil((maxX - minX) * s), Math.ceil((maxY - minY) * s));
        double savedScale = scale, savedX = offsetX, savedY = offsetY;
        exporting = true;
        try {
            scale = s;
            offsetX = -minX * s;
            offsetY = -minY * s;
            render(target);
            var parameters = new SnapshotParameters();
            parameters.setFill(Color.WHITE);
            return target.snapshot(parameters, null);
        } finally {
            exporting = false;
            scale = savedScale;
            offsetX = savedX;
            offsetY = savedY;
        }
    }

    /**
     * Shows comment badges ({@code counts}: unresolved threads per component) that open {@code opener} when clicked,
     * and a "Comment on" action in the component menu; a {@code null} opener turns both off.
     */
    void setComments(Map<UUID, Integer> counts, java.util.function.Consumer<UUID> opener) {
        commentCounts = Map.copyOf(counts);
        commentOpener = opener;
        redraw();
    }

    int commentBadgeCount() {
        return commentBadges.size();
    }

    private void drawCommentBadges(GraphicsContext g, List<ComponentView> components) {
        commentBadges.clear();
        if (commentOpener == null || commentCounts.isEmpty()) {
            return;
        }
        g.setFont(Font.font("System", javafx.scene.text.FontWeight.BOLD, Math.max(9, Math.min(12, scale * 1.2))));
        g.setTextAlign(javafx.scene.text.TextAlignment.CENTER);
        g.setTextBaseline(javafx.geometry.VPos.CENTER);
        for (ComponentView c : components) {
            int count = commentCounts.getOrDefault(c.id(), 0);
            if (count <= 0) {
                continue;
            }
            double h = Math.max(14, scale * 1.8);
            double w = h * (count > 9 ? 1.6 : 1.25);
            double x = sx(c.xMm()) - scale * 3 - w;
            double y = sy(c.yMm()) - scale * 3 - h;
            g.setFill(Color.web("#f9a825"));
            g.fillRoundRect(x, y, w, h, 6, 6);
            g.fillPolygon(new double[] {x + w * 0.55, x + w * 0.85, x + w * 0.85},
                    new double[] {y + h - 1, y + h - 1, y + h + h * 0.35}, 3);
            g.setFill(Color.web("#3e2723"));
            g.fillText(count > 99 ? "99+" : Integer.toString(count), x + w / 2, y + h / 2);
            commentBadges.put(c.id(), new double[] {x, y, w, h * 1.35});
        }
        g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
        g.setTextBaseline(javafx.geometry.VPos.BASELINE);
    }

    private UUID commentBadgeAt(double x, double y) {
        for (var entry : commentBadges.entrySet()) {
            double[] b = entry.getValue();
            if (x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3]) {
                return entry.getKey();
            }
        }
        return null;
    }

    private void render(Canvas surface) {
        GraphicsContext g = surface.getGraphicsContext2D();
        double width = surface.getWidth();
        double height = surface.getHeight();
        g.setFill(exporting ? Color.WHITE : Color.web("#fbfbf8"));
        g.fillRect(0, 0, width, height);
        if (project == null) {
            g.setFill(Color.GRAY);
            g.fillText("Create or open a project (File menu) to start drawing a schematic.", 20, 30);
            return;
        }
        double step = Symbols.GRID * scale;
        if (step >= 8 && !exporting) {
            g.setFill(Color.web("#d5d8dc"));
            double startX = offsetX % step;
            double startY = offsetY % step;
            for (double x = startX; x < width; x += step) {
                for (double y = startY; y < height; y += step) {
                    g.fillRect(x - 0.5, y - 0.5, 1.2, 1.2);
                }
            }
        }
        var positions = new HashMap<UUID, double[]>();
        var components = new ArrayList<ComponentView>();
        var moving = new HashSet<UUID>();
        double ddx = 0;
        double ddy = 0;
        if (dragging != null && dragMoved && !exporting) {
            movingComponents().forEach(c -> moving.add(c.id()));
            ddx = snap(mmX(mouseX) - dragDx) - dragging.xMm();
            ddy = snap(mmY(mouseY) - dragDy) - dragging.yMm();
        }
        for (ComponentView c : project.components()) {
            ComponentView shown = c;
            if (moving.contains(c.id())) {
                shown = withPosition(c, c.xMm() + ddx, c.yMm() + ddy);
            }
            components.add(shown);
            for (PinView p : shown.pins()) {
                positions.put(p.id(), Symbols.pin(shown, p));
            }
        }
        drawNets(g, positions);
        drawSheetSymbols(g);
        for (ComponentView component : components) {
            ComponentView c = live.active() ? liveView(component) : component;
            boolean isSelected = !exporting && selection.contains(c.id());
            g.save();
            g.translate(sx(c.xMm()), sy(c.yMm()));
            g.scale(scale, scale);
            g.rotate(c.rotation());
            g.setStroke(isSelected ? SELECTED : INK);
            g.setFill(isSelected ? SELECTED : INK);
            Symbols.drawBody(g, c);
            g.restore();
            g.setFill(isSelected ? SELECTED : INK);
            Symbols.drawLabels(g, c, sx(c.xMm()), sy(c.yMm()), scale);
            for (PinView p : c.pins()) {
                if (Symbols.hidden(c.kind(), p.number()) && !netByPin.containsKey(p.id())) {
                    continue;
                }
                double[] at = positions.get(p.id());
                boolean connected = netByPin.containsKey(p.id());
                double r = Math.max(2, scale * 0.35);
                if (connected) {
                    g.setFill(WIRE);
                    g.fillOval(sx(at[0]) - r, sy(at[1]) - r, 2 * r, 2 * r);
                } else {
                    g.setStroke(p.required() ? Color.FIREBRICK : Color.GRAY);
                    g.setLineWidth(1.2);
                    g.strokeOval(sx(at[0]) - r, sy(at[1]) - r, 2 * r, 2 * r);
                }
            }
        }
        drawLabels(g, positions, components);
        if (live.active()) {
            drawLive(g, components);
        }
        if (exporting) {
            return;
        }
        drawCommentBadges(g, components);
        if (rubberBand && dragMoved) {
            double x = Math.min(pressX, mouseX);
            double y = Math.min(pressY, mouseY);
            g.setFill(Color.web("#1565c0", 0.08));
            g.fillRect(x, y, Math.abs(mouseX - pressX), Math.abs(mouseY - pressY));
            g.setStroke(SELECTED);
            g.setLineWidth(1);
            g.setLineDashes(4, 3);
            g.strokeRect(x, y, Math.abs(mouseX - pressX), Math.abs(mouseY - pressY));
            g.setLineDashes();
        }
        if (wireStart != null) {
            var preview = new ArrayList<double[]>();
            preview.add(new double[] {wireStart.x(), wireStart.y()});
            preview.addAll(bends);
            PinHit target = pinAt(mouseX, mouseY);
            preview.add(target != null ? new double[] {target.x(), target.y()}
                    : new double[] {snap(mmX(mouseX)), snap(mmY(mouseY))});
            var path = WireGeometry.orthogonal(preview);
            g.setStroke(SELECTED);
            g.setLineWidth(1.5);
            g.setLineDashes(6, 4);
            stroke(g, path);
            g.setLineDashes();
        }
        if (tool == Tool.PLACE && palette.getSelectionModel().getSelectedItem() != null) {
            g.setStroke(Color.web("#90a4ae"));
            g.setLineWidth(1);
            double x = sx(snap(mmX(mouseX)));
            double y = sy(snap(mmY(mouseY)));
            g.strokeLine(x - 8, y, x + 8, y);
            g.strokeLine(x, y - 8, x, y + 8);
        }
    }

    private void drawNets(GraphicsContext g, Map<UUID, double[]> positions) {
        double lineWidth = Math.max(1.2, scale * 0.22);
        g.setFont(Font.font(Math.max(9, Math.min(12, scale * 1.2))));
        for (NetView net : project.nets()) {
            var paths = new LinkedHashMap<UUID, List<double[]>>();
            for (WireView wire : net.wires()) {
                var path = WireGeometry.path(wire, positions);
                if (path != null) {
                    paths.put(wire.id(), path);
                }
            }
            var groups = WireGeometry.groups(net, positions, paths);
            var points = new ArrayList<double[]>();
            var groupOf = new ArrayList<Integer>();
            for (int i = 0; i < groups.size(); i++) {
                for (UUID pin : groups.get(i)) {
                    points.add(positions.get(pin));
                    groupOf.add(i);
                }
            }
            g.setLineWidth(lineWidth);
            Color wire = wireColor(net);
            for (var entry : paths.entrySet()) {
                g.setStroke(!exporting && entry.getKey().equals(selectedWire) ? SELECTED : wire);
                stroke(g, entry.getValue());
            }
            g.setStroke(wire);
            if (paths.isEmpty()) {
                drawTree(g, points, groupOf);
            } else {
                // Pins not yet joined by drawn wires are shown as a dashed ratsnest.
                g.setLineWidth(1);
                g.setLineDashes(4, 4);
                drawTree(g, points, groupOf);
                g.setLineDashes();
                g.setFill(wire);
                double r = Math.max(2.5, scale * 0.45);
                for (double[] junction : WireGeometry.junctions(List.copyOf(paths.values()))) {
                    g.fillOval(sx(junction[0]) - r, sy(junction[1]) - r, 2 * r, 2 * r);
                }
            }
            double[] first = !points.isEmpty() ? points.getFirst()
                    : paths.isEmpty() ? null : paths.values().iterator().next().getFirst();
            Double volts = live.active() ? live.voltage(net.name()) : null;
            if (first != null && (net.labels().isEmpty() || volts != null)) {
                g.setFill(volts != null ? wire.darker() : Color.web("#2e7d32"));
                g.fillText((net.labels().isEmpty() ? net.name() : "") + (volts == null ? ""
                        : (net.labels().isEmpty() ? "  " : "") + SimulationPane.format(volts, "V")),
                        sx(first[0]) + 4, sy(first[1]) - 4);
            }
        }
    }

    /** Live wires are coloured by voltage: grey at 0 V, towards red when positive and blue when negative. */
    private Color wireColor(NetView net) {
        Double volts = live.active() ? live.voltage(net.name()) : null;
        if (volts == null || !Double.isFinite(volts)) {
            return WIRE;
        }
        double max = 1;
        for (Double v : live.frame().nodeVoltages().values()) {
            if (v != null && Double.isFinite(v)) {
                max = Math.max(max, Math.abs(v));
            }
        }
        double t = Math.min(1, Math.abs(volts) / max);
        Color zero = Color.web("#90a4ae");
        return zero.interpolate(volts >= 0 ? Color.web("#e53935") : Color.web("#1e88e5"), t);
    }

    /** The symbol as the running circuit has it: switch positions, pressed buttons and input levels. */
    private ComponentView liveView(ComponentView c) {
        LivePartView part = live.part(c.reference());
        if (part == null) {
            return c;
        }
        String key = switch (c.kind()) {
            case "switch" -> "state";
            case "push-button" -> "pressed";
            case "logic-input" -> "level";
            default -> null;
        };
        if (key == null) {
            return c;
        }
        var properties = new HashMap<>(c.properties());
        properties.put(key, c.kind().equals("push-button") ? String.valueOf(part.active()) : part.text());
        return new ComponentView(c.id(), c.sheetId(), c.reference(), c.definitionId(), c.definitionVersion(), c.name(),
                c.kind(), c.xMm(), c.yMm(), c.rotation(), Map.copyOf(properties), c.parameters(), c.physical(),
                c.pins());
    }

    /** LED glow, buzzer sound waves, probe read-outs and alert badges on top of the schematic. */
    private void drawLive(GraphicsContext g, List<ComponentView> components) {
        var alerts = new HashMap<String, LiveAlertView>();
        if (live.frame() != null) {
            for (LiveAlertView alert : live.frame().alerts()) {
                alerts.merge(alert.reference(), alert, (a, b) -> a.severity().equals("ERROR") ? a : b);
            }
        }
        g.setFont(Font.font("System", javafx.scene.text.FontWeight.BOLD, Math.max(9, Math.min(13, scale * 1.3))));
        for (ComponentView c : components) {
            LivePartView part = live.part(c.reference());
            double x = sx(c.xMm());
            double y = sy(c.yMm());
            if (part != null) {
                switch (c.kind()) {
                    case "led" -> {
                        if (part.active()) {
                            Color color = Symbols.ledColor(c.properties().get("color"));
                            double radius = scale * (2.5 + 2.5 * part.level());
                            g.setFill(new javafx.scene.paint.RadialGradient(0, 0, x, y, radius, false,
                                    javafx.scene.paint.CycleMethod.NO_CYCLE,
                                    new javafx.scene.paint.Stop(0, color.deriveColor(0, 1, 1, 0.35 + 0.5 * part.level())),
                                    new javafx.scene.paint.Stop(1, color.deriveColor(0, 1, 1, 0))));
                            g.fillOval(x - radius, y - radius, 2 * radius, 2 * radius);
                        }
                    }
                    case "buzzer" -> {
                        if (part.active()) {
                            g.setStroke(Color.web("#ef6c00"));
                            g.setLineWidth(Math.max(1, scale * 0.2));
                            for (int i = 1; i <= 3; i++) {
                                double r = scale * (2 + i * 1.1);
                                g.strokeArc(x - r, y - r, 2 * r, 2 * r, 50, 80, javafx.scene.shape.ArcType.OPEN);
                            }
                        }
                    }
                    case "probe-voltage", "probe-current", "probe-logic" -> drawTag(g, c, part, x, y);
                    default -> {
                    }
                }
            }
            LiveAlertView alert = alerts.get(c.reference());
            if (alert != null) {
                double r = Math.max(7, scale * 1.2);
                double bx = x + scale * 3;
                double by = y - scale * 3;
                g.setFill(alert.severity().equals("ERROR") ? Color.web("#d32f2f") : Color.web("#f9a825"));
                g.fillPolygon(new double[] {bx, bx - r, bx + r}, new double[] {by - r, by + r * 0.8, by + r * 0.8}, 3);
                g.setFill(Color.WHITE);
                g.setTextAlign(javafx.scene.text.TextAlignment.CENTER);
                g.fillText("!", bx, by + r * 0.6);
                g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
            }
        }
    }

    private void drawTag(GraphicsContext g, ComponentView c, LivePartView part, double x, double y) {
        String text = switch (c.kind()) {
            case "probe-voltage" -> SimulationPane.format(part.level(), "V");
            case "probe-current" -> SimulationPane.format(part.level(), "A");
            default -> part.text();
        };
        boolean logicHigh = c.kind().equals("probe-logic") && "H".equals(part.text());
        var measure = new Text(text);
        measure.setFont(g.getFont());
        double w = measure.getLayoutBounds().getWidth() + 8;
        double h = measure.getLayoutBounds().getHeight() + 2;
        double tx = x + scale * 3;
        double ty = y - scale * 3 - h;
        g.setFill(c.kind().equals("probe-logic") ? (logicHigh ? Color.web("#c62828") : Color.web("#37474f"))
                : Color.web("#263238", 0.85));
        g.fillRoundRect(tx, ty, w, h, 6, 6);
        g.setFill(Color.WHITE);
        g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
        g.setTextBaseline(javafx.geometry.VPos.TOP);
        g.fillText(text, tx + 4, ty + 1);
        g.setTextBaseline(javafx.geometry.VPos.BASELINE);
    }

    /**
     * Net labels as flags pointing at their pin or wire point, on the side away from the part body; the drawn boxes are
     * kept for hit testing.
     */
    /** Child sheets as boxes with their name above and their sheet pins (hierarchical ports) on the edges. */
    private void drawSheetSymbols(GraphicsContext g) {
        Font name = Font.font("System", javafx.scene.text.FontWeight.BOLD, Math.max(9, Math.min(14, scale * 1.4)));
        Font pinFont = Font.font("System", Math.max(8, Math.min(12, scale * 1.1)));
        for (SheetView child : childSymbols()) {
            var symbol = child.symbol();
            double dx = 0;
            double dy = 0;
            if (!exporting && draggingSymbol != null && draggingSymbol.id().equals(child.id()) && dragMoved) {
                dx = snap(mmX(mouseX) - symbolDx) - symbol.at().xMm();
                dy = snap(mmY(mouseY) - symbolDy) - symbol.at().yMm();
            }
            double x = sx(symbol.at().xMm() + dx);
            double y = sy(symbol.at().yMm() + dy);
            double w = symbol.widthMm() * scale;
            double h = symbolHeight(child) * scale;
            boolean dragged = !exporting && draggingSymbol != null && draggingSymbol.id().equals(child.id());
            g.setFill(Color.web("#eef4fb"));
            g.fillRect(x, y, w, h);
            g.setStroke(dragged ? SELECTED : Color.web("#1565c0"));
            g.setLineWidth(dragged ? 2.4 : 1.6);
            g.strokeRect(x, y, w, h);
            g.setFill(Color.web("#0d47a1"));
            g.setFont(name);
            g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
            g.fillText(child.name(), x, y - 4);
            g.setFont(pinFont);
            for (SheetPinView pin : child.pins()) {
                double px = sx(pin.point().xMm() + dx);
                double py = sy(pin.point().yMm() + dy);
                boolean left = !"right".equals(pin.side());
                g.setFill(Color.web("#e65100"));
                g.fillRect(px - 3, py - 3, 6, 6);
                g.setFill(Color.web("#bf360c"));
                g.setTextAlign(left ? javafx.scene.text.TextAlignment.LEFT : javafx.scene.text.TextAlignment.RIGHT);
                g.fillText(pin.net(), left ? px + 6 : px - 6, py + 4);
            }
            g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
        }
    }

    private void drawLabels(GraphicsContext g, Map<UUID, double[]> positions, List<ComponentView> components) {
        labelBoxes.clear();
        var centreOfPin = new HashMap<UUID, double[]>();
        for (ComponentView c : components) {
            c.pins().forEach(p -> centreOfPin.put(p.id(), new double[] {c.xMm(), c.yMm()}));
        }
        Font font = Font.font("System", javafx.scene.text.FontWeight.BOLD, Math.max(9, Math.min(13, scale * 1.3)));
        g.setFont(font);
        var measure = new Text();
        measure.setFont(font);
        for (NetView net : project.nets()) {
            measure.setText(net.name());
            double textWidth = measure.getLayoutBounds().getWidth();
            double height = measure.getLayoutBounds().getHeight() + 4;
            double width = textWidth + 10 + height / 2;
            for (NetLabelView label : net.labels()) {
                double[] at = label.pinId() != null ? positions.get(label.pinId())
                        : label.point() == null ? null : new double[] {label.point().xMm(), label.point().yMm()};
                if (at == null) {
                    continue;
                }
                double[] centre = label.pinId() == null ? null : centreOfPin.get(label.pinId());
                boolean left = centre != null && at[0] < centre[0] - 1e-6;
                double ax = sx(at[0]);
                double ay = sy(at[1]);
                double gap = 4;
                double x = left ? ax - gap - width : ax + gap;
                double y = ay - height / 2;
                boolean isSelected = !exporting && label.id().equals(selectedLabel);
                double tip = height / 2;
                double[] xs = left ? new double[] {x, x + width - tip, x + width, x + width - tip, x}
                        : new double[] {x, x + tip, x + width, x + width, x + tip};
                double[] ys = left ? new double[] {y, y, ay, y + height, y + height}
                        : new double[] {ay, y, y, y + height, y + height};
                // Labels whose net continues on another sheet are drawn purple (global) instead of green (local)
                // and hierarchical ports orange
                boolean global = globalNets.contains(net.id());
                boolean port = label.port();
                g.setFill(isSelected ? Color.web("#e3f2fd")
                        : Color.web(port ? "#fff3e0" : global ? "#f3e5f5" : "#fffde7"));
                g.fillPolygon(xs, ys, 5);
                g.setStroke(isSelected ? SELECTED : Color.web(port ? "#e65100" : global ? "#6a1b9a" : "#2e7d32"));
                g.setLineWidth(isSelected ? 2 : port ? 1.8 : 1.2);
                g.strokePolygon(xs, ys, 5);
                g.setFill(isSelected ? SELECTED : Color.web(port ? "#bf360c" : global ? "#4a148c" : "#1b5e20"));
                g.fillText(net.name(), left ? x + 4 : x + tip + 2, y + height - 5);
                labelBoxes.add(new LabelBox(label, net, x, y, width, height));
            }
        }
    }

    private void stroke(GraphicsContext g, List<double[]> path) {
        double[] xs = new double[path.size()];
        double[] ys = new double[path.size()];
        for (int i = 0; i < path.size(); i++) {
            xs[i] = sx(path.get(i)[0]);
            ys[i] = sy(path.get(i)[1]);
        }
        g.strokePolyline(xs, ys, path.size());
    }

    /**
     * Prim's minimum spanning tree with Manhattan distance, drawn as L-shaped segments. Points in the same group are
     * already joined, so they connect at zero cost and only edges between groups are drawn.
     */
    private void drawTree(GraphicsContext g, List<double[]> points, List<Integer> groupOf) {
        if (points.isEmpty()) {
            return;
        }
        boolean[] inTree = new boolean[points.size()];
        double[] best = new double[points.size()];
        int[] parent = new int[points.size()];
        java.util.Arrays.fill(best, Double.MAX_VALUE);
        best[0] = 0;
        parent[0] = -1;
        for (int round = 0; round < points.size(); round++) {
            int next = -1;
            for (int i = 0; i < points.size(); i++) {
                if (!inTree[i] && (next < 0 || best[i] < best[next])) {
                    next = i;
                }
            }
            inTree[next] = true;
            if (parent[next] >= 0 && !groupOf.get(parent[next]).equals(groupOf.get(next))) {
                double[] a = points.get(parent[next]);
                double[] b = points.get(next);
                g.strokeLine(sx(a[0]), sy(a[1]), sx(b[0]), sy(a[1]));
                g.strokeLine(sx(b[0]), sy(a[1]), sx(b[0]), sy(b[1]));
            }
            for (int i = 0; i < points.size(); i++) {
                double distance = groupOf.get(i).equals(groupOf.get(next)) ? 0
                        : Math.abs(points.get(i)[0] - points.get(next)[0])
                        + Math.abs(points.get(i)[1] - points.get(next)[1]);
                if (!inTree[i] && distance < best[i]) {
                    best[i] = distance;
                    parent[i] = next;
                }
            }
        }
    }

    private static ComponentView withPosition(ComponentView c, double x, double y) {
        return new ComponentView(c.id(), c.sheetId(), c.reference(), c.definitionId(), c.definitionVersion(), c.name(),
                c.kind(), x, y, c.rotation(), c.properties(), c.parameters(), c.physical(), c.pins());
    }
}
