package net.talaatharb.expanse.pcb;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.pcb.FabricationExporter.FabricationFile;

/** Board exports in standard exchange formats, chosen by name. */
public final class BoardExports {
    public static final List<String> FORMATS = List.of("kicad", "dxf", "ipc356", "gbrjob", "fabrication-zip");
    /** Fixed entry time (the zip epoch) so identical boards give identical archives. */
    private static final java.time.LocalDateTime ZIP_TIME = java.time.LocalDateTime.of(1980, 1, 1, 0, 0);

    public record ExportFile(String name, String mediaType, byte[] bytes, boolean binary) {
    }

    private final FabricationExporter fabrication = new FabricationExporter();

    public ExportFile export(Project project, String format) {
        String base = FabricationExporter.baseName(project.name());
        return switch (format == null ? "" : format) {
            case "kicad" -> text(base + ".kicad_pcb", "application/x-kicad-pcb", new KiCadExporter().export(project));
            case "dxf" -> text(base + ".dxf", "image/vnd.dxf", new DxfExporter().export(project));
            case "ipc356" -> text(base + "-netlist.ipc", "text/plain", IpcD356Writer.write(project));
            case "gbrjob" -> pick(fabrication.export(project), ".gbrjob");
            case "fabrication-zip" -> new ExportFile(base + "-fabrication.zip", "application/zip",
                    zip(fabrication.export(project)), true);
            default -> throw new DesignException("EXPORT_UNKNOWN_FORMAT",
                    "Unknown export format '" + format + "'; use one of " + String.join(", ", FORMATS)
                            + " (or stl, obj, mtl for the 3D model)");
        };
    }

    private static ExportFile pick(List<FabricationFile> files, String suffix) {
        FabricationFile file = files.stream().filter(f -> f.name().endsWith(suffix)).findFirst().orElseThrow();
        return text(file.name(), file.mediaType(), file.content());
    }

    private static ExportFile text(String name, String mediaType, String content) {
        return new ExportFile(name, mediaType, content.getBytes(StandardCharsets.UTF_8), false);
    }

    public static byte[] zip(List<FabricationFile> files) {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (FabricationFile file : files) {
                ZipEntry entry = new ZipEntry(file.name());
                entry.setTimeLocal(ZIP_TIME);
                zip.putNextEntry(entry);
                zip.write(file.content().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
