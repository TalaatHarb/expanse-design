package net.talaatharb.expanse.desktop;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;

/** PNG export of rendered views (charts, schematic, artwork) without depending on javafx.swing. */
final class ImageExport {
    private ImageExport() {
    }

    static void writePng(Image image, Path target) throws IOException {
        writePng(image, target, 0);
    }

    /** With {@code dpi > 0} the pHYs chunk records the resolution so viewers and printers keep the true size. */
    static void writePng(Image image, Path target, int dpi) throws IOException {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        int[] pixels = new int[width * height];
        image.getPixelReader().getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
        var buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        buffered.setRGB(0, 0, width, height, pixels, 0, width);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        // The image output stream does not truncate an existing longer file.
        java.nio.file.Files.deleteIfExists(target);
        try (var output = ImageIO.createImageOutputStream(target.toFile())) {
            writer.setOutput(output);
            var parameters = writer.getDefaultWriteParam();
            IIOMetadata metadata = writer.getDefaultImageMetadata(
                    ImageTypeSpecifier.createFromRenderedImage(buffered), parameters);
            if (dpi > 0) {
                String perMetre = Integer.toString((int) Math.round(dpi / 0.0254));
                var physical = new IIOMetadataNode("pHYs");
                physical.setAttribute("pixelsPerUnitXAxis", perMetre);
                physical.setAttribute("pixelsPerUnitYAxis", perMetre);
                physical.setAttribute("unitSpecifier", "meter");
                var root = new IIOMetadataNode("javax_imageio_png_1.0");
                root.appendChild(physical);
                metadata.mergeTree("javax_imageio_png_1.0", root);
            }
            writer.write(null, new IIOImage(buffered, null, metadata), parameters);
        } finally {
            writer.dispose();
        }
    }

    /** Snapshot on a white background, scaled up for sharper text on high-resolution displays and prints. */
    static WritableImage snapshot(Node node, double scale) {
        var parameters = new SnapshotParameters();
        parameters.setFill(Color.WHITE);
        parameters.setTransform(javafx.scene.transform.Transform.scale(scale, scale));
        return node.snapshot(parameters, null);
    }

    /** Asks for a PNG file (or uses the test hook), renders on the FX thread and writes it. */
    static void save(Window owner, Workbench workbench, String title, String fileName, Supplier<Image> render) {
        var chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG image", "*.png"));
        chooser.setInitialFileName(fileName.replaceAll("[^A-Za-z0-9._-]+", "_") + ".png");
        var hook = WorkbenchApplication.fileDialog;
        File file = hook != null ? hook.choose(true) : chooser.showSaveDialog(owner);
        if (file == null) {
            return;
        }
        Image image = render.get();
        if (image == null) {
            workbench.error("Nothing to export");
            return;
        }
        workbench.run(() -> {
            writePng(image, file.toPath());
            return file;
        }, written -> workbench.status("Saved image " + written.getName() + " (" + (int) image.getWidth() + "\u00d7"
                + (int) image.getHeight() + " px)"));
    }
}
