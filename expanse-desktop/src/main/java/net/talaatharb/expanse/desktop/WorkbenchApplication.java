package net.talaatharb.expanse.desktop;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.connector.ConnectorException;
import net.talaatharb.expanse.connector.WorkbenchClient;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;

/**
 * Desktop shell: menus, the open-project lifecycle (new, open, save, save as) and the schematic, simulation, PCB and
 * 3D views. All server calls run on one worker thread; every edit is a transactional change set.
 */
public final class WorkbenchApplication extends Application implements Workbench {
    private static final int PAGE = 50;

    /** Replaces the native file chooser, which UI tests cannot drive; {@code save} tells save from open. */
    interface FileDialog {
        File choose(boolean save);
    }

    static volatile FileDialog fileDialog;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "workbench-requests");
        thread.setDaemon(true);
        return thread;
    });
    private LocalServer localServer = new LocalServer();
    private volatile ConfigurableApplicationContext context;
    private WorkbenchApi api;
    private Exception startupFailure;
    private final HealthMonitor health = new HealthMonitor();
    private final Circle healthDot = new Circle(5, Color.GRAY);
    private final Label healthLabel = new Label("server", healthDot);
    private String identity;
    /** The signed-in caller, or {@code null} when unknown (offline or an older server). */
    private net.talaatharb.expanse.dto.ApiModels.CallerView caller;
    private ProjectSession session;
    private Stage stage;
    private BorderPane root;
    private final TabPane tabs = new TabPane();
    private final Label status = new Label("Ready");
    private final Label projectLabel = new Label();
    private final Label presenceLabel = new Label();
    private Collaboration collaboration;
    /** Comments, presence and activity: always in remote mode, in local mode when enabled in Settings. */
    private boolean collaborationEnabled;
    private UUID collaborationProject;
    private List<net.talaatharb.expanse.dto.ApiModels.CommentView> comments = List.of();
    private CommentsDialog commentsDialog;
    /** Latest revision the server reported for the open project (presence heartbeat), or -1. */
    private long serverRevision = -1;
    private long notifiedRevision = -1;
    private final ProgressIndicator busy = new ProgressIndicator();
    private SchematicPane schematic;
    private SimulationPane simulation;
    private PcbPane pcb;
    private AssemblyPane assembly;
    private Snapshot current;
    private Path currentFile;
    private boolean dirty;
    private UUID selected;
    private int pending;
    private javafx.scene.Node focusBeforeBusy;

    /** Session state captured on the worker thread and published to the FX thread. */
    private record State(Snapshot snapshot, Path file, boolean dirty, List<Diagnostic> diagnostics,
                         HistoryView history) {
    }

    private final MenuItem undoItem = item("Undo", "Shortcut+Z", () -> step(true));
    private final MenuItem redoItem = item("Redo", "Shortcut+Y", () -> step(false));

    @Override
    public void init() {
        try {
            connect();
        } catch (Exception e) {
            // start() offers File > Settings instead of failing to launch with an unusable configuration.
            startupFailure = e;
        }
    }

    /**
     * Builds the client context from the command line, environment and settings file, then connects (in local mode,
     * starting a child server when none is listening). Fields change only on success.
     */
    private void connect() throws Exception {
        ConfigurableApplicationContext next = null;
        var server = new LocalServer();
        try {
            next = new SpringApplicationBuilder(DesktopConfiguration.class).web(WebApplicationType.NONE)
                    .listeners((org.springframework.context.ApplicationListener<
                            org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent>)
                            event -> {
                                DesktopSettings.load(event.getEnvironment());
                                LocalServer.provisionToken(event.getEnvironment());
                            })
                    .run(getParameters().getRaw().toArray(String[]::new));
            WorkbenchApi client = next.getBean(WorkbenchClient.class);
            server.connect(next.getEnvironment(), client);
            context = next;
            api = client;
            localServer = server;
            session = new ProjectSession(client, new Autosave(LocalServer.dataDirectory(next.getEnvironment())
                    .resolve("autosave")));
        } catch (Exception e) {
            server.close();
            if (next != null) {
                next.close();
            }
            throw e;
        }
    }

    private void disconnect() {
        localServer.close();
        if (context != null) {
            context.close();
        }
    }

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        schematic = new SchematicPane(this);
        simulation = new SimulationPane(this);
        pcb = new PcbPane(this);
        assembly = new AssemblyPane(this);
        tabs.getTabs().setAll(tab("Schematic", schematic.node()), tab("Simulation", simulation.node()),
                tab("PCB", pcb.node()), tab("3D", assembly.node()));
        for (var pane : List.of(schematic.node(), simulation.node(), pcb.node(), assembly.node())) {
            Icons.decorate((javafx.scene.Parent) pane);
        }
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, old, now) -> {
            pcb.setActive(now.intValue() == 2);
            assembly.setActive(now.intValue() == 3);
        });
        status.setId("workbench-status");
        busy.setPrefSize(16, 16);
        busy.setVisible(false);
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        healthLabel.setTooltip(new Tooltip("Checking the server..."));
        healthLabel.setOnMouseClicked(e -> openSettings());
        healthLabel.setCursor(javafx.scene.Cursor.HAND);
        presenceLabel.setId("presence-label");
        presenceLabel.setGraphic(Icons.icon("mdi2a-account-multiple"));
        presenceLabel.setTooltip(new Tooltip());
        presenceLabel.setVisible(false);
        presenceLabel.setManaged(false);
        collaboration = new Collaboration(this::collaborationUpdate);
        var statusBar = new HBox(8, busy, status, spacer, presenceLabel, projectLabel,
                new Separator(javafx.geometry.Orientation.VERTICAL), healthLabel);
        statusBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        statusBar.setPadding(new Insets(3, 8, 3, 8));
        statusBar.getStyleClass().add("status-bar");
        root = new BorderPane(tabs);
        var menuBar = menuBar();
        Icons.decorate(menuBar);
        undoItem.setGraphic(Icons.icon("mdi2u-undo"));
        redoItem.setGraphic(Icons.icon("mdi2r-redo"));
        root.setTop(menuBar);
        root.setBottom(statusBar);
        var scene = new Scene(root, 1400, 900);
        scene.getStylesheets().add(WorkbenchApplication.class.getResource("workbench.css").toExternalForm());
        stage.getIcons().setAll(AppIcon.images());
        scene.getAccelerators().put(KeyCombination.keyCombination("Shortcut+Shift+Z"), () -> step(false));
        stage.setScene(scene);
        updateHistory(null);
        stage.setMaximized(true);
        stage.setOnCloseRequest(e -> {
            if (!confirmDiscard("closing")) {
                e.consume();
            } else {
                abandonAutosave();
            }
        });
        updateTitle();
        stage.show();
        health.start(this::serverUrl, h -> Platform.runLater(() -> showHealth(h)));
        if (startupFailure != null) {
            recoverStartup(startupFailure);
            return;
        }
        connected();
        startAutosave();
        String open = property("expanse.open");
        if (open != null && !open.isBlank()) {
            openFile(Path.of(open), true);
        } else {
            offerRecovery();
        }
        String capture = property("expanse.desktop.capture-dir");
        if (capture != null && !capture.isBlank()) {
            scheduleCapture(Path.of(capture));
        }
    }

    private String property(String name) {
        return context == null ? null : context.getEnvironment().getProperty(name);
    }

    private String serverUrl() {
        String url = property(DesktopSettings.SERVER_URL);
        if (url == null) {
            var settings = DesktopSettings.file(new StandardEnvironment());
            url = Files.isRegularFile(settings) ? DesktopSettings.read(settings).serverUrl() : DesktopSettings.DEFAULT_URL;
        }
        return url;
    }

    /** Runs once a server connection is established: loads the parts library into the palette. */
    private void connected() {
        identity = null;
        caller = null;
        if (commentsDialog != null) {
            commentsDialog.close();
            commentsDialog = null;
        }
        collaborationEnabled = context != null && DesktopSettings.effective(context.getEnvironment()).collaboration();
        collaborationProject = null;
        trackCollaboration();
        run(() -> api.search(""), definitions -> {
            schematic.setLibrary(definitions);
            status("Library: " + definitions.size() + " parts");
        });
        health.refresh(this::serverUrl, h -> Platform.runLater(() -> showHealth(h)));
        var client = api;
        Thread.ofVirtual().start(() -> {
            String who;
            net.talaatharb.expanse.dto.ApiModels.CallerView me;
            try {
                me = client.me();
                who = "Signed in as " + me.name() + (me.name().equals(me.id()) ? "" : " (" + me.id() + ")") + " via "
                        + me.authentication() + (me.canWrite() ? "" : ", read-only");
            } catch (RuntimeException olderServerOrOffline) {
                who = null;
                me = null;
            }
            String identity = who;
            var signedIn = me;
            Platform.runLater(() -> {
                this.identity = identity;
                this.caller = signedIn;
            });
        });
    }

    private void showHealth(HealthMonitor.Health result) {
        String mode = context == null ? "not connected" : property(DesktopSettings.MODE) == null ? "local"
                : property(DesktopSettings.MODE);
        healthDot.setFill(switch (result.status()) {
            case UP -> Color.web("#2e9d4c");
            case DEGRADED -> Color.web("#e0a100");
            case UNREACHABLE -> Color.web("#d03a2f");
        });
        healthLabel.setText(mode + " server");
        healthLabel.getTooltip().setText(serverUrl() + (identity == null ? "" : "\n" + identity) + "\nHealth: " + result.detail() + " (checked "
                + java.time.LocalTime.now().withNano(0) + ", every " + HealthMonitor.INTERVAL.toSeconds()
                + " s)\nClick to change the server settings.");
    }

    private void recoverStartup(Exception failure) {
        var settings = new ButtonType("Settings...", ButtonBar.ButtonData.OK_DONE);
        var alert = new Alert(Alert.AlertType.ERROR, "Expanse Design could not connect to its server:\n\n"
                + message(failure) + "\n\nCheck the connection settings, or exit.", settings, ButtonType.CLOSE);
        alert.setHeaderText("No server connection");
        alert.initOwner(stage);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        if (alert.showAndWait().orElse(ButtonType.CLOSE) == settings) {
            openSettings();
        } else {
            Platform.exit();
        }
    }

    /** File > Settings: saves the settings file and optionally reconnects in place. */
    private void openSettings() {
        var environment = context == null ? new StandardEnvironment() : context.getEnvironment();
        Path file = DesktopSettings.file(environment);
        var shown = context != null ? DesktopSettings.effective(environment)
                : Files.isRegularFile(file) ? DesktopSettings.read(file) : new DesktopSettings.Values(null, null, null, null);
        var choice = SettingsDialog.show(stage, shown, file, health);
        if (choice.isEmpty()) {
            if (context == null) {
                Platform.exit();
            }
            return;
        }
        byte[] previous;
        try {
            previous = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            DesktopSettings.write(file, choice.get().values());
        } catch (IOException e) {
            error("Could not save the settings: " + e.getMessage());
            return;
        }
        if (!choice.get().reconnect() && context != null) {
            String mode = property(DesktopSettings.MODE);
            collaborationEnabled = "remote".equals(mode) || choice.get().values().localCollaboration();
            trackCollaboration();
            status("Settings saved to " + file + "; connection changes apply at the next start or reconnect");
            return;
        }
        if (context != null && !confirmDiscard("reconnecting")) {
            return;
        }
        reconnect(file, previous);
    }

    /** Swaps the server connection; on failure restores the previous settings file and connection. */
    private void reconnect(Path file, byte[] previousSettings) {
        Path reopen = currentFile;
        collaboration.track(null, null);
        boolean wasConnected = context != null;
        run(() -> {
            if (wasConnected) {
                disconnect();
            }
            try {
                connect();
                return null;
            } catch (Exception failure) {
                if (previousSettings != null) {
                    Files.write(file, previousSettings);
                } else {
                    Files.deleteIfExists(file);
                }
                if (wasConnected) {
                    try {
                        connect();
                    } catch (Exception again) {
                        failure.addSuppressed(again);
                        context = null;
                    }
                } else {
                    context = null;
                }
                return failure;
            }
        }, failure -> {
            if (failure != null) {
                health.refresh(this::serverUrl, h -> Platform.runLater(() -> showHealth(h)));
                String restored = context == null ? "There is no server connection; open File > Settings to try again."
                        : "The previous settings and connection were restored.";
                error("Could not connect with the new settings: " + message(failure) + "\n\n" + restored);
                if (context == null) {
                    recoverStartup(failure);
                }
                return;
            }
            startupFailure = null;
            current = null;
            publish(new State(null, null, false, null, null));
            connected();
            status("Connected to " + serverUrl());
            if (reopen != null && Files.isRegularFile(reopen)) {
                openFile(reopen, false);
            }
        });
    }
    private static Tab tab(String name, javafx.scene.Node content) {
        var tab = new Tab(name, content);
        tab.setClosable(false);
        Icons.decorate(tab);
        return tab;
    }

    private MenuBar menuBar() {
        var newProject = item("New project...", "Shortcut+N", this::newProject);
        var open = item("Open file...", "Shortcut+O", this::openFileDialog);
        var openServer = item("Open from server...", "Shortcut+Shift+O", this::openFromServerDialog);
        var fromSample = item("New from sample...", null, this::newFromSample);
        var save = item("Save", "Shortcut+S", this::save);
        var saveAs = item("Save as...", "Shortcut+Shift+S", this::saveAs);
        var reload = item("Reload from server", "F5", () -> {
            if (current != null) {
                runState(() -> {
                    session.reload();
                    return state(null);
                });
            }
        });
        var close = item("Close project", null, () -> {
            if (current != null && confirmDiscard("closing the project")) {
                runState(() -> {
                    session.close();
                    return state(null);
                });
            }
        });
        var exit = item("Exit", null, () -> {
            if (confirmDiscard("exiting")) {
                Platform.exit();
            }
        });
        var settings = item("Settings...", "Shortcut+Comma", this::openSettings);
        var importSpice = item("Import SPICE netlist...", null, this::importSpice);
        var exportSpice = item("Export SPICE netlist...", null, this::exportSpice);
        var exportFabrication = item("Export fabrication files...", null, this::exportFabrication);
        var boardFiles = new Menu("Export board as", null,
                item("KiCad board (.kicad_pcb)...", null, () -> exportBoard("kicad", "KiCad board", "*.kicad_pcb")),
                item("DXF drawing (.dxf)...", null, () -> exportBoard("dxf", "DXF drawing", "*.dxf")),
                item("IPC-D-356 netlist (.ipc)...", null, () -> exportBoard("ipc356", "IPC-D-356 netlist", "*.ipc")),
                item("Gerber job file (.gbrjob)...", null, () -> exportBoard("gbrjob", "Gerber job", "*.gbrjob")),
                item("Fabrication zip (.zip)...", null,
                        () -> exportBoard("fabrication-zip", "Zip archive", "*.zip")));
        boardFiles.setId("menu-export-board");
        var importKiCad = item("Import KiCad board layout...", null, this::importKiCad);
        var artwork = item("Print PCB artwork...", "Shortcut+P", () -> {
            if (current != null) {
                pcb.openArtwork();
            }
        });
        var schematicImage = item("Export schematic image...", null, () -> {
            if (current != null) {
                schematic.exportImage();
            }
        });
        var chartImage = item("Export chart image...", null, () -> ImageExport.save(stage, this,
                "Save chart image", current == null ? "chart" : current.name() + "-chart", simulation::chartImage));
        var modelFile = item("Export 3D model...", null, () -> assembly.exportModel());
        var modelRender = item("Export 3D render...", null, () -> {
            if (current != null) {
                tabs.getSelectionModel().select(3);
                // let the 3D view lay out before it is snapshotted
                Platform.runLater(assembly::saveRender);
            }
        });
        var file = new Menu("_File", null, newProject, fromSample, open, openServer, new SeparatorMenuItem(), save, saveAs,
                new SeparatorMenuItem(), importSpice, exportSpice, importKiCad, exportFabrication, boardFiles,
                schematicImage, chartImage, modelFile, modelRender,
                artwork, new SeparatorMenuItem(), reload, close, new SeparatorMenuItem(), settings, new SeparatorMenuItem(), exit);

        var cut = item("Cut", "Shortcut+X", () -> clipboard(TextInputControl::cut, schematic::cut));
        var copy = item("Copy", "Shortcut+C", () -> clipboard(TextInputControl::copy, schematic::copy));
        var paste = item("Paste", "Shortcut+V", () -> clipboard(TextInputControl::paste, schematic::paste));
        var duplicate = item("Duplicate", "Shortcut+D", () -> clipboard(null, schematic::duplicate));
        var selectAll = item("Select all", "Shortcut+A", () -> clipboard(TextInputControl::selectAll,
                schematic::selectAll));
        var edit = new Menu("_Edit", null, undoItem, redoItem, new SeparatorMenuItem(), cut, copy, paste, duplicate,
                new SeparatorMenuItem(), selectAll);

        var rename = item("Rename project...", null, this::renameProject);
        var validate = item("Validate", "F7", () -> {
            tabs.getSelectionModel().select(0);
            schematic.validate();
        });
        var simulate = item("Run simulation", "F9", () -> {
            tabs.getSelectionModel().select(1);
            simulation.run();
        });
        var runLive = item("Run live simulation", "F10", () -> {
            tabs.getSelectionModel().select(0);
            schematic.toggleLive();
        });
        var sync = item("Sync board from schematic", null, () -> apply(List.of(new SyncBoardOp())));
        var parts = item("Part editor...", "Shortcut+E", () -> {
            tabs.getSelectionModel().select(0);
            schematic.openPartEditor(null);
        });
        var share = item("Share project...", null, this::shareProject);
        share.setId("menu-share");
        var commentsItem = item("Comments...", "Shortcut+Shift+M", () -> openComments(selected));
        commentsItem.setId("menu-comments");
        commentsItem.setGraphic(Icons.icon("mdi2c-comment-text-outline"));
        var activity = item("Project activity...", null, () -> {
            if (current != null && collaborationEnabled) {
                ActivityDialog.open(stage, this);
            }
        });
        activity.setId("menu-activity");
        activity.setGraphic(Icons.icon("mdi2h-history"));
        var design = new Menu("_Design", null, rename, validate, simulate, runLive, sync, new SeparatorMenuItem(), parts,
                new SeparatorMenuItem(), commentsItem, activity, share);
        design.setOnShowing(e -> {
            share.setDisable(current == null || caller == null || !caller.projectSharing());
            commentsItem.setDisable(current == null || !collaborationEnabled);
            activity.setDisable(current == null || !collaborationEnabled);
        });

        var about = item("About and MCP setup", null, this::about);
        return new MenuBar(file, edit, design, new Menu("_Help", null, about));
    }

    /**
     * Edit-menu clipboard commands act on a focused text field (so its own shortcuts keep working) and otherwise on
     * the schematic selection.
     */
    private void clipboard(Consumer<TextInputControl> text, Runnable schematicAction) {
        if (stage.getScene().getFocusOwner() instanceof TextInputControl field) {
            if (text != null) {
                text.accept(field);
            }
            return;
        }
        if (current == null) {
            return;
        }
        if (tabs.getSelectionModel().getSelectedIndex() != 0) {
            status("Copy and paste work on the schematic tab");
            return;
        }
        schematicAction.run();
    }

    /** True when no server request is queued or running; UI tests wait for this before asserting. */
    boolean idle() {
        return pending == 0;
    }

    SchematicPane schematicView() {
        return schematic;
    }

    private static MenuItem item(String text, String accelerator, Runnable action) {
        var item = new MenuItem(text);
        if (accelerator != null) {
            item.setAccelerator(KeyCombination.keyCombination(accelerator));
        }
        item.setOnAction(e -> action.run());
        return item;
    }

    // ---- Workbench ----

    @Override
    public WorkbenchApi api() {
        return api;
    }

    @Override
    public Snapshot project() {
        return current;
    }

    @Override
    public void apply(List<Operation> operations) {
        if (current == null || operations.isEmpty()) {
            return;
        }
        List<Operation> copy = List.copyOf(operations);
        run(() -> {
            ChangeResult result = session.apply(copy);
            return state(result.diagnostics());
        }, this::publish, failure -> {
            if (failure instanceof ConnectorException e && "REVISION_CONFLICT".equals(e.error().code())) {
                run(() -> state(null), this::publish);
                error("The project changed on the server (another client or an AI agent edited it). "
                        + "The latest revision has been loaded; please repeat the edit.");
            } else {
                error(message(failure));
            }
        });
    }

    @Override
    public <T> void run(Callable<T> call, Consumer<T> onSuccess) {
        run(call, onSuccess, failure -> error(message(failure)));
    }

    private <T> void run(Callable<T> call, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return call.call();
            }
        };
        if (pending++ == 0 && stage.getScene() != null) {
            focusBeforeBusy = stage.getScene().getFocusOwner();
        }
        tabs.setDisable(true);
        busy.setVisible(true);
        task.setOnSucceeded(e -> {
            finished();
            onSuccess.accept(task.getValue());
        });
        task.setOnFailed(e -> {
            finished();
            onFailure.accept(task.getException());
        });
        worker.submit(task);
    }

    private void finished() {
        pending--;
        tabs.setDisable(pending > 0);
        busy.setVisible(pending > 0);
        // Disabling the tabs moves focus away; give it back so canvas shortcuts keep working after an edit.
        javafx.scene.Node focus = focusBeforeBusy;
        if (pending == 0 && focus != null) {
            focusBeforeBusy = null;
            if (focus.getScene() == stage.getScene() && !focus.isDisabled() && focus.isVisible()) {
                focus.requestFocus();
            }
        }
    }

    private void runState(Callable<State> call) {
        run(call, this::publish);
    }

    @Override
    public void select(UUID componentId) {
        selected = componentId;
        schematic.selectionChanged();
        pcb.selectionChanged();
    }

    @Override
    public UUID selected() {
        return selected;
    }

    @Override
    public void status(String message) {
        status.setText(message);
    }

    @Override
    public void error(String message) {
        var alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
        alert.setHeaderText("The operation did not complete");
        alert.initOwner(stage);
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        alert.showAndWait();
    }

    static String message(Throwable failure) {
        if (failure instanceof ConnectorException e && e.error() != null) {
            return e.error().message() + " (" + e.error().code() + ")";
        }
        return failure.getMessage() == null ? failure.toString() : failure.getMessage();
    }

    // ---- Project lifecycle ----

    private void startAutosave() {
        long seconds = Autosave.DEFAULT_INTERVAL.toSeconds();
        String configured = property(Autosave.INTERVAL_PROPERTY);
        if (configured != null && !configured.isBlank()) {
            try {
                seconds = Long.parseLong(configured.strip());
            } catch (NumberFormatException e) {
                status("Ignoring " + Autosave.INTERVAL_PROPERTY + "=" + configured + " (not a number of seconds)");
            }
        }
        if (seconds <= 0) {
            return;
        }
        var timeline = new javafx.animation.Timeline(new javafx.animation.KeyFrame(Duration.seconds(seconds),
                e -> autosaveTick()));
        timeline.setCycleCount(javafx.animation.Animation.INDEFINITE);
        timeline.play();
    }

    /** Queues a recovery copy behind any pending requests; quiet unless it fails. */
    private void autosaveTick() {
        ProjectSession target = session;
        if (target == null || current == null || !dirty) {
            return;
        }
        worker.submit(() -> {
            try {
                target.autosave();
            } catch (Exception e) {
                Platform.runLater(() -> status("Autosave failed: " + message(e)));
            }
        });
    }

    /** The user chose to close without saving: the recovery copy is no longer wanted. */
    private void abandonAutosave() {
        ProjectSession target = session;
        if (target == null || current == null) {
            return;
        }
        UUID id = current.id();
        try {
            worker.submit(() -> {
                target.discardAutosave(id);
                return null;
            }).get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            // leaving the copy behind only means a recovery prompt on the next start
        }
    }

    /** Offers to reopen projects whose unsaved changes were interrupted by a crash or a killed process. */
    private void offerRecovery() {
        run(session::pendingAutosaves, entries -> {
            if (entries.isEmpty()) {
                return;
            }
            var list = new ListView<Autosave.Entry>();
            list.setId("recovery-list");
            list.getItems().setAll(entries);
            list.getSelectionModel().selectFirst();
            list.setPrefSize(560, Math.min(240, 40 + entries.size() * 26));
            list.setCellFactory(view -> new ListCell<>() {
                @Override
                protected void updateItem(Autosave.Entry item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : item.name() + "  (revision " + item.revision() + ", "
                            + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                            .format(item.savedAt().atZone(java.time.ZoneId.systemDefault())) + ", "
                            + (item.originalFile() == null ? "never saved to a file" : item.originalFile()) + ")");
                }
            });
            var recover = new ButtonType("Recover", ButtonBar.ButtonData.OK_DONE);
            var discard = new ButtonType("Discard all", ButtonBar.ButtonData.OTHER);
            var later = new ButtonType("Later", ButtonBar.ButtonData.CANCEL_CLOSE);
            var dialog = new Dialog<ButtonType>();
            dialog.setTitle("Recover unsaved work");
            dialog.setHeaderText("Expanse Design closed before these projects were saved to a file");
            dialog.initOwner(stage);
            var hint = new Label("Recovering reopens the newest copy (the server revision or the autosave) and "
                    + "re-attaches its file; save to keep it.");
            hint.setWrapText(true);
            hint.setMaxWidth(560);
            dialog.getDialogPane().setContent(new VBox(8, hint, list));
            dialog.getDialogPane().getButtonTypes().setAll(recover, discard, later);
            dialog.getDialogPane().lookupButton(recover).disableProperty()
                    .bind(list.getSelectionModel().selectedItemProperty().isNull());
            var choice = dialog.showAndWait().orElse(later);
            if (choice == recover) {
                Autosave.Entry entry = list.getSelectionModel().getSelectedItem();
                run(() -> {
                    session.recover(entry);
                    return state(null);
                }, state -> {
                    publish(state);
                    status("Recovered \"" + entry.name() + "\" at revision " + state.snapshot().revision()
                            + "; save to keep it");
                });
            } else if (choice == discard) {
                run(() -> {
                    for (var entry : entries) {
                        session.discardAutosave(entry.projectId());
                    }
                    return entries.size();
                }, count -> status("Discarded " + count + " recovery cop" + (count == 1 ? "y" : "ies")));
            }
        });
    }

    /** Must run on the worker thread. */
    private State state(List<Diagnostic> diagnostics) {
        HistoryView history = null;
        try {
            history = session.history();
        } catch (RuntimeException e) {
            // Undo stays disabled when the server cannot report history (for example an older server).
        }
        return new State(session.snapshot(), session.file(), session.dirty(), diagnostics, history);
    }

    /** Undo or redo the latest edit of the open project, whoever made it (this app, another client or MCP). */
    private void step(boolean undo) {
        if (current == null || undoItem.isDisable() && undo || redoItem.isDisable() && !undo) {
            return;
        }
        run(() -> {
            ChangeResult result = undo ? session.undo() : session.redo();
            return java.util.Map.entry(result.changes().getFirst(), state(result.diagnostics()));
        }, done -> {
            publish(done.getValue());
            status(done.getKey());
        }, failure -> {
            run(() -> state(null), this::publish);
            if (!(failure instanceof ConnectorException e && "REVISION_CONFLICT".equals(e.error().code()))) {
                error(message(failure));
            } else {
                status("The project changed on the server; the latest revision has been loaded");
            }
        });
    }

    private void updateHistory(HistoryView history) {
        undoItem.setDisable(history == null || !history.canUndo());
        redoItem.setDisable(history == null || !history.canRedo());
        undoItem.setText(history != null && history.canUndo() ? "Undo (restore revision " + history.undoRevision()
                + ")" : "Undo");
        redoItem.setText(history != null && history.canRedo() ? "Redo (restore revision " + history.redoRevision()
                + ")" : "Redo");
    }

    private void publish(State state) {
        boolean newProject = state.snapshot() == null || current == null || !current.id().equals(state.snapshot().id());
        current = state.snapshot();
        currentFile = state.file();
        updateHistory(state.history());
        dirty = state.dirty();
        if (newProject) {
            selected = null;
        } else if (selected != null && current.components().stream().noneMatch(c -> c.id().equals(selected))) {
            selected = null;
        }
        schematic.show(current, state.diagnostics());
        simulation.show(current);
        pcb.show(current);
        assembly.show(current);
        trackCollaboration();
        updateTitle();
    }

    // ---- Collaboration: presence, comments, activity ----

    /** Follows the open project with heartbeats and comment polls, or switches everything off. */
    private void trackCollaboration() {
        if (collaboration == null) {
            return;
        }
        UUID project = collaborationEnabled && current != null ? current.id() : null;
        collaboration.track(project == null ? null : api, project);
        if (Objects.equals(project, collaborationProject)) {
            return;
        }
        collaborationProject = project;
        comments = List.of();
        serverRevision = -1;
        presenceLabel.setVisible(false);
        presenceLabel.setManaged(false);
        schematic.setComments(Map.of(), project == null ? null : this::openComments);
        if (commentsDialog != null) {
            if (project == null) {
                commentsDialog.close();
            } else {
                commentsDialog.show(comments);
            }
        }
    }

    private void collaborationUpdate(Collaboration.Update update) {
        if (current == null || !update.projectId().equals(collaborationProject)) {
            return;
        }
        if (update.comments() != null) {
            comments = update.comments();
            var counts = new HashMap<UUID, Integer>();
            for (var c : comments) {
                if (c.parentId() == null && c.componentId() != null && !c.resolved()) {
                    counts.merge(c.componentId(), 1, Integer::sum);
                }
            }
            schematic.setComments(counts, this::openComments);
            if (commentsDialog != null && commentsDialog.isShowing()) {
                commentsDialog.show(comments);
            }
        }
        if (update.presence() != null) {
            showPresence(update.presence());
            serverRevision = update.presence().revision();
            if (serverRevision > current.revision()) {
                // Every local edit is already on the server, so reloading loses nothing; it only waits for an
                // in-progress gesture (wire, drag) or request to finish and is retried on the next poll.
                if (pending == 0 && !schematic.interacting()) {
                    autoRefresh(serverRevision);
                } else if (serverRevision != notifiedRevision) {
                    notifiedRevision = serverRevision;
                    status("\"" + current.name() + "\" changed on the server (revision " + serverRevision
                            + "); it reloads when you finish, or press F5");
                }
            }
            updateTitle();
        }
    }

    /** Loads a newer server revision made by another window, user or MCP agent. */
    private void autoRefresh(long revision) {
        UUID id = current.id();
        run(() -> {
            session.reload();
            return state(null);
        }, state -> {
            if (current != null && id.equals(current.id())) {
                publish(state);
                status("Reloaded revision " + state.snapshot().revision() + " from the server (changed elsewhere)");
            }
        }, failure -> status("Automatic reload of revision " + revision + " failed: " + message(failure)));
    }

    private void showPresence(net.talaatharb.expanse.dto.ApiModels.PresenceView presence) {
        String self = caller == null ? null : caller.id();
        var others = presence.users().stream().filter(u -> !u.principalId().equals(self)).toList();
        presenceLabel.setText(others.isEmpty() ? "only you" : others.getFirst().name()
                + (others.size() > 1 ? " +" + (others.size() - 1) : ""));
        var lines = new StringBuilder("Has this project open:");
        for (var user : presence.users()) {
            lines.append("\n").append(user.name()).append(user.principalId().equals(self) ? " (you)" : "")
                    .append(user.clients() > 1 ? " — " + user.clients() + " windows/agents" : "")
                    .append(", since ").append(CommentsDialog.time(user.since()));
        }
        lines.append("\nUpdated every ").append(Collaboration.INTERVAL.toSeconds()).append(" s");
        presenceLabel.getTooltip().setText(lines.toString());
        presenceLabel.setVisible(true);
        presenceLabel.setManaged(true);
    }

    /** Opens the comments window, focused on a component's threads ({@code null}: all threads). */
    private void openComments(UUID componentId) {
        if (current == null || !collaborationEnabled) {
            return;
        }
        if (commentsDialog == null) {
            commentsDialog = new CommentsDialog(stage, this, caller == null ? null : caller.id(),
                    collaboration::refresh);
        }
        commentsDialog.show(comments);
        commentsDialog.open(componentId);
        collaboration.refresh();
    }

    private void updateTitle() {
        String name = current == null ? "No project" : current.name();
        stage.setTitle((dirty ? "*" : "") + name + " - Expanse Design");
        projectLabel.setText(current == null ? "" : "revision " + current.revision()
                + (serverRevision > current.revision() ? " (server has " + serverRevision + ", F5 to reload)" : "")
                + " \u2022 " + (currentFile == null ? "not saved to a file" : currentFile.toString()));
    }

    /** Returns true when it is fine to drop the current project's unsaved file state. */
    private boolean confirmDiscard(String action) {
        if (current == null || !dirty) {
            return true;
        }
        var saveButton = new ButtonType("Save", ButtonBar.ButtonData.YES);
        var discard = new ButtonType("Don't save", ButtonBar.ButtonData.NO);
        var alert = new Alert(Alert.AlertType.CONFIRMATION, "\"" + current.name() + "\" has changes that are not "
                + "saved to a file. The server keeps every revision, but the project file will be out of date.",
                saveButton, discard, ButtonType.CANCEL);
        alert.setHeaderText("Save changes before " + action + "?");
        alert.initOwner(stage);
        var choice = alert.showAndWait().orElse(ButtonType.CANCEL);
        if (choice == discard) {
            return true;
        }
        if (choice != saveButton) {
            return false;
        }
        Path target = currentFile != null ? currentFile : chooseSaveFile();
        if (target == null) {
            return false;
        }
        try {
            // saving synchronously keeps the close/exit flow simple; the worker is idle while a modal dialog is up
            worker.submit(() -> {
                session.saveAs(target);
                return null;
            }).get();
            dirty = false;
            return true;
        } catch (Exception e) {
            error("Could not save: " + message(e.getCause() == null ? e : e.getCause()));
            return false;
        }
    }

    private void newProject() {
        if (!confirmDiscard("creating a new project")) {
            return;
        }
        var dialog = new TextInputDialog("Untitled circuit");
        dialog.setHeaderText("Name of the new project");
        dialog.initOwner(stage);
        dialog.showAndWait().map(String::strip).filter(n -> !n.isEmpty()).ifPresent(name -> runState(() -> {
            session.create(name);
            return state(null);
        }));
    }

    private void newFromSample() {
        if (!confirmDiscard("opening a sample")) {
            return;
        }
        run(api::samples, samples -> {
            if (samples.isEmpty()) {
                status("The server has no sample projects");
                return;
            }
            var names = samples.stream().map(SampleView::name).toList();
            var dialog = new ChoiceDialog<>(names.getFirst(), names);
            dialog.setTitle("New from sample");
            dialog.setHeaderText("Create a new project from a built-in sample circuit");
            dialog.setContentText("Sample");
            dialog.initOwner(stage);
            var description = new Label(samples.getFirst().description());
            description.setWrapText(true);
            description.setMaxWidth(420);
            dialog.selectedItemProperty().addListener((o, old, now) -> samples.stream()
                    .filter(v -> v.name().equals(now)).findFirst().ifPresent(v -> description.setText(v.description())));
            dialog.getDialogPane().setExpandableContent(null);
            var content = new VBox(8, dialog.getDialogPane().getContent(), description);
            dialog.getDialogPane().setContent(content);
            dialog.showAndWait().flatMap(name -> samples.stream().filter(v -> v.name().equals(name)).findFirst())
                    .ifPresent(sample -> runState(() -> {
                        var created = api.createFromSample(sample.id());
                        session.openFromServer(created.id());
                        return state(null);
                    }));
        });
    }

    private FileChooser projectChooser() {
        var chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Expanse project (*.json)", "*.json"));
        if (currentFile != null && currentFile.getParent() != null) {
            chooser.setInitialDirectory(currentFile.getParent().toFile());
        }
        return chooser;
    }

    private void openFileDialog() {
        if (!confirmDiscard("opening another project")) {
            return;
        }
        File file = fileDialog != null ? fileDialog.choose(false) : projectChooser().showOpenDialog(stage);
        if (file != null) {
            openFile(file.toPath(), false);
        }
    }

    private void openFile(Path path, boolean unattended) {
        run(() -> session.inspect(path), plan -> {
            if (plan.existing().isEmpty()) {
                openPlan(plan, ProjectSession.OpenChoice.REPLACE);
                return;
            }
            if (unattended) {
                openPlan(plan, ProjectSession.OpenChoice.REPLACE);
                return;
            }
            Snapshot existing = plan.existing().get();
            var replace = new ButtonType("Use the file", ButtonBar.ButtonData.YES);
            var copy = new ButtonType("Open as a copy", ButtonBar.ButtonData.OTHER);
            var server = new ButtonType("Use the server version", ButtonBar.ButtonData.NO);
            var alert = new Alert(Alert.AlertType.CONFIRMATION, "The server already has \"" + existing.name()
                    + "\" at revision " + existing.revision() + "; the file was saved at revision "
                    + plan.info().revision() + ".\n\n\u2022 Use the file: the server project is replaced by the file "
                    + "(as a new revision).\n\u2022 Open as a copy: the file is imported as a separate project.\n"
                    + "\u2022 Use the server version: the file is ignored until you save over it.",
                    replace, copy, server, ButtonType.CANCEL);
            alert.setHeaderText("This project is already on the server");
            alert.initOwner(stage);
            alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
            alert.showAndWait().ifPresent(choice -> {
                if (choice == replace) {
                    openPlan(plan, ProjectSession.OpenChoice.REPLACE);
                } else if (choice == copy) {
                    openPlan(plan, ProjectSession.OpenChoice.COPY);
                } else if (choice == server) {
                    openPlan(plan, ProjectSession.OpenChoice.EXISTING);
                }
            });
        });
    }

    private void openPlan(ProjectSession.OpenPlan plan, ProjectSession.OpenChoice choice) {
        run(() -> {
            session.open(plan, choice);
            return state(null);
        }, state -> {
            publish(state);
            status("Opened " + plan.file().getFileName() + (choice == ProjectSession.OpenChoice.COPY ? " as a copy" : ""));
        });
    }

    private void openFromServerDialog() {
        if (!confirmDiscard("opening another project")) {
            return;
        }
        var list = new ListView<Summary>();
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Summary item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name() + "   (revision " + item.revision() + ", "
                        + item.components() + " parts, " + item.nets() + " nets)");
            }
        });
        list.setPrefSize(520, 360);
        int[] offset = {0};
        var previous = new Button("Previous");
        var next = new Button("Next");
        var delete = new Button("Delete...");
        Runnable load = () -> run(() -> api.projects(offset[0], PAGE), items -> {
            list.getItems().setAll(items);
            previous.setDisable(offset[0] == 0);
            next.setDisable(items.size() < PAGE);
        });
        previous.setOnAction(e -> {
            offset[0] = Math.max(0, offset[0] - PAGE);
            load.run();
        });
        next.setOnAction(e -> {
            offset[0] += PAGE;
            load.run();
        });
        delete.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        delete.setOnAction(e -> {
            Summary item = list.getSelectionModel().getSelectedItem();
            var confirm = new Alert(Alert.AlertType.CONFIRMATION, "Delete \"" + item.name()
                    + "\" from the server? Files you saved are not affected.", ButtonType.YES, ButtonType.NO);
            confirm.initOwner(stage);
            if (confirm.showAndWait().orElse(ButtonType.NO) == ButtonType.YES) {
                run(() -> {
                    api.delete(item.id(), item.revision());
                    if (current != null && current.id().equals(item.id())) {
                        session.close();
                    }
                    return state(null);
                }, state -> {
                    publish(state);
                    load.run();
                });
            }
        });
        var dialog = new Dialog<Summary>();
        dialog.setTitle("Open from server");
        dialog.initOwner(stage);
        dialog.getDialogPane().setContent(new VBox(6, list, new HBox(6, previous, next, delete)));
        var openButton = new ButtonType("Open", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(openButton, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(openButton).disableProperty()
                .bind(list.getSelectionModel().selectedItemProperty().isNull());
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && list.getSelectionModel().getSelectedItem() != null) {
                dialog.setResult(list.getSelectionModel().getSelectedItem());
                dialog.close();
            }
        });
        dialog.setResultConverter(b -> b == openButton ? list.getSelectionModel().getSelectedItem() : null);
        load.run();
        dialog.showAndWait().ifPresent(summary -> runState(() -> {
            session.openFromServer(summary.id());
            return state(null);
        }));
    }

    private void save() {
        if (current == null) {
            return;
        }
        if (currentFile == null) {
            saveAs();
            return;
        }
        run(() -> {
            session.save();
            return state(null);
        }, state -> {
            publish(state);
            status("Saved " + state.file());
        });
    }

    private Path chooseSaveFile() {
        var chooser = projectChooser();
        chooser.setInitialFileName((currentFile != null ? currentFile.getFileName().toString()
                : current.name().replaceAll("[^A-Za-z0-9._ -]", "_") + ".json"));
        File file = fileDialog != null ? fileDialog.choose(true) : chooser.showSaveDialog(stage);
        if (file == null) {
            return null;
        }
        Path path = file.toPath();
        return path.getFileName().toString().contains(".") ? path : path.resolveSibling(path.getFileName() + ".json");
    }

    private void saveAs() {
        if (current == null) {
            return;
        }
        Path target = chooseSaveFile();
        if (target != null) {
            run(() -> {
                session.saveAs(target);
                return state(null);
            }, state -> {
                publish(state);
                status("Saved " + state.file() + " (the previous file, if any, is kept as .bak)");
            });
        }
    }

    private static final String[] SPICE_EXTENSIONS = {"*.cir", "*.sp", "*.spice", "*.net", "*.ckt"};

    private void importSpice() {
        if (!confirmDiscard("importing a netlist")) {
            return;
        }
        var chooser = new FileChooser();
        chooser.setTitle("Import SPICE netlist");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("SPICE netlist", SPICE_EXTENSIONS),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File file = fileDialog != null ? fileDialog.choose(false) : chooser.showOpenDialog(stage);
        if (file == null) {
            return;
        }
        Path path = file.toPath();
        String name = path.getFileName().toString().replaceFirst("\\.[^.]*$", "");
        run(() -> {
            String text = java.nio.file.Files.readString(path);
            var result = api.importSpice(new SpiceImport(null, text));
            session.openFromServer(result.snapshot().id());
            return java.util.Map.entry(state(null), result.warnings());
        }, imported -> {
            publish(imported.getKey());
            var warnings = imported.getValue();
            status("Imported " + name + " (" + imported.getKey().snapshot().components().size() + " parts"
                    + (warnings.isEmpty() ? ")" : ", " + warnings.size() + " warning(s))"));
            if (!warnings.isEmpty()) {
                var alert = new Alert(Alert.AlertType.WARNING, String.join("\n", warnings));
                alert.setHeaderText("Some netlist lines were not imported exactly");
                alert.initOwner(stage);
                alert.show();
            }
        });
    }

    private void exportSpice() {
        if (current == null) {
            return;
        }
        var chooser = new FileChooser();
        chooser.setTitle("Export SPICE netlist");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SPICE netlist", SPICE_EXTENSIONS));
        chooser.setInitialFileName(fileBase() + ".cir");
        File file = fileDialog != null ? fileDialog.choose(true) : chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        UUID id = current.id();
        run(() -> {
            var spice = api.exportSpice(id);
            java.nio.file.Files.writeString(file.toPath(), spice.netlist());
            return spice.warnings();
        }, warnings -> status("Exported " + file.getName() + (warnings.isEmpty() ? ""
                : " (" + warnings.size() + " part(s) approximated or left out: " + String.join(" ", warnings) + ")")));
    }

    private void exportFabrication() {
        if (current == null) {
            return;
        }
        var chooser = new javafx.stage.DirectoryChooser();
        chooser.setTitle("Export fabrication files to folder");
        File directory = fileDialog != null ? fileDialog.choose(true) : chooser.showDialog(stage);
        if (directory == null) {
            return;
        }
        UUID id = current.id();
        run(() -> {
            var fabrication = api.fabrication(id);
            java.nio.file.Files.createDirectories(directory.toPath());
            for (var f : fabrication.files()) {
                java.nio.file.Files.writeString(directory.toPath().resolve(f.name()), f.content());
            }
            return fabrication;
        }, fabrication -> {
            long errors = fabrication.findings().stream().filter(f -> f.severity().equals("ERROR")).count();
            status("Wrote " + fabrication.files().size() + " fabrication files to " + directory
                    + (errors == 0 ? "" : " \u2014 the board still has " + errors + " DRC error(s)"));
        });
    }

    /** Saves the board in a standard format; binary exports (the zip) arrive base64 encoded. */
    private void exportBoard(String format, String description, String extension) {
        if (current == null) {
            return;
        }
        var chooser = new FileChooser();
        chooser.setTitle("Export " + description);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(description, extension));
        String suffix = extension.substring(1);
        chooser.setInitialFileName(fileBase() + (format.equals("fabrication-zip") ? "-fabrication"
                : format.equals("ipc356") ? "-netlist" : "") + suffix);
        File file = fileDialog != null ? fileDialog.choose(true) : chooser.showSaveDialog(stage);
        if (file == null) {
            return;
        }
        Path path = file.getName().contains(".") ? file.toPath() : file.toPath().resolveSibling(file.getName() + suffix);
        UUID id = current.id();
        run(() -> {
            var export = api.exportBoard(id, format);
            byte[] bytes = export.base64() ? java.util.Base64.getDecoder().decode(export.content())
                    : export.content().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.write(path, bytes);
            return bytes.length;
        }, size -> status("Exported " + path.getFileName() + " (" + size + " bytes)"));
    }

    /** Applies a KiCad layout to the open project: footprints by reference, copper by net name. Undo reverts it. */
    private void importKiCad() {
        if (current == null) {
            return;
        }
        var chooser = new FileChooser();
        chooser.setTitle("Import KiCad board layout");
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("KiCad board", "*.kicad_pcb"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File file = fileDialog != null ? fileDialog.choose(false) : chooser.showOpenDialog(stage);
        if (file == null) {
            return;
        }
        run(() -> {
            String text = java.nio.file.Files.readString(file.toPath());
            var result = session.importKiCad(text);
            return java.util.Map.entry(result, state(result.result().diagnostics()));
        }, imported -> {
            publish(imported.getValue());
            var result = imported.getKey();
            status(result.result().changes().getFirst() + (result.warnings().isEmpty() ? ""
                    : " (" + result.warnings().size() + " warning(s))"));
            if (!result.warnings().isEmpty()) {
                var alert = new Alert(Alert.AlertType.WARNING, String.join("\n", result.warnings()));
                alert.setHeaderText("Some KiCad items were not imported");
                alert.initOwner(stage);
                alert.show();
            }
        }, failure -> {
            run(() -> state(null), this::publish);
            error(message(failure));
        });
    }

    private String fileBase() {
        return currentFile != null ? currentFile.getFileName().toString().replaceFirst("\\.[^.]*$", "")
                : current.name().replaceAll("[^A-Za-z0-9._ -]", "_");
    }

    private void shareProject() {
        if (current == null || caller == null || !caller.projectSharing()) {
            return;
        }
        ShareDialog.open(stage, this, caller);
    }

    private void renameProject() {
        if (current == null) {
            return;
        }
        var dialog = new TextInputDialog(current.name());
        dialog.setHeaderText("New project name");
        dialog.initOwner(stage);
        dialog.showAndWait().map(String::strip).filter(n -> !n.isEmpty() && !n.equals(current.name()))
                .ifPresent(name -> apply(List.of(new RenameProjectOp(name))));
    }

    private void about() {
        var environment = context == null ? new StandardEnvironment() : context.getEnvironment();
        String server = serverUrl();
        var text = new TextArea("""
                Expanse Design %s

                Server: %s
                Each edit is stored as a revision on the server; File > Save writes a portable JSON document.

                AI control (MCP): run the MCP bridge over stdio from your agent's MCP configuration:

                  command: java -jar expanse-mcp-<version>.jar
                  env:     EXPANSE_SERVER_URL=%s
                           EXPANSE_API_TOKEN=<owner token to edit, reader token for read-only>

                Without EXPANSE_API_TOKEN the desktop generates a local token in %s.
                For a server in OAuth2 mode, give the bridge a service account instead of a token:
                EXPANSE_AUTH_MODE=client-credentials, EXPANSE_AUTH_ISSUER_URI, EXPANSE_AUTH_CLIENT_ID and
                EXPANSE_AUTH_CLIENT_SECRET.

                Options: --expanse.mcp.allow-mutations=true|false, --expanse.mcp.allow-destructive=true|false.
                Agents and this window edit the same project; if both edit at once, the later edit is rejected
                with a revision conflict and the window reloads the latest revision (File > Reload, F5).
                """.formatted(getClass().getPackage().getImplementationVersion() == null ? "(development)"
                : getClass().getPackage().getImplementationVersion(), server, server,
                LocalServer.dataDirectory(environment).resolve(LocalServer.TOKEN_FILE)));
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefSize(640, 320);
        var alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setHeaderText("About Expanse Design");
        alert.getDialogPane().setContent(text);
        alert.initOwner(stage);
        alert.showAndWait();
    }

    // ---- Visual verification: -Dexpanse.desktop.capture-dir=<dir> saves a PNG of each tab, then exits.
    // Optional -Dexpanse.desktop.capture-simulation="logic;3m;SW1 1.2m closed" presets the simulation run. ----

    private void scheduleCapture(Path directory) {
        var delay = new PauseTransition(Duration.seconds(4));
        delay.setOnFinished(e -> captureTab(directory, 0));
        delay.play();
    }

    private void captureTab(Path directory, int index) {
        if (pending > 0) {
            var wait = new PauseTransition(Duration.millis(500));
            wait.setOnFinished(e -> captureTab(directory, index));
            wait.play();
            return;
        }
        if (index >= tabs.getTabs().size()) {
            Platform.exit();
            return;
        }
        tabs.getSelectionModel().select(index);
        if (index == 1 && current != null) {
            String preset = property("expanse.desktop.capture-simulation");
            if (preset != null) {
                simulation.configure(preset);
            }
            simulation.run();
        }
        var settle = new PauseTransition(Duration.seconds(2));
        settle.setOnFinished(e -> {
            if (pending > 0) {
                captureTab(directory, index);
                return;
            }
            try {
                Files.createDirectories(directory);
                WritableImage image = root.snapshot(null, null);
                ImageExport.writePng(image, directory.resolve((index + 1) + "-" + tabs.getTabs().get(index).getText().toLowerCase()
                        + ".png"));
            } catch (IOException ex) {
                System.err.println("Capture failed: " + ex.getMessage());
            }
            captureTab(directory, index + 1);
        });
        settle.play();
    }

    @Override
    public void stop() {
        if (schematic != null) {
            schematic.closeLive();
        }
        if (collaboration != null) {
            collaboration.close();
        }
        worker.shutdownNow();
        health.close();
        disconnect();
    }
}
