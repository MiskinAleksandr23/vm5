package lama;

import com.oracle.truffle.api.TruffleLanguage;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

record LamaContext(Scanner input, PrintStream output) {
    LamaContext(TruffleLanguage.Env env) {
        this(new Scanner(env.in(), StandardCharsets.US_ASCII),
                new PrintStream(env.out(), true, StandardCharsets.US_ASCII));
    }
}
