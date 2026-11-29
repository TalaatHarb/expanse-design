package net.talaatharb.expanse.desktop;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.print.PageLayout;
import javafx.print.PageOrientation;
import javafx.print.Printer;
import javafx.print.PrinterJob;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Polyline;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.transform.Scale;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import net.talaatharb.expanse.dto.ApiModels.ArtworkRequest;
import net.talaatharb.expanse.dto.ApiModels.ArtworkShapeView;
import net.talaatharb.expanse.dto.ApiModels.ArtworkView;
import net.talaatharb.expanse.dto.ApiModels.PointView;

/**
 * Prints board layers at 1:1 for home etching (toner transfer, positive or negative photoresist) and saves the same
 * artwork as SVG or as a PNG carrying its DPI. The top side is mirrored by default because the printed face is laid
 * against the copper.
 */
final class ArtworkDialog {
    static final double POINTS_PER_MM = 72 / 25.4;
    static final int MAX_PNG_PX = 8192;
    static final Map<String, String> LAYER_NAMES = new LinkedHashMap<>();
    static {
        LAYER_NAMES.put("top-copper", "Top copper");
        LAYER_NAMES.put("bottom-copper", "Bottom copper");
        LAYER_NAMES.put("top-silk", "Top silkscreen");
        LAYER_NAMES.put("bottom-silk", "Bottom silkscreen");
        LAYER_NAMES.put("outline", "Board outline");
    }

    /** layers, mirror, negative. */
    private record Preset(String name, List<String> layers, boolean mirror, boolean negative) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final List<Preset> PRESETS = List.of(
            new Preset("Toner transfer / positive resist \u2014 top (mirrored)", List.of("top-copper", "outline"),
                    true, false),
            new Preset("Toner transfer / positive resist \u2014 bottom", List.of("bottom-copper", "outline"), false,
                    false),
            new Preset("Negative resist \u2014 top (mirrored)", List.of("top-copper", "outline"), true, true),
            new Preset("Negative resist \u2014 bottom", List.of("bottom-copper", "outline"), false, true),
            new Preset("Silkscreen transfer \u2014 top (mirrored)", List.of("top-silk", "outline"), true, false),
            new Preset("Board view (unmirrored, all layers)", List.of("top-copper", "bottom-copper", "top-silk",
                    "outline"), false, false));

    private final Workbench workbench;
    private final Stage stage = new Stage();
    private final Map<String, CheckBox> layers = new LinkedHashMap<>();
    private final CheckBox mirror = new CheckBox("Mirror (left-right)");
    private final CheckBox negative = new CheckBox("Negative (invert)");
    private final CheckBox drillHoles = new CheckBox("Drill centre marks");
    private final Spinner<Double> margin = new Spinner<>(0.0, 50.0, 5.0, 1.0);
    private final ComboBox<Integer> dpi = new ComboBox<>();
    private final StackPane preview = new StackPane();
    private final Label info = new Label();
    private final UUID projectId;
    private ArtworkView artwork;
    private boolean applyingPreset;
    private long generation;

    private ArtworkDialog(Window owner, Workbench workbench) {
        this.workbench = workbench;
        this.projectId = workbench.project().id();
        stage.initOwner(owner);
        stage.setTitle("PCB artwork \u2014 " + workbench.project().name());

        var preset = new ComboBox<Preset>();
        preset.setId("artwork-preset");
        preset.getItems().setAll(PRESETS);
        preset.setMaxWidth(Double.MAX_VALUE);
        preset.valueProperty().addListener((o, old, now) -> apply(now));
        var options = new VBox(6, new Label("Preset"), preset, new Separator(), new Label("Layers"));
        LAYER_NAMES.forEach((id, name) -> {
            var box = new CheckBox(name);
            box.setId("artwork-" + id);
            box.selectedProperty().addListener(o -> refresh());
            layers.put(id, box);
            options.getChildren().add(box);
        });
        mirror.setId("artwork-mirror");
        negative.setId("artwork-negative");
        drillHoles.setId("artwork-drill");
        drillHoles.setSelected(true);
        margin.setId("artwork-margin");
        margin.setEditable(true);
        margin.setPrefWidth(90);
        for (var box : List.of(mirror, negative, drillHoles)) {
            box.selectedProperty().addListener(o -> refresh());
        }
        margin.valueProperty().addListener(o -> refresh());
        dpi.getItems().setAll(300, 600, 1200);
        dpi.setValue(600);
        dpi.setId("artwork-dpi");
        options.getChildren().addAll(new Separator(), new Label("Options"), mirror, negative, drillHoles,
                new HBox(6, new Label("Margin (mm)"), margin), new Separator(), info);
        info.setWrapText(true);
        info.setId("artwork-info");
        options.setPadding(new Insets(8));
        options.setPrefWidth(290);

        var print = new Button("Print...");
        print.setId("artwork-print");
        print.setDefaultButton(true);
        print.setOnAction(e -> print());
        var svg = new Button("Save SVG...");
        svg.setId("artwork-save-svg");
        svg.setOnAction(e -> saveSvg());
        var png = new Button("Save PNG...");
        png.setId("artwork-save-png");
        png.setOnAction(e -> savePng());
        var close = new Button("Close");
        close.setCancelButton(true);
        close.setOnAction(e -> stage.close());
        var buttons = new HBox(6, print, svg, png, new Label("at"), dpi, new Label("DPI"), close);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        buttons.setPadding(new Insets(8));

        preview.setStyle("-fx-background-color: #9e9e9e;");
        preview.setMinSize(200, 150);
        preview.widthProperty().addListener(o -> showPreview());
        preview.heightProperty().addListener(o -> showPreview());
        var root = new BorderPane(preview);
        root.setLeft(new ScrollPane(options));
        root.setBottom(buttons);
        root.setId("artwork-dialog");
        stage.setScene(new Scene(root, 1000, 640));
        preset.setValue(PRESETS.getFirst());
    }

