package net.talaatharb.expanse.desktop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.scene.AccessibleRole;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.paint.Color;
import net.talaatharb.expanse.dto.ApiModels.PinSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolPinSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolShapeSpec;
import net.talaatharb.expanse.dto.ApiModels.SymbolSpec;

/**
 * Graphical symbol editor for the part editor: draw lines, rectangles, circles and text, and place each pin's wire
 * end. Empty means the part keeps the built-in symbol of its kind.
 */
final class SymbolEditorPane extends BorderPane {
    private static final double SCALE = 14;
    private static final Color INK = Color.web("#263238");
    private static final Color SELECTED = Color.web("#1565c0");

    private final Supplier<List<PinSpec>> pinSource;
    private final List<SymbolShapeSpec> shapes = new ArrayList<>();
    private final Map<String, double[]> pins = new LinkedHashMap<>();
    private final Canvas canvas = new Canvas(620, 360);
    private final ToggleGroup tools = new ToggleGroup();
    private final ToggleButton select = tool("Select", "Select and drag elements or pins; Delete removes them");
    private final ToggleButton line = tool("Line", "Drag to draw a line");
    private final ToggleButton rect = tool("Rectangle", "Drag to draw a rectangle");
    private final ToggleButton circle = tool("Circle", "Drag from the centre to draw a circle");
    private final ToggleButton text = tool("Text", "Click to place text");
    private final ToggleButton pin = tool("Pin", "Click to put the chosen pin's wire end there (on the 2.54 mm grid)");
    private final ComboBox<String> pinChoice = new ComboBox<>();
    private final Label status = new Label();
    private double[] start;
    private double[] current;
    private int selectedShape = -1;
    private String selectedPin;
    private boolean moved;

