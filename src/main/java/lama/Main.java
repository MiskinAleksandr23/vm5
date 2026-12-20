package lama;

import java.io.File;
import java.io.IOException;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;

public final class Main {
    private static void usage() {
        System.err.println("Usage: lama [--trace-compilation] [--engine.Option=value] source.lama");
    }

    public static void main(String[] args) {
        if (args.length == 1 && (args[0].equals("-h") || args[0].equals("--help"))) {
            usage();
            return;
        }
        Context.Builder builder = Context.newBuilder("lama").allowExperimentalOptions(true);
        for (int i = 0; i < args.length - 1; i++) {
            String arg = args[i];
            if (arg.equals("--trace-compilation")) {
                builder.option("engine.TraceCompilation", "true");
            } else if (arg.startsWith("--engine.") && arg.contains("=")) {
                int equals = arg.indexOf('=');
                builder.option(arg.substring(2, equals), arg.substring(equals + 1));
            } else {
                usage();
                System.exit(2);
            }
        }
        if (args.length == 0 || args[args.length - 1].startsWith("-")) {
            usage();
            System.exit(2);
        }
        File file = new File(args[args.length - 1]);
        try (Context context = builder.build()) {
            context.eval(Source.newBuilder("lama", file).build());
        } catch (PolyglotException ex) {
            if (ex.isInternalError()) ex.printStackTrace(System.err);
            else System.err.println(file + ": " + ex.getMessage());
            System.exit(1);
        } catch (IllegalArgumentException | IOException ex) {
            System.err.println(ex.getMessage());
            System.exit(1);
        }
    }
}