    static ArtworkDialog open(Window owner, Workbench workbench) {
        if (workbench.project() == null) {
            return null;
        }
        var dialog = new ArtworkDialog(owner, workbench);
        dialog.stage.show();
        return dialog;
    }

    Stage stage() {
        return stage;
    }

    ArtworkView artwork() {
        return artwork;
    }

    private void apply(Preset preset) {
        if (preset == null) {
            return;
        }
        applyingPreset = true;
        try {
            layers.forEach((id, box) -> box.setSelected(preset.layers().contains(id)));
            mirror.setSelected(preset.mirror());
            negative.setSelected(preset.negative());
        } finally {
            applyingPreset = false;
        }
        refresh();
    }

    private ArtworkRequest request() {
        List<String> selected = layers.entrySet().stream().filter(e -> e.getValue().isSelected())
                .map(Map.Entry::getKey).toList();
        return new ArtworkRequest(selected, mirror.isSelected(), negative.isSelected(), drillHoles.isSelected(),
                margin.getValue());
    }

    private void refresh() {
        if (applyingPreset) {
            return;
        }
        var request = request();
        long token = ++generation;
        if (request.layers().isEmpty()) {
            artwork = null;
            info.setText("Select at least one layer.");
            showPreview();
            return;
        }
        workbench.run(() -> workbench.api().artwork(projectId, request), view -> {
            if (token != generation) {
                return;
            }
            artwork = view;
            info.setText(String.format(java.util.Locale.ROOT,
                    "Board %.1f \u00d7 %.1f mm, sheet %.1f \u00d7 %.1f mm, %d shapes.%n%nPrint at 100%% (actual "
                            + "size, no fit-to-page) and check the scale with a ruler before transferring.",
                    view.boardWidthMm(), view.boardHeightMm(), view.widthMm(), view.heightMm(), view.shapes().size()));
            showPreview();
        });
    }

    private void showPreview() {
        if (artwork == null) {
            preview.getChildren().clear();
            return;
        }
        double fit = Math.min((preview.getWidth() - 24) / artwork.widthMm(),
                (preview.getHeight() - 24) / artwork.heightMm());
        var node = node(artwork, Math.max(0.1, fit));
        node.setId("artwork-preview");
        preview.getChildren().setAll(new Group(node));
    }

    /** Vector scene of the artwork with {@code scale} units per millimetre; printers render it at full resolution. */
    static Group node(ArtworkView artwork, double scale) {
        var group = new Group();
        var paper = new Rectangle(0, 0, artwork.widthMm(), artwork.heightMm());
        paper.setFill(Color.WHITE);
        group.getChildren().add(paper);
        for (ArtworkShapeView s : artwork.shapes()) {
            Color colour = s.clear() ? Color.WHITE : Color.BLACK;
            Node shape = switch (s.kind()) {
                case "rect" -> {
                    var r = new Rectangle(s.xMm(), s.yMm(), s.widthMm(), s.heightMm());
                    r.setFill(colour);
                    yield r;
                }
                case "circle" -> new Circle(s.xMm(), s.yMm(), s.widthMm() / 2, colour);
                default -> {
                    if (s.points().size() == 1) {
                        PointView p = s.points().getFirst();
                        yield new Circle(p.xMm(), p.yMm(), s.widthMm() / 2, colour);
                    }
                    var line = new Polyline();
                    for (PointView p : s.points()) {
                        line.getPoints().addAll(p.xMm(), p.yMm());
                    }
                    line.setStroke(colour);
                    line.setFill(null);
                    line.setStrokeWidth(s.widthMm());
                    line.setStrokeLineCap(StrokeLineCap.ROUND);
                    line.setStrokeLineJoin(StrokeLineJoin.ROUND);
                    yield line;
                }
            };
            group.getChildren().add(shape);
        }
        group.getTransforms().add(new Scale(scale, scale, 0, 0));
        return group;
    }

