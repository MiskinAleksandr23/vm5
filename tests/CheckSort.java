import java.nio.file.Files;
import java.nio.file.Path;
import org.graalvm.polyglot.Context;

class CheckSort {
    public static void main(String[] args) throws Exception {
        Path source = Path.of(args.length == 0 ? "examples/Sort.lama" : args[0]);
        String program = """
                var xs = (
                %s
                ), expected = 1, ok = true;

                while ok && expected <= 10000 do
                  case xs of
                    x : tail -> ok := x == expected; xs := tail; expected := expected + 1
                  | _ -> ok := false
                  esac
                od;
                ok && xs == 0
                """.formatted(Files.readString(source));

        try (Context context = Context.newBuilder("lama").allowExperimentalOptions(true)
                .option("engine.TraceCompilation", Boolean.toString(Boolean.getBoolean("lama.trace"))).build()) {
            if (context.eval("lama", program).asLong() != 1) throw new AssertionError("incorrect sorted list");
            System.out.println("Sort: 10000 elements in order");
        }
    }
}
