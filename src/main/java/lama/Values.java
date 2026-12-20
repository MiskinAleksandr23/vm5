package lama;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class Values {
    private Values() {}

    public static final Object EMPTY = new Object();
    public interface Callable {}

    public static final class Sexp {
        public final String tag;
        public final Object[] fields;
        public Sexp(String tag, Object[] fields) { this.tag = tag; this.fields = fields; }
        boolean isCons() { return tag.equals("cons") && fields.length == 2; }
    }

    public static LamaException error(String message) { return new LamaException(message); }

    public static long normalize(long value) { return (value << 1) >> 1; }

    public static long integer(Object value) {
        if (value instanceof Long number) return number;
        throw error("int value expected");
    }

    public static boolean truth(Object value) { return integer(value) != 0; }
    public static long bool(boolean value) { return value ? 1L : 0L; }

    public static Object binary(String operator, Object left, Object right) {
        if (operator.equals("==")) {
            boolean equal = left instanceof Long ? left.equals(right) : left == right;
            return bool(equal);
        }

        long a = integer(left);
        long b = integer(right);
        return switch (operator) {
            case "+" -> normalize(a + b);
            case "-" -> normalize(a - b);
            case "*" -> normalize(a * b);
            case "/" -> normalize(a / nonzero(b));
            case "%" -> a % nonzero(b);
            case "<" -> bool(a < b);
            case "<=" -> bool(a <= b);
            case ">" -> bool(a > b);
            case ">=" -> bool(a >= b);
            case "!=" -> bool(a != b);
            case "&&" -> bool(a != 0 && b != 0);
            case "!!" -> bool(a != 0 || b != 0);
            default -> throw error("unknown operator " + operator);
        };
    }

    private static long nonzero(long value) {
        if (value == 0) throw error("division by zero");
        return value;
    }

    public static int length(Object value) {
        if (value instanceof StringBuilder text) return text.length();
        if (value instanceof Object[] array) return array.length;
        if (value instanceof Sexp sexp) return sexp.fields.length;
        throw error("container value expected");
    }

    private static int index(Object value, long index) {
        int size = length(value);
        if (index < 0 || index >= size) throw error("invalid index");
        return (int) index;
    }

    public static Object element(Object value, long rawIndex) {
        int index = index(value, rawIndex);
        if (value instanceof StringBuilder text) return (long) text.charAt(index);
        if (value instanceof Object[] array) return array[index];
        return ((Sexp) value).fields[index];
    }

    public static void setElement(Object value, long rawIndex, Object replacement) {
        int index = index(value, rawIndex);
        if (value instanceof StringBuilder text) {
            long character = integer(replacement);
            if (character < 0 || character > 255) throw error("invalid character");
            text.setCharAt(index, (char) character);
        } else if (value instanceof Object[] array) {
            array[index] = replacement;
        } else {
            ((Sexp) value).fields[index] = replacement;
        }
    }

    public static boolean matchesType(String name, Object value) {
        return switch (name) {
            case "val" -> value instanceof Long;
            case "box" -> !(value instanceof Long);
            case "str" -> value instanceof StringBuilder;
            case "array" -> value instanceof Object[];
            case "sexp" -> value instanceof Sexp;
            case "fun" -> value instanceof Callable;
            default -> throw error("unknown pattern " + name);
        };
    }

    public static StringBuilder render(Object value) {
        Renderer renderer = new Renderer();
        renderer.append(value);
        return renderer.out;
    }

    private static final class Renderer {
        final StringBuilder out = new StringBuilder();
        final Set<Object> active = Collections.newSetFromMap(new IdentityHashMap<>());

        void append(Object value) {
            if (value == EMPTY) out.append("<empty>");
            else if (value instanceof Long number) out.append(number);
            else if (value instanceof StringBuilder text) out.append('"').append(text).append('"');
            else if (value instanceof Callable) out.append("<closure>");
            else if (!active.add(value)) out.append("<cycle>");
            else {
                if (value instanceof Object[] array) appendFields(array, "[", "]");
                else if (value instanceof Sexp sexp) appendSexp(sexp);
                else out.append("<value>");
                active.remove(value);
            }
        }

        void appendSexp(Sexp sexp) {
            if (sexp.isCons()) {
                appendList(sexp);
                return;
            }
            out.append(sexp.tag);
            if (sexp.fields.length > 0) appendFields(sexp.fields, " (", ")");
        }

        void appendList(Sexp head) {
            Set<Sexp> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            out.append('{');
            Object current = head;
            while (current instanceof Sexp cell && cell.isCons()) {
                if (!visited.add(cell)) {
                    out.append("<cycle>");
                    break;
                }
                if (cell != head) out.append(", ");
                append(cell.fields[0]);
                current = cell.fields[1];
            }
            out.append('}');
        }

        void appendFields(Object[] fields, String start, String end) {
            out.append(start);
            for (int i = 0; i < fields.length; i++) {
                if (i > 0) out.append(", ");
                append(fields[i]);
            }
            out.append(end);
        }
    }
}