    /** Raster at {@code dpi}; {@code null} when it would exceed {@link #MAX_PNG_PX} on a side. */
    static WritableImage image(ArtworkView artwork, int dpi) {
        double pxPerMm = dpi / 25.4;
        int width = (int) Math.ceil(artwork.widthMm() * pxPerMm);
        int height = (int) Math.ceil(artwork.heightMm() * pxPerMm);
        if (width > MAX_PNG_PX || height > MAX_PNG_PX) {
            return null;
        }
        var canvas = new Canvas(width, height);
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.scale(pxPerMm, pxPerMm);
        g.setLineCap(StrokeLineCap.ROUND);
        g.setLineJoin(StrokeLineJoin.ROUND);
        for (ArtworkShapeView s : artwork.shapes()) {
            Color colour = s.clear() ? Color.WHITE : Color.BLACK;
            g.setFill(colour);
            g.setStroke(colour);
            switch (s.kind()) {
                case "rect" -> g.fillRect(s.xMm(), s.yMm(), s.widthMm(), s.heightMm());
                case "circle" -> g.fillOval(s.xMm() - s.widthMm() / 2, s.yMm() - s.widthMm() / 2, s.widthMm(),
                        s.widthMm());
                default -> {
                    g.setLineWidth(s.widthMm());
                    double[] xs = s.points().stream().mapToDouble(PointView::xMm).toArray();
                    double[] ys = s.points().stream().mapToDouble(PointView::yMm).toArray();
                    if (xs.length == 1) {
                        g.fillOval(xs[0] - s.widthMm() / 2, ys[0] - s.widthMm() / 2, s.widthMm(), s.widthMm());
                    } else {
                        g.strokePolyline(xs, ys, xs.length);
                    }
                }
            }
        }
        var parameters = new javafx.scene.SnapshotParameters();
        parameters.setFill(Color.WHITE);
        return canvas.snapshot(parameters, null);
    }

    private void print() {
        if (artwork == null) {
            workbench.error("Select at least one layer to print");
            return;
        }
        PrinterJob job = PrinterJob.createPrinterJob();
        if (job == null) {
            workbench.error("No printer is available");
            return;
        }
        if (!job.showPrintDialog(stage)) {
            job.cancelJob();
            return;
        }
        Printer printer = job.getPrinter();
        var paper = job.getJobSettings().getPageLayout().getPaper();
        double widthPt = artwork.widthMm() * POINTS_PER_MM;
        double heightPt = artwork.heightMm() * POINTS_PER_MM;
        PageLayout layout = null;
        for (var orientation : List.of(PageOrientation.PORTRAIT, PageOrientation.LANDSCAPE)) {
            var candidate = printer.createPageLayout(paper, orientation, Printer.MarginType.HARDWARE_MINIMUM);
            if (widthPt <= candidate.getPrintableWidth() + 0.5 && heightPt <= candidate.getPrintableHeight() + 0.5) {
                layout = candidate;
                break;
            }
        }
        if (layout == null) {
            job.cancelJob();
            workbench.error(String.format(java.util.Locale.ROOT, "The artwork (%.0f \u00d7 %.0f mm) does not fit "
                    + "on %s; choose a larger paper or reduce the margin", artwork.widthMm(), artwork.heightMm(),
                    paper.getName()));
            return;
        }
        if (job.printPage(layout, node(artwork, POINTS_PER_MM)) && job.endJob()) {
            workbench.status("Sent " + String.join(", ", artwork.layers()) + " artwork to " + printer.getName()
                    + " at 1:1");
        } else {
            workbench.error("Printing failed: " + job.getJobStatus());
        }
    }

    private File chooseFile(String title, String description, String extension) {
        var chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(description, "*." + extension));
        chooser.setInitialFileName(fileBase() + "." + extension);
        var hook = WorkbenchApplication.fileDialog;
        return hook != null ? hook.choose(true) : chooser.showSaveDialog(stage);
    }

    private String fileBase() {
        var parts = new ArrayList<String>();
        parts.add(workbench.project().name().replaceAll("[^A-Za-z0-9._-]+", "_"));
        parts.addAll(artwork.layers());
        if (artwork.mirror()) {
            parts.add("mirrored");
        }
        if (artwork.negative()) {
            parts.add("negative");
        }
        return String.join("-", parts);
    }

    private void saveSvg() {
        if (artwork == null) {
            return;
        }
        File file = chooseFile("Save artwork as SVG", "SVG image", "svg");
        if (file == null) {
            return;
        }
        String svg = artwork.svg();
        workbench.run(() -> Files.writeString(file.toPath(), svg),
                path -> workbench.status("Saved 1:1 artwork " + file.getName()));
    }

    private void savePng() {
        if (artwork == null) {
            return;
        }
        int resolution = dpi.getValue();
        WritableImage image = image(artwork, resolution);
        if (image == null) {
            workbench.error("The artwork is too large for " + resolution + " DPI; choose a lower resolution");
            return;
        }
        File file = chooseFile("Save artwork as PNG", "PNG image", "png");
        if (file == null) {
            return;
        }
        workbench.run(() -> {
            ImageExport.writePng(image, file.toPath(), resolution);
            return file;
        }, written -> workbench.status("Saved " + written.getName() + " at " + resolution + " DPI ("
                + (int) image.getWidth() + "\u00d7" + (int) image.getHeight() + " px)"));
    }
}
