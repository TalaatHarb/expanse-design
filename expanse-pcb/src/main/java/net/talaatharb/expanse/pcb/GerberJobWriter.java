package net.talaatharb.expanse.pcb;

import java.util.List;
import java.util.Locale;
import net.talaatharb.expanse.domain.Design.Board;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Trace;
import net.talaatharb.expanse.pcb.FabricationExporter.FabricationFile;

/** Gerber job file ({@code .gbrjob}, Ucamco JSON) describing the board and the Gerber layers that make it up. */
final class GerberJobWriter {
    private static final double COPPER_MM = 0.035;
    private static final double MASK_MM = 0.01;

    private GerberJobWriter() {
    }

    static String write(Project project, List<FabricationFile> files) {
        Board board = project.board();
        double minTrace = board.traces().stream().mapToDouble(Trace::widthMm).min().orElse(0.25);
        StringBuilder out = new StringBuilder("{\n");
        out.append("  \"Header\": {\n    \"GenerationSoftware\": {\"Vendor\": \"Expanse Design\", ")
                .append("\"Application\": \"expanse\", \"Version\": \"1.0\"},\n")
                .append("    \"CreationDate\": ").append(json(project.modifiedAt().toString().replaceAll("\\.\\d+Z$", "Z")))
                .append("\n  },\n");
        out.append("  \"GeneralSpecs\": {\n    \"ProjectId\": {\"Name\": ").append(json(project.name()))
                .append(", \"GUID\": ").append(json(project.id().toString())).append(", \"Revision\": ")
                .append(json(Long.toString(project.revision()))).append("},\n")
                .append(String.format(Locale.ROOT, "    \"Size\": {\"X\": %.4f, \"Y\": %.4f},%n", board.widthMm(),
                        board.heightMm()))
                .append("    \"LayerNumber\": 2,\n")
                .append(String.format(Locale.ROOT, "    \"BoardThickness\": %.4f,%n", board.thicknessMm()))
                .append("    \"Finish\": \"None\"\n  },\n");
        out.append(String.format(Locale.ROOT, "  \"DesignRules\": [{\"Layers\": \"Outer\", \"PadToPad\": %.4f, "
                        + "\"PadToTrack\": %.4f, \"TrackToTrack\": %.4f, \"MinLineWidth\": %.4f}],%n",
                board.clearanceMm(), board.clearanceMm(), board.clearanceMm(), minTrace));
        out.append("  \"FilesAttributes\": [\n");
        List<FabricationFile> gerbers = files.stream().filter(f -> f.name().endsWith(".gbr")).toList();
        for (int i = 0; i < gerbers.size(); i++) {
            String content = gerbers.get(i).content();
            out.append("    {\"Path\": ").append(json(gerbers.get(i).name())).append(", \"FileFunction\": ")
                    .append(json(attribute(content, "%TF.FileFunction,"))).append(", \"FilePolarity\": ")
                    .append(json(attribute(content, "%TF.FilePolarity,"))).append('}')
                    .append(i + 1 < gerbers.size() ? ",\n" : "\n");
        }
        out.append("  ],\n");
        double dielectric = Math.max(0.01, board.thicknessMm() - 2 * COPPER_MM - 2 * MASK_MM);
        out.append("  \"MaterialStackup\": [\n")
                .append("    {\"Type\": \"Legend\", \"Name\": \"Top Silk Screen\"},\n")
                .append(String.format(Locale.ROOT, "    {\"Type\": \"SolderMask\", \"Thickness\": %.4f, "
                        + "\"Name\": \"Top Solder Mask\"},%n", MASK_MM))
                .append(String.format(Locale.ROOT, "    {\"Type\": \"Copper\", \"Thickness\": %.4f, \"Name\": "
                        + "\"F.Cu\"},%n", COPPER_MM))
                .append(String.format(Locale.ROOT, "    {\"Type\": \"Dielectric\", \"Thickness\": %.4f, "
                        + "\"Material\": \"FR4\", \"Name\": \"F.Cu/B.Cu\"},%n", dielectric))
                .append(String.format(Locale.ROOT, "    {\"Type\": \"Copper\", \"Thickness\": %.4f, \"Name\": "
                        + "\"B.Cu\"},%n", COPPER_MM))
                .append(String.format(Locale.ROOT, "    {\"Type\": \"SolderMask\", \"Thickness\": %.4f, "
                        + "\"Name\": \"Bottom Solder Mask\"},%n", MASK_MM))
                .append("    {\"Type\": \"Legend\", \"Name\": \"Bottom Silk Screen\"}\n  ]\n}\n");
        return out.toString().replace("\r\n", "\n");
    }

    private static String attribute(String gerber, String prefix) {
        int start = gerber.indexOf(prefix);
        return start < 0 ? "" : gerber.substring(start + prefix.length(), gerber.indexOf("*%", start));
    }

    static String json(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
