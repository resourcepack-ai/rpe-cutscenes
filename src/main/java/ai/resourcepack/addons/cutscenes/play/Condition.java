package ai.resourcepack.addons.cutscenes.play;

import java.util.Locale;

/**
 * A branch's condition: what a {@code branch} event tests to choose its marker.
 *
 * <pre>
 *   perm:vip.gold                     the viewer has a permission
 *   tag:met_the_king                  the viewer carries a scoreboard tag
 *   seen:intro                        the viewer has watched a scene to the end
 *   world:world_nether                the viewer is in a world
 *   holding:minecraft:diamond         what the viewer holds (a content id or a vanilla item)
 *   %vault_eco_balance% >= 100        a comparison: == != &gt;= &lt;= &gt; &lt; contains
 *   %player_level% > 10 &amp;&amp; !tag:done   joined with &amp;&amp; and ||, ! to negate, ( ) to group
 * </pre>
 *
 * <p>Both sides of a comparison have their placeholders filled first; two
 * numbers compare as numbers, anything else as text (== and != ignore case,
 * {@code contains} too). A value standing alone is true when it reads
 * {@code true}, {@code yes} or a number other than 0. Anything that does not
 * parse is false, never an error: a scene keeps playing.
 *
 * <p>Pure: what it knows about the viewer comes through {@link Facts}.
 */
public final class Condition {

    /** What a condition can ask about the viewer it is tested for. */
    public interface Facts {
        /** A prefixed test: {@code perm}, {@code tag}, {@code seen}, {@code world} or {@code holding}. */
        boolean has(String kind, String arg);

        /** Text with the viewer's placeholders filled. */
        String fill(String text);
    }

    private static final String[] OPS = {">=", "<=", "==", "!=", ">", "<"};
    private static final String[] PREFIXES = {"perm", "tag", "seen", "world", "holding"};

    private final String src;
    private final Facts facts;
    private int pos;

    private Condition(String src, Facts facts) {
        this.src = src;
        this.facts = facts;
    }

    /** Whether {@code expression} holds; false for an empty or broken one. */
    public static boolean test(String expression, Facts facts) {
        if (expression == null || expression.isBlank()) return false;
        try {
            Condition c = new Condition(expression, facts);
            boolean v = c.or();
            c.ws();
            return c.pos >= c.src.length() && v;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean or() {
        boolean v = and();
        while (true) {
            ws();
            if (!src.startsWith("||", pos)) return v;
            pos += 2;
            boolean r = and();
            v = v || r;
        }
    }

    private boolean and() {
        boolean v = unary();
        while (true) {
            ws();
            if (!src.startsWith("&&", pos)) return v;
            pos += 2;
            boolean r = unary();
            v = v && r;
        }
    }

    private boolean unary() {
        ws();
        if (pos >= src.length()) throw new IllegalArgumentException("ends early");
        char c = src.charAt(pos);
        if (c == '!' && !src.startsWith("!=", pos)) {
            pos++;
            return !unary();
        }
        if (c == '(') {
            pos++;
            boolean v = or();
            ws();
            if (pos >= src.length() || src.charAt(pos) != ')') throw new IllegalArgumentException("unclosed");
            pos++;
            return v;
        }
        return atom(readAtom());
    }

    /** Up to the next &&, || or unmatched ) at this level. Brackets inside a placeholder are its own. */
    private String readAtom() {
        int start = pos;
        int depth = 0;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (depth == 0 && (src.startsWith("&&", pos) || src.startsWith("||", pos))) break;
            if (c == '(') depth++;
            if (c == ')') {
                if (depth == 0) break;
                depth--;
            }
            pos++;
        }
        String atom = src.substring(start, pos).trim();
        if (atom.isEmpty()) throw new IllegalArgumentException("empty");
        return atom;
    }

    private boolean atom(String atom) {
        String lower = atom.toLowerCase(Locale.ROOT);
        int containsAt = lower.indexOf(" contains ");
        if (containsAt > 0) {
            String a = value(atom.substring(0, containsAt));
            String b = value(atom.substring(containsAt + " contains ".length()));
            return a.toLowerCase(Locale.ROOT).contains(b.toLowerCase(Locale.ROOT));
        }
        for (String op : OPS) {
            int at = indexOfOp(atom, op);
            if (at > 0) {
                String a = value(atom.substring(0, at));
                String b = value(atom.substring(at + op.length()));
                return compare(a, b, op);
            }
        }
        for (String p : PREFIXES) {
            if (lower.startsWith(p + ":")) return facts.has(p, facts.fill(atom.substring(p.length() + 1).trim()));
        }
        return truthy(value(atom));
    }

    /** The first place {@code op} stands as an operator (a {@code >} that is not the start of {@code >=}). */
    private static int indexOfOp(String atom, String op) {
        int from = 0;
        while (true) {
            int at = atom.indexOf(op, from);
            if (at < 0) return -1;
            boolean partOfLonger = op.length() == 1 && at + 1 < atom.length() && atom.charAt(at + 1) == '=';
            boolean afterBang = op.equals("=") && at > 0 && atom.charAt(at - 1) == '!';
            if (!partOfLonger && !afterBang) return at;
            from = at + 1;
        }
    }

    private String value(String raw) {
        String v = raw.trim();
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            v = v.substring(1, v.length() - 1);
        }
        return facts.fill(v).trim();
    }

    static boolean compare(String a, String b, String op) {
        Double x = number(a);
        Double y = number(b);
        if (x != null && y != null) {
            return switch (op) {
                case ">=" -> x >= y;
                case "<=" -> x <= y;
                case ">" -> x > y;
                case "<" -> x < y;
                case "==" -> x.doubleValue() == y.doubleValue();
                case "!=" -> x.doubleValue() != y.doubleValue();
                default -> false;
            };
        }
        return switch (op) {
            case "==" -> a.equalsIgnoreCase(b);
            case "!=" -> !a.equalsIgnoreCase(b);
            default -> false;
        };
    }

    static Double number(String s) {
        String t = s.replace(",", "").trim();
        if (t.isEmpty()) return null;
        try {
            double d = Double.parseDouble(t);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean truthy(String v) {
        if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("yes")) return true;
        Double n = number(v);
        return n != null && n != 0;
    }

    private void ws() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
    }
}
