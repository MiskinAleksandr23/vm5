package lama;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.TruffleLanguage;

@TruffleLanguage.Registration(id = "lama", name = "Lama", version = "1.0")
public final class LamaLanguage extends TruffleLanguage<LamaContext> {
    private static final ContextReference<LamaContext> CONTEXT = ContextReference.create(LamaLanguage.class);

    @Override
    protected LamaContext createContext(Env env) {
        return new LamaContext(env);
    }

    @Override
    protected CallTarget parse(ParsingRequest request) {
        var source = request.getSource();
        var program = Frontend.parse(source.getCharacters().toString(), source.getName());
        return AstCompiler.compile(this, CONTEXT.get(null), program);
    }
}
