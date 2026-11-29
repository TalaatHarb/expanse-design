package net.talaatharb.expanse.pcb;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.talaatharb.expanse.domain.Design.BoardText;
import net.talaatharb.expanse.domain.Design.Point;

/**
 * A small single-stroke plotter font for silkscreen text (printable ASCII; lower case renders as capitals). Glyphs
 * live on a 4 × 6 unit grid with the cap height equal to the text height, so the same strokes can be plotted into a
 * Gerber file and drawn on screen. Each glyph string holds strokes separated by {@code |}; every two digits are one
 * {@code x y} grid point.
 */
public final class StrokeFont {
    private static final int GRID_HEIGHT = 6;
    private static final int ADVANCE = 6;
    private static final int GLYPH_WIDTH = 4;
    private static final Map<Character, String> GLYPHS = Map.ofEntries(
            Map.entry('0', "100105163645413010|0145"), Map.entry('1', "152620|1030"),
            Map.entry('2', "05163645440040"), Map.entry('3', "051636454433|13334241301001"),
            Map.entry('4', "30360242"), Map.entry('5', "4606033342413000"),
            Map.entry('6', "36160501103041423303"), Map.entry('7', "064610"),
            Map.entry('8', "13040516364544331302011030414233"), Map.entry('9', "10304145361605041343"),
            Map.entry('A', "0004264440|0343"), Map.entry('B', "00063645443303|3342413000"),
            Map.entry('C', "4536160501103041"), Map.entry('D', "00063645413000"),
            Map.entry('E', "46060040|0333"), Map.entry('F', "460600|0333"),
            Map.entry('G', "45361605011030414323"), Map.entry('H', "0006|4046|0343"),
            Map.entry('I', "1636|2620|1030"), Map.entry('J', "4641301001"),
            Map.entry('K', "0006|4602|1340"), Map.entry('L', "060040"),
            Map.entry('M', "0006234640"), Map.entry('N', "00064046"),
            Map.entry('O', "100105163645413010"), Map.entry('P', "00063645443303"),
            Map.entry('Q', "100105163645413010|2240"), Map.entry('R', "00063645443303|2340"),
            Map.entry('S', "453616050413334241301001"), Map.entry('T', "0646|2620"),
            Map.entry('U', "060110304146"), Map.entry('V', "062046"),
            Map.entry('W', "0610233046"), Map.entry('X', "0046|0640"),
            Map.entry('Y', "0623|4623|2320"), Map.entry('Z', "06460040"),
            Map.entry(' ', ""), Map.entry('!', "2622|2120"), Map.entry('"', "1614|3634"),
            Map.entry('#', "1015|3035|0444|0242"), Map.entry('$', "453616050413334241301001|2620"),
            Map.entry('%', "0046|0506|4041"), Map.entry('&', "4004051626353401102042"),
            Map.entry('\'', "2624"), Map.entry('(', "36151130"), Map.entry(')', "16252110"),
            Map.entry('*', "2125|0442|0244"), Map.entry('+', "2125|0343"), Map.entry(',', "2110"),
            Map.entry('-', "0343"), Map.entry('.', "2021"), Map.entry('/', "0046"),
            Map.entry(':', "2423|2120"), Map.entry(';', "2423|2110"), Map.entry('<', "450341"),
            Map.entry('=', "0444|0242"), Map.entry('>', "054301"), Map.entry('?', "05163645442322|2120"),
            Map.entry('@', "100105163645413010|2324343323"), Map.entry('[', "36161030"),
            Map.entry('\\', "0640"), Map.entry(']', "16363010"), Map.entry('^', "042644"),
            Map.entry('_', "0040"), Map.entry('`', "1625"), Map.entry('{', "362615140312112030"),
            Map.entry('|', "2620"), Map.entry('}', "162635344332312010"), Map.entry('~', "0415243544"));

    private StrokeFont() {
    }

    /** Pen width for text of the given height (12 % of the height, never thinner than 0.12 mm). */
    public static double strokeWidth(double heightMm) {
        return Math.max(0.12, heightMm * 0.12);
    }

    /** Board-space polylines of a silkscreen text; bottom-side text is mirrored. */
    public static List<List<Point>> strokes(BoardText text) {
        return strokes(text.text(), text.xMm(), text.yMm(), text.heightMm(), text.rotation(),
                "bottom".equals(text.layer()));
    }

    /** Polylines of {@code text} centred on ({@code x}, {@code y}), rotated counter-clockwise, optionally mirrored. */
    public static List<List<Point>> strokes(String text, double x, double y, double heightMm, int rotation,
                                            boolean mirrored) {
        double unit = heightMm / GRID_HEIGHT;
        double width = (text.length() * ADVANCE - (ADVANCE - GLYPH_WIDTH)) * unit;
        double cos = Math.cos(Math.toRadians(rotation));
        double sin = Math.sin(Math.toRadians(rotation));
        List<List<Point>> result = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            String glyph = GLYPHS.getOrDefault(Character.toUpperCase(text.charAt(i)), GLYPHS.get('?'));
            for (String stroke : glyph.split("\\|")) {
                if (stroke.isEmpty()) {
                    continue;
                }
                List<Point> line = new ArrayList<>();
                for (int k = 0; k + 1 < stroke.length(); k += 2) {
                    double lx = (i * ADVANCE + (stroke.charAt(k) - '0')) * unit - width / 2;
                    double ly = (stroke.charAt(k + 1) - '0') * unit - heightMm / 2;
                    if (mirrored) {
                        lx = -lx;
                    }
                    line.add(new Point(round(x + lx * cos - ly * sin), round(y + lx * sin + ly * cos)));
                }
                result.add(List.copyOf(line));
            }
        }
        return List.copyOf(result);
    }

    private static double round(double value) {
        return Math.round(value * 1e4) / 1e4;
    }
}
