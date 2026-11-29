package net.talaatharb.expanse.desktop;

import javafx.scene.AccessibleRole;
import java.util.List;
import javafx.geometry.Insets;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import net.talaatharb.expanse.dto.ApiModels.LiveAlertView;
import net.talaatharb.expanse.dto.ApiModels.LiveEventView;
import net.talaatharb.expanse.dto.ApiModels.LiveFrame;
import net.talaatharb.expanse.dto.ApiModels.LivePartView;
import net.talaatharb.expanse.dto.ApiModels.LiveSampleView;

/** The live simulation dock under the schematic: a rolling scope of the probe traces plus alerts and events. */
final class LivePanel {
    private static final Color[] TRACE_COLORS = {Color.web("#1565c0"), Color.web("#c62828"), Color.web("#2e7d32"),
            Color.web("#6a1b9a"), Color.web("#ef6c00"), Color.web("#00838f"), Color.web("#5d4037"),
            Color.web("#ad1457")};
    private final LiveController live;
    private final Canvas scope = new Canvas(400, 120);
    private final ListView<String> log = new ListView<>();
    private final Label header = new Label();
    private final SplitPane root;

    LivePanel(LiveController live, Runnable saveScope) {
        this.live = live;
        var save = new javafx.scene.control.MenuItem("Save scope image...");
        save.setOnAction(e -> saveScope.run());
        var menu = new javafx.scene.control.ContextMenu(save);
        scope.setOnContextMenuRequested(e -> menu.show(scope, e.getScreenX(), e.getScreenY()));
        var holder = new Pane(scope);
        holder.setMinSize(100, 60);
        scope.widthProperty().bind(holder.widthProperty());
        scope.heightProperty().bind(holder.heightProperty());
        scope.widthProperty().addListener(o -> drawScope());
        scope.heightProperty().addListener(o -> drawScope());
        scope.setId("live-scope");
        log.setId("live-log");
        log.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                setTextFill(item == null ? Color.BLACK : item.startsWith("ERROR") ? Color.FIREBRICK
                        : item.startsWith("WARNING") ? Color.web("#e65100") : Color.BLACK);
            }
        });
        header.setPadding(new Insets(2, 4, 2, 4));
        var right = new VBox(header, log);
        VBox.setVgrow(log, Priority.ALWAYS);
        root = new SplitPane(holder, right);
        root.setDividerPositions(0.68);
        root.setId("live-panel");
    }

    Node node() {
        return root;
    }

    void update() {
        LiveFrame frame = live.frame();
        var lines = new java.util.ArrayList<String>();
        if (frame == null) {
            header.setText("Starting...");
        } else {
            header.setText(frame.status() + "  t = " + SimulationPane.format(frame.simTimeS(), "s") + "  ("
                    + LiveController.speedLabel(frame.timeScale()) + (frame.lagging() ? ", lagging" : "") + ")");
            for (LiveAlertView alert : frame.alerts()) {
                lines.add(alert.severity() + "  " + alert.reference() + ": " + alert.message());
            }
            if (frame.message() != null && !frame.message().isBlank()) {
                lines.add((frame.status().equals("error") ? "ERROR  " : "") + frame.message());
            }
            frame.warnings().forEach(w -> lines.add("WARNING  " + w));
        }
        List<LiveEventView> events = live.events();
        for (int i = events.size() - 1; i >= 0; i--) {
            LiveEventView event = events.get(i);
            lines.add(SimulationPane.format(event.timeS(), "s") + "  " + event.message());
        }
        if (!lines.equals(log.getItems())) {
            log.getItems().setAll(lines);
        }
        drawScope();
    }

    /** One lane per trace, each auto-scaled, over the buffered time window. */
    javafx.scene.image.WritableImage scopeImage() {
        return ImageExport.snapshot(scope, 1);
    }

    private void drawScope() {
        GraphicsContext g = scope.getGraphicsContext2D();
        double width = scope.getWidth();
        double height = scope.getHeight();
        g.setFill(Color.web("#fafafa"));
        g.fillRect(0, 0, width, height);
        List<String> traces = live.traces();
        List<LiveSampleView> samples = live.samples();
        scope.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        scope.setAccessibleText(traces.isEmpty() || samples.size() < 2 ? "Live scope: no samples yet"
                : "Live scope of " + String.join(", ", traces) + ", " + samples.size() + " samples");
        g.setFont(Font.font(11));
        g.setTextBaseline(VPos.TOP);
        if (traces.isEmpty() || samples.size() < 2) {
            g.setFill(Color.GRAY);
            g.setTextAlign(TextAlignment.LEFT);
            g.fillText(traces.isEmpty() ? "No traces: place voltage, current or logic probes to choose what to plot"
                    : "Waiting for samples...", 8, 8);
            return;
        }
        double t0 = samples.getFirst().timeS();
        double t1 = samples.getLast().timeS();
        double span = Math.max(t1 - t0, 1e-12);
        double lane = height / traces.size();
        double left = 4;
        double plotWidth = width - left - 4;
        for (int i = 0; i < traces.size(); i++) {
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (LiveSampleView sample : samples) {
                double v = value(sample, i);
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            min = Math.min(min, 0);
            max = Math.max(max, 0);
            if (max - min < 1e-12) {
                max = min + 1;
            }
            double top = i * lane + 3;
            double bottom = (i + 1) * lane - 3;
            g.setStroke(Color.web("#e0e0e0"));
            g.setLineWidth(1);
            g.strokeLine(left, bottom + 3, left + plotWidth, bottom + 3);
            Color color = TRACE_COLORS[i % TRACE_COLORS.length];
            g.setStroke(color);
            g.setLineWidth(1.4);
            g.beginPath();
            boolean first = true;
            for (LiveSampleView sample : samples) {
                double x = left + (sample.timeS() - t0) / span * plotWidth;
                double y = bottom - (value(sample, i) - min) / (max - min) * (bottom - top);
                if (first) {
                    g.moveTo(x, y);
                    first = false;
                } else {
                    g.lineTo(x, y);
                }
            }
            g.stroke();
            g.setFill(color);
            g.setTextAlign(TextAlignment.LEFT);
            String name = traces.get(i);
            g.fillText(name + "  " + reading(name, value(samples.getLast(), i)), left + 4, top);
        }
        g.setFill(Color.GRAY);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(SimulationPane.format(span, "s") + " window", width - 6, 2);
    }

    private static double value(LiveSampleView sample, int index) {
        Double v = index < sample.values().size() ? sample.values().get(index) : null;
        return v == null || !Double.isFinite(v) ? 0 : v;
    }

    private String reading(String trace, double value) {
        LivePartView part = live.part(trace);
        if (part != null && part.kind().equals("probe-logic")) {
            return part.text();
        }
        return SimulationPane.format(value, part != null && part.kind().equals("probe-current") ? "A" : "V");
    }
}
