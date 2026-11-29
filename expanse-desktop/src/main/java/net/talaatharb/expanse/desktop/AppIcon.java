package net.talaatharb.expanse.desktop;

import java.util.List;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.StrokeLineCap;

/** The window icon, drawn at start-up (an IC with a sine trace) so no binary assets are needed. */
final class AppIcon {
    private AppIcon() {
    }

    /** Must run on the JavaFX application thread. */
    static List<Image> images() {
        return List.of(draw(16), draw(32), draw(48), draw(64), draw(128), draw(256));
    }

    static Image draw(int size) {
        var canvas = new Canvas(size, size);
        var g = canvas.getGraphicsContext2D();
        g.scale(size / 64.0, size / 64.0);
        g.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#42a5f5")),
                new Stop(1, Color.web("#0d47a1"))));
        g.fillRoundRect(2, 2, 60, 60, 14, 14);
        g.setStroke(Color.web("#e3f2fd"));
        g.setLineWidth(3);
        g.setLineCap(StrokeLineCap.ROUND);
        for (int i = 0; i < 3; i++) {
            double y = 22 + i * 10;
            g.strokeLine(10, y, 16, y);
            g.strokeLine(48, y, 54, y);
        }
        g.setFill(Color.web("#102a43"));
        g.fillRoundRect(16, 14, 32, 36, 5, 5);
        g.setStroke(Color.web("#ffca28"));
        g.setLineWidth(3);
        double[] xs = new double[17];
        double[] ys = new double[17];
        for (int i = 0; i < xs.length; i++) {
            xs[i] = 20 + i * 1.5;
            ys[i] = 32 - 9 * Math.sin(i / 16.0 * 2 * Math.PI);
        }
        g.strokePolyline(xs, ys, xs.length);
        var parameters = new SnapshotParameters();
        parameters.setFill(Color.TRANSPARENT);
        return canvas.snapshot(parameters, null);
    }
}
