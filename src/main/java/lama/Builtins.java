package lama;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import java.util.HashSet;
import java.util.NoSuchElementException;

enum Builtins implements Values.Callable {
    READ("read"), WRITE("write"), LENGTH("length"), STRING("string"), STRINGCAT("stringcat");

    private final String name;

    Builtins(String name) { this.name = name; }

    static Builtins lookup(String name) {
        for (Builtins builtin : values()) if (builtin.name.equals(name)) return builtin;
        return null;
    }

    @TruffleBoundary
    Object call(Object[] args, LamaContext io) {
        int arity = this == READ ? 0 : 1;
        if (args.length != arity) throw Values.error("wrong arity: " + name);
        return switch (this) {
            case READ -> {
                io.output().print("> ");
                io.output().flush();
                try {
                    yield Values.normalize(Long.parseLong(io.input().next()));
                } catch (NoSuchElementException e) {
                    throw Values.error("unexpected EOF");
                } catch (NumberFormatException e) {
                    throw Values.error("invalid integer");
                }
            }
            case WRITE -> {
                io.output().println(Values.integer(args[0]));
                yield Values.EMPTY;
            }
            case LENGTH -> (long) Values.length(args[0]);
            case STRING -> Values.render(args[0]);
            case STRINGCAT -> concatenate(args[0]);
        };
    }

    private static StringBuilder concatenate(Object list) {
        StringBuilder text = new StringBuilder();
        var seen = new HashSet<Values.Sexp>();
        while (list instanceof Values.Sexp cell && cell.isCons()) {
            if (!seen.add(cell)) throw Values.error("cyclic list");
            if (!(cell.fields[0] instanceof StringBuilder item)) throw Values.error("string expected");
            text.append(item);
            list = cell.fields[1];
        }
        if (!Long.valueOf(0).equals(list)) throw Values.error("list expected");
        return text;
    }
}
