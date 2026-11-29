package net.talaatharb.expanse.pcb;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A KiCad-style S-expression: an atom (symbol, number or string) or a list whose first atom names it. */
public record SExpression(String atom, List<SExpression> items) {
    private static final int MAX_DEPTH = 200;

    public SExpression {
        items = items == null ? null : List.copyOf(items);
    }

    public boolean isList() {
        return items != null;
    }

    /** The leading symbol of a list, or an empty string. */
    public String name() {
        return isList() && !items.isEmpty() && !items.getFirst().isList() ? items.getFirst().atom() : "";
    }

    /** The atom at {@code index} (0 is the name) or null. */
    public String text(int index) {
        return isList() && index < items.size() && !items.get(index).isList() ? items.get(index).atom() : null;
    }

    public double number(int index, double fallback) {
        String value = text(index);
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public List<SExpression> children(String childName) {
        return isList() ? items.stream().filter(i -> i.isList() && i.name().equals(childName)).toList() : List.of();
    }

    public Optional<SExpression> child(String childName) {
        return children(childName).stream().findFirst();
    }

    /** True when one of the atoms (after the name) equals {@code flag}, for example {@code (justify mirror)}. */
    public boolean has(String flag) {
        return isList() && items.stream().skip(1).anyMatch(i -> !i.isList() && i.atom().equals(flag));
    }

    public static SExpression parse(String source) {
        Parser parser = new Parser(source);
        parser.skipSpace();
        SExpression root = parser.read(0);
        parser.skipSpace();
        if (parser.pos < source.length()) {
            throw new IllegalArgumentException("Unexpected content after the closing parenthesis at offset "
                    + parser.pos);
        }
        return root;
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        void skipSpace() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        SExpression read(int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("S-expression nesting is too deep");
            }
            skipSpace();
            if (pos >= s.length()) {
                throw new IllegalArgumentException("Unexpected end of file");
            }
            char c = s.charAt(pos);
            if (c == '(') {
                pos++;
                List<SExpression> list = new ArrayList<>();
                while (true) {
                    skipSpace();
                    if (pos >= s.length()) {
                        throw new IllegalArgumentException("Missing closing parenthesis");
                    }
                    if (s.charAt(pos) == ')') {
                        pos++;
                        return new SExpression(null, list);
                    }
                    list.add(read(depth + 1));
                }
            }
            if (c == ')') {
                throw new IllegalArgumentException("Unexpected ')' at offset " + pos);
            }
            if (c == '"') {
                pos++;
                StringBuilder out = new StringBuilder();
                while (pos < s.length() && s.charAt(pos) != '"') {
                    char ch = s.charAt(pos++);
                    if (ch == '\\' && pos < s.length()) {
                        char escaped = s.charAt(pos++);
                        out.append(switch (escaped) {
                            case 'n' -> '\n';
                            case 't' -> '\t';
                            case 'r' -> '\r';
                            default -> escaped;
                        });
                    } else {
                        out.append(ch);
                    }
                }
                if (pos >= s.length()) {
                    throw new IllegalArgumentException("Unterminated string");
                }
                pos++;
                return new SExpression(out.toString(), null);
            }
            int start = pos;
            while (pos < s.length() && !Character.isWhitespace(s.charAt(pos)) && s.charAt(pos) != '('
                    && s.charAt(pos) != ')') {
                pos++;
            }
            return new SExpression(s.substring(start, pos), null);
        }
    }

    /** Quotes a string for output. */
    public static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