    SymbolEditorPane(Supplier<List<PinSpec>> pinSource) {
        this.pinSource = pinSource;
        select.setSelected(true);
        tools.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                old.setSelected(true);
            }
            if (now == pin) {
                refreshPins();
            }
        });
        pinChoice.setPromptText("pin");
        pinChoice.setOnShowing(e -> refreshPins());
        pinChoice.setId("symbol-pin");
        var box = new Button("Box from pins");
        box.setTooltip(new Tooltip("Start from the generic box symbol for the current pin list"));
        box.setOnAction(e -> set(SymbolDrawing.box(pinSource.get())));
        var delete = new Button("Delete");
        delete.setOnAction(e -> deleteSelected());
        var clear = new Button("Use built-in symbol");
        clear.setTooltip(new Tooltip("Remove the drawing; the part is drawn with its kind's built-in symbol"));
        clear.setOnAction(e -> set(null));
        var bar = new HBox(6, select, line, rect, circle, text, pin, pinChoice, box, delete, clear);
        bar.setPadding(new Insets(0, 0, 6, 0));
        setTop(bar);
        setCenter(canvas);
        status.setWrapText(true);
        setBottom(status);
        canvas.setId("symbol-canvas");
        canvas.setFocusTraversable(true);
        canvas.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        canvas.setAccessibleRoleDescription("symbol editor");
        canvas.setAccessibleHelp("Choose a tool, then click or drag on the grid. Delete removes the selection.");
        canvas.setOnMousePressed(this::pressed);
        canvas.setOnMouseDragged(this::dragged);
        canvas.setOnMouseReleased(this::released);
        canvas.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                deleteSelected();
                e.consume();
            }
        });
        redraw();
    }

    /** Null (built-in symbol) when nothing is drawn; pins no longer in the part are dropped. */
    SymbolSpec value() {
        var numbers = pinSource.get().stream().map(PinSpec::number).toList();
        var placed = pins.entrySet().stream().filter(e -> numbers.contains(e.getKey()))
                .map(e -> new SymbolPinSpec(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
        if (shapes.isEmpty() && placed.isEmpty()) {
            return null;
        }
        var missing = numbers.stream().filter(n -> !pins.containsKey(n)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Place every pin on the symbol (Pin tool); missing " + missing
                    + ", or click Use built-in symbol");
        }
        return new SymbolSpec(List.copyOf(shapes), placed);
    }

    void set(SymbolSpec symbol) {
        shapes.clear();
        pins.clear();
        if (symbol != null) {
            shapes.addAll(symbol.shapes());
            symbol.pins().forEach(p -> pins.put(p.number(), new double[] {p.xMm(), p.yMm()}));
        }
        selectedShape = -1;
        selectedPin = null;
        refreshPins();
        redraw();
    }

    List<SymbolShapeSpec> shapes() {
        return List.copyOf(shapes);
    }

    private void refreshPins() {
        String chosen = pinChoice.getValue();
        var numbers = pinSource.get().stream().map(PinSpec::number).toList();
        pinChoice.getItems().setAll(numbers);
        if (chosen != null && numbers.contains(chosen)) {
            pinChoice.setValue(chosen);
        } else {
            pinChoice.setValue(numbers.stream().filter(n -> !pins.containsKey(n)).findFirst()
                    .orElse(numbers.isEmpty() ? null : numbers.getFirst()));
        }
    }

    private void pressed(MouseEvent e) {
        canvas.requestFocus();
        double x = mmX(e.getX());
        double y = mmY(e.getY());
        moved = false;
        if (pin.isSelected()) {
            String number = pinChoice.getValue();
            if (number != null) {
                pins.put(number, new double[] {SymbolDrawing.snap(x, SymbolDrawing.PIN_GRID),
                        SymbolDrawing.snap(y, SymbolDrawing.PIN_GRID)});
                var numbers = pinSource.get().stream().map(PinSpec::number).toList();
                numbers.stream().filter(n -> !pins.containsKey(n)).findFirst().ifPresent(pinChoice::setValue);
            }
            redraw();
            return;
        }
        if (text.isSelected()) {
            var dialog = new TextInputDialog();
            dialog.setTitle("Symbol text");
            dialog.setHeaderText("Text shown on the symbol");
            dialog.getEditor().setId("symbol-text");
            if (getScene() != null) {
                dialog.initOwner(getScene().getWindow());
            }
            double sx = SymbolDrawing.snap(x, SymbolDrawing.FINE_GRID);
            double sy = SymbolDrawing.snap(y, SymbolDrawing.FINE_GRID);
            dialog.showAndWait().map(String::strip).filter(t -> !t.isEmpty())
                    .ifPresent(t -> shapes.add(new SymbolShapeSpec("text", sx, sy, 0, 0, t)));
            redraw();
            return;
        }
        start = new double[] {x, y};
        current = start;
        if (select.isSelected()) {
            selectedPin = pinAt(x, y);
            selectedShape = selectedPin == null ? SymbolDrawing.hit(shapes, x, y, 6 / SCALE) : -1;
        }
        redraw();
    }

    private void dragged(MouseEvent e) {
        if (start == null) {
            return;
        }
        current = new double[] {mmX(e.getX()), mmY(e.getY())};
        moved = moved || Math.hypot(current[0] - start[0], current[1] - start[1]) * SCALE > 3;
        redraw();
    }

    private void released(MouseEvent e) {
        if (start == null) {
            return;
        }
        current = new double[] {mmX(e.getX()), mmY(e.getY())};
        if (select.isSelected() && moved) {
            if (selectedPin != null) {
                double[] at = pins.get(selectedPin);
                pins.put(selectedPin, new double[] {
                        SymbolDrawing.snap(at[0] + current[0] - start[0], SymbolDrawing.PIN_GRID),
                        SymbolDrawing.snap(at[1] + current[1] - start[1], SymbolDrawing.PIN_GRID)});
            } else if (selectedShape >= 0) {
                shapes.set(selectedShape, SymbolDrawing.moved(shapes.get(selectedShape),
                        SymbolDrawing.snap(current[0] - start[0], SymbolDrawing.FINE_GRID),
                        SymbolDrawing.snap(current[1] - start[1], SymbolDrawing.FINE_GRID)));
            }
        } else if (!select.isSelected()) {
            var drawn = drawing();
            if (drawn != null) {
                shapes.add(drawn);
                selectedShape = shapes.size() - 1;
            }
        }
        start = null;
        current = null;
        redraw();
    }

    /** The element being dragged out with a drawing tool, or null when it would be empty. */
    private SymbolShapeSpec drawing() {
        if (start == null || current == null || select.isSelected()) {
            return null;
        }
        double x1 = SymbolDrawing.snap(start[0], SymbolDrawing.FINE_GRID);
        double y1 = SymbolDrawing.snap(start[1], SymbolDrawing.FINE_GRID);
        double x2 = SymbolDrawing.snap(current[0], SymbolDrawing.FINE_GRID);
        double y2 = SymbolDrawing.snap(current[1], SymbolDrawing.FINE_GRID);
        String type = line.isSelected() ? "line" : rect.isSelected() ? "rect" : circle.isSelected() ? "circle" : null;
        if (type == null || (x1 == x2 && y1 == y2) || (type.equals("rect") && (x1 == x2 || y1 == y2))) {
            return null;
        }
        return new SymbolShapeSpec(type, x1, y1, x2, y2, "");
    }

    private void deleteSelected() {
        if (selectedPin != null) {
            pins.remove(selectedPin);
            selectedPin = null;
        } else if (selectedShape >= 0 && selectedShape < shapes.size()) {
            shapes.remove(selectedShape);
            selectedShape = -1;
        }
        redraw();
    }

    private String pinAt(double x, double y) {
        for (var entry : pins.entrySet()) {
            if (Math.hypot(entry.getValue()[0] - x, entry.getValue()[1] - y) * SCALE <= 7) {
                return entry.getKey();
            }
        }
        return null;
    }

    private void redraw() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setFill(Color.web("#cfd8dc"));
        for (double x = Math.floor(mmX(0) / Symbols.GRID) * Symbols.GRID; x <= mmX(w); x += Symbols.GRID) {
            for (double y = Math.floor(mmY(0) / Symbols.GRID) * Symbols.GRID; y <= mmY(h); y += Symbols.GRID) {
                g.fillRect(sx(x) - 1, sy(y) - 1, 2, 2);
            }
        }
        g.setStroke(Color.web("#b0bec5"));
        g.setLineWidth(1);
        g.strokeLine(sx(0) - 6, sy(0), sx(0) + 6, sy(0));
        g.strokeLine(sx(0), sy(0) - 6, sx(0), sy(0) + 6);

        double dx = 0;
        double dy = 0;
        if (select.isSelected() && moved && start != null && current != null) {
            dx = current[0] - start[0];
            dy = current[1] - start[1];
        }
        var names = new LinkedHashMap<String, String>();
        pinSource.get().forEach(p -> names.put(p.number(), p.name()));
        g.save();
        g.translate(sx(0), sy(0));
        g.scale(SCALE, SCALE);
        var shown = new ArrayList<SymbolShapeSpec>();
        for (int i = 0; i < shapes.size(); i++) {
            var s = shapes.get(i);
            shown.add(i == selectedShape && selectedPin == null ? SymbolDrawing.moved(s,
                    SymbolDrawing.snap(dx, SymbolDrawing.FINE_GRID), SymbolDrawing.snap(dy, SymbolDrawing.FINE_GRID))
                    : s);
        }
        g.setStroke(INK);
        g.setFill(INK);
        Symbols.drawSymbol(g, new SymbolSpec(shown, List.of()));
        if (selectedShape >= 0 && selectedShape < shown.size() && selectedPin == null) {
            g.setStroke(SELECTED);
            g.setFill(SELECTED);
            Symbols.drawSymbol(g, new SymbolSpec(List.of(shown.get(selectedShape)), List.of()));
        }
        var preview = drawing();
        if (preview != null) {
            g.setStroke(SELECTED);
            Symbols.drawSymbol(g, new SymbolSpec(List.of(preview), List.of()));
        }
        g.restore();
        g.setFont(javafx.scene.text.Font.font(10));
        g.setTextAlign(javafx.scene.text.TextAlignment.LEFT);
        g.setTextBaseline(javafx.geometry.VPos.BOTTOM);
        for (var entry : pins.entrySet()) {
            double[] at = entry.getValue();
            if (entry.getKey().equals(selectedPin)) {
                at = new double[] {SymbolDrawing.snap(at[0] + dx, SymbolDrawing.PIN_GRID),
                        SymbolDrawing.snap(at[1] + dy, SymbolDrawing.PIN_GRID)};
            }
            boolean chosen = entry.getKey().equals(selectedPin);
            boolean stale = !names.containsKey(entry.getKey());
            g.setStroke(chosen ? SELECTED : stale ? Color.GRAY : Color.FIREBRICK);
            g.setLineWidth(chosen ? 2 : 1.4);
            g.strokeOval(sx(at[0]) - 4, sy(at[1]) - 4, 8, 8);
            g.setFill(chosen ? SELECTED : Color.FIREBRICK);
            g.fillText(entry.getKey() + (stale ? " (removed)" : ""), sx(at[0]) + 5, sy(at[1]) - 3);
        }
        var missing = names.keySet().stream().filter(n -> !pins.containsKey(n)).toList();
        status.setText(shapes.isEmpty() && pins.isEmpty()
                ? "No drawing: the part uses the built-in symbol of its kind. Draw elements and place every pin, or "
                + "start from Box from pins."
                : shapes.size() + " element(s); " + (missing.isEmpty() ? "all pins placed"
                : "pins still to place: " + String.join(", ", missing)) + ". Pins snap to 2.54 mm, elements to "
                + "0.635 mm.");
        canvas.setAccessibleText("Symbol with " + shapes.size() + " elements and " + pins.size() + " placed pins");
    }

    private double sx(double mm) {
        return canvas.getWidth() / 2 + mm * SCALE;
    }

    private double sy(double mm) {
        return canvas.getHeight() / 2 + mm * SCALE;
    }

    private double mmX(double x) {
        return (x - canvas.getWidth() / 2) / SCALE;
    }

    private double mmY(double y) {
        return (y - canvas.getHeight() / 2) / SCALE;
    }

    private ToggleButton tool(String label, String help) {
        var button = new ToggleButton(label);
        button.setToggleGroup(tools);
        button.setTooltip(new Tooltip(help));
        return button;
    }
}
