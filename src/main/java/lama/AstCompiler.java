package lama;

import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RepeatingNode;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.profiles.ConditionProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AstCompiler {
    private static final Object[] NO_CAPTURES = {};

    private final LamaLanguage language;
    private final LamaContext io;
    private final List<Function> functions = new ArrayList<>();
    private final List<MakeClosure> closures = new ArrayList<>();

    private AstCompiler(LamaLanguage language, LamaContext io) {
        this.language = language;
        this.io = io;
    }

    private static final class Cell {
        Object value = 0L;
    }

    private record Closure(Function function, Object[] captured) implements Values.Callable {}

    static RootCallTarget compile(LamaLanguage language, LamaContext io, Syntax.Scope program) {
        AstCompiler compiler = new AstCompiler(language, io);
        Function entry = compiler.newFunction("<main>", List.of());
        entry.body = compiler.compileScope(program, new Scope(null, entry), Use.OPTIONAL);
        compiler.finish(entry);
        return entry.target;
    }

    private enum Use { VALUE, TARGET, OPTIONAL }

    private interface Symbol {}
    private record Constant(Object value) implements Symbol {}
    private record Variable(Function owner, int slot, Cell global, boolean mutable) implements Symbol {
        static Variable newGlobal() { return new Variable(null, -1, new Cell(), true); }
    }

    private static final class Function implements Symbol {
        final String name;
        final List<String> parameters;
        final LinkedHashMap<Variable, Integer> captures = new LinkedHashMap<>();
        final FrameDescriptor.Builder frame = FrameDescriptor.newBuilder().defaultValue(0L);
        Expr body;
        @CompilerDirectives.CompilationFinal RootCallTarget target;

        Function(String name, List<String> parameters) {
            this.name = name;
            this.parameters = parameters;
        }

        Variable local(String name, boolean mutable) {
            int slot = frame.addSlot(FrameSlotKind.Object, name, null);
            return new Variable(this, slot, null, mutable);
        }

        Access access(Variable variable) {
            if (variable.global != null) return new Access(variable.global, -1, false);
            if (variable.owner == this) return new Access(null, variable.slot, false);
            int capture = captures.computeIfAbsent(variable, ignored -> captures.size());
            return new Access(null, capture, true);
        }

        void createTarget(LamaLanguage language, boolean entry) {
            target = new FunctionRoot(language, frame.build(), this, entry).getCallTarget();
        }
    }

    private static final class Scope {
        final Scope parent;
        final Function owner;
        final Map<String, Symbol> symbols = new LinkedHashMap<>();

        Scope(Scope parent, Function owner) {
            this.parent = parent;
            this.owner = owner;
        }

        Scope child() { return new Scope(this, owner); }

        Symbol find(String name) {
            Symbol found = symbols.get(name);
            if (found != null) return found;
            if (parent != null) return parent.find(name);
            Builtins builtin = Builtins.lookup(name);
            if (builtin != null) return new Constant(builtin);
            throw new LamaException("undefined name \"" + name + "\"");
        }

        void declare(String name, Symbol symbol) {
            if (symbols.putIfAbsent(name, symbol) != null) throw new LamaException("duplicate declaration \"" + name + "\"");
        }
    }

    private Function newFunction(String name, List<String> parameters) {
        Function function = new Function(name, parameters);
        functions.add(function);
        return function;
    }

    private Expr compileScope(Syntax.Scope block, Scope scope, Use use) {
        for (Syntax.Decl decl : block.declarations()) {
            String name = decl.name();
            Symbol symbol;
            if (decl instanceof Syntax.FunctionDecl fn) symbol = newFunction(name, fn.parameters());
            else symbol = scope.parent == null ? Variable.newGlobal() : scope.owner.local(name, true);
            scope.declare(name, symbol);
        }

        List<Expr> body = new ArrayList<>();
        for (Syntax.Decl decl : block.declarations()) {
            Symbol symbol = scope.symbols.get(decl.name());
            if (decl instanceof Syntax.FunctionDecl fn) {
                compileFunction((Function) symbol, scope, fn.body());
            } else if (decl instanceof Syntax.VariableDecl variable) {
                Expr initial = variable.initializer() == null ? new Literal(0L) : value(variable.initializer(), scope);
                Access target = scope.owner.access((Variable) symbol);
                body.add(new Assign(new Literal(target), initial));
            }
        }
        body.add(expression(block.body(), scope, use));
        return sequence(body);
    }

    private void compileFunction(Function function, Scope enclosing, Syntax.Expr body) {
        Scope scope = new Scope(enclosing, function);
        for (String name : function.parameters) {
            scope.declare(name, function.local(name, true));
        }
        function.body = expression(body, scope, Use.OPTIONAL);
    }

    private Expr expression(Syntax.Expr syntax, Scope scope, Use use) {
        checkUse(syntax, use);
        return switch (syntax) {
            case Syntax.NumberLiteral n -> new Literal(n.value());
            case Syntax.StringLiteral s -> new StringLiteral(s.value());
            case Syntax.Variable v -> compileName(v.name(), scope, use);
            case Syntax.ArrayLiteral array -> new Aggregate(null, values(array.elements(), scope));
            case Syntax.SexpLiteral sexp -> new Aggregate(sexp.tag(), values(sexp.fields(), scope));
            case Syntax.Element elem -> new Element(value(elem.object(), scope),
                    value(elem.index(), scope), use == Use.TARGET);
            case Syntax.Binary op -> new Binary(op.operator(), value(op.left(), scope), value(op.right(), scope));
            case Syntax.Assign assign -> new Assign(expression(assign.target(), scope, Use.TARGET),
                    value(assign.value(), scope));
            case Syntax.Call call -> new Invoke(value(call.function(), scope), values(call.arguments(), scope), io);
            case Syntax.Lambda fn -> compileLambda(fn, scope);
            case Syntax.Scope block -> compileScope(block, scope.child(), use);
            case Syntax.Sequence seq -> compileSequence(seq.expressions(), scope, use);
            case Syntax.Match match -> compileMatch(match, scope, use);
            case Syntax.Conditional cond -> new If(value(cond.condition(), scope),
                    expression(cond.thenBranch(), scope, use), expression(cond.elseBranch(), scope, use));
            case Syntax.While loop -> new While(value(loop.condition(), scope),
                    expression(loop.body(), scope, Use.OPTIONAL), false);
            case Syntax.DoWhile loop -> new While(value(loop.condition(), scope),
                    expression(loop.body(), scope, Use.OPTIONAL), true);
            case Syntax.Skip ignored -> new Literal(0L);
            default -> throw new LamaException("unsupported syntax " + syntax.getClass().getSimpleName());
        };
    }

    private static void checkUse(Syntax.Expr syntax, Use use) {
        if (use == Use.TARGET && !canBeTarget(syntax)) throw new LamaException("invalid assignment target");
        if (use == Use.VALUE && (syntax instanceof Syntax.Skip
                || syntax instanceof Syntax.While || syntax instanceof Syntax.DoWhile)) {
            throw new LamaException("value required");
        }
    }

    private static boolean canBeTarget(Syntax.Expr syntax) {
        return syntax instanceof Syntax.Variable || syntax instanceof Syntax.Element
                || syntax instanceof Syntax.Scope || syntax instanceof Syntax.Sequence
                || syntax instanceof Syntax.Conditional || syntax instanceof Syntax.Match;
    }

    private Expr value(Syntax.Expr syntax, Scope scope) {
        return expression(syntax, scope, Use.VALUE);
    }

    private Expr[] values(List<Syntax.Expr> items, Scope scope) {
        Expr[] nodes = new Expr[items.size()];
        for (int i = 0; i < nodes.length; i++) nodes[i] = value(items.get(i), scope);
        return nodes;
    }

    private Expr compileName(String name, Scope scope, Use use) {
        Symbol symbol = scope.find(name);
        if (use == Use.TARGET) {
            if (symbol instanceof Variable variable && variable.mutable) {
                return new Literal(scope.owner.access(variable));
            }
            throw new LamaException("cannot assign \"" + name + "\"");
        }
        if (symbol instanceof Variable variable) return new Load(scope.owner.access(variable));
        if (symbol instanceof Constant constant) return new Literal(constant.value);
        return closure((Function) symbol, scope.owner);
    }

    private Expr compileLambda(Syntax.Lambda lambda, Scope scope) {
        Function function = newFunction("<lambda>", lambda.parameters());
        compileFunction(function, scope, lambda.body());
        return closure(function, scope.owner);
    }

    private MakeClosure closure(Function function, Function owner) {
        MakeClosure node = new MakeClosure(function, owner);
        closures.add(node);
        return node;
    }

    private Expr compileSequence(List<Syntax.Expr> items, Scope scope, Use use) {
        List<Expr> nodes = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Use itemUse = i == items.size() - 1 ? use : Use.OPTIONAL;
            nodes.add(expression(items.get(i), scope, itemUse));
        }
        return sequence(nodes);
    }

    private Expr compileMatch(Syntax.Match match, Scope scope, Use use) {
        List<MatchBranch> branches = new ArrayList<>();
        for (Syntax.Branch branch : match.branches()) {
            Scope bindings = scope.child();
            Pattern pattern = pattern(branch.pattern(), bindings);
            Expr body = expression(branch.body(), bindings, use);
            branches.add(new MatchBranch(pattern, body));
        }
        return new Match(value(match.value(), scope), branches.toArray(MatchBranch[]::new));
    }

    private Pattern pattern(Syntax.Pattern syntax, Scope scope) {
        return switch (syntax) {
            case Syntax.Wildcard ignored -> new AnyPattern();
            case Syntax.NumberPattern number -> new ConstantPattern(number.value());
            case Syntax.StringPattern string -> new ConstantPattern(string.value());
            case Syntax.TypePattern type -> new TypePattern(type.type());
            case Syntax.ArrayPattern array -> aggregatePattern(null, array.elements(), scope);
            case Syntax.SexpPattern sexp -> aggregatePattern(sexp.tag(), sexp.fields(), scope);
            case Syntax.NamedPattern named -> {
                Variable variable = scope.owner.local(named.name(), false);
                scope.declare(named.name(), variable);
                yield new BindPattern(scope.owner.access(variable), pattern(named.pattern(), scope));
            }
            default -> throw new LamaException("unknown pattern");
        };
    }

    private Pattern aggregatePattern(String tag, List<Syntax.Pattern> fields, Scope scope) {
        Pattern[] children = new Pattern[fields.size()];
        for (int i = 0; i < children.length; i++) children[i] = pattern(fields.get(i), scope);
        return new AggregatePattern(tag, children);
    }

    private void finish(Function entry) {
        resolveCaptures();
        for (MakeClosure closure : closures) closure.prepare();
        for (Function function : functions) function.createTarget(language, function == entry);
    }

    private void resolveCaptures() {
        boolean changed;
        do {
            changed = false;
            for (MakeClosure closure : closures) {
                Function owner = closure.owner;
                int before = owner.captures.size();
                for (Variable variable : closure.function.captures.keySet()) owner.access(variable);
                if (owner.captures.size() != before) changed = true;
            }
        } while (changed);
    }

    private interface Location { void set(VirtualFrame frame, Object value); }
    private record Access(Cell global, int index, boolean capture) implements Location {
        Object get(VirtualFrame frame) {
            if (global != null) return global.value;
            if (capture) return ((Closure) frame.getArguments()[0]).captured[index];
            return frame.getObject(index);
        }
        @Override public void set(VirtualFrame frame, Object value) {
            if (global != null) global.value = value;
            else if (capture) ((Closure) frame.getArguments()[0]).captured[index] = value;
            else frame.setObject(index, value);
        }
    }
    private record ElementLocation(Object container, long index) implements Location {
        @Override public void set(VirtualFrame frame, Object value) { Values.setElement(container, index, value); }
    }

    private static Expr sequence(List<Expr> children) {
        if (children.isEmpty()) return new Literal(0L);
        if (children.size() == 1) return children.get(0);
        return new Sequence(children.toArray(Expr[]::new));
    }

    private static final class FunctionRoot extends RootNode {
        final Function function;
        final boolean entry;
        @Child Expr body;

        FunctionRoot(LamaLanguage language, FrameDescriptor descriptor, Function function, boolean entry) {
            super(language, descriptor);
            this.function = function;
            this.entry = entry;
            this.body = function.body;
        }

        @Override @ExplodeLoop public Object execute(VirtualFrame frame) {
            if (entry) return GuestResult.export(body.execute(frame));
            Object[] arguments = frame.getArguments();
            if (arguments.length != function.parameters.size() + 1) throw new LamaException("wrong arity: " + function.name);
            for (int i = 0; i < function.parameters.size(); i++) frame.setObject(i, arguments[i + 1]);
            return body.execute(frame);
        }
        @Override public String getName() { return function.name; }
        @Override public String toString() { return function.name; }
        @Override public boolean isCloningAllowed() { return true; }
    }

    private abstract static class Expr extends Node { abstract Object execute(VirtualFrame frame); }
    private static final class Literal extends Expr {
        final Object value;
        Literal(Object value) { this.value = value; }
        @Override Object execute(VirtualFrame frame) { return value; }
    }
    private static final class StringLiteral extends Expr {
        final String value;
        StringLiteral(String value) { this.value = value; }
        @Override Object execute(VirtualFrame frame) { return new StringBuilder(value); }
    }
    private static final class Load extends Expr {
        final Access access;
        Load(Access access) { this.access = access; }
        @Override Object execute(VirtualFrame frame) { return access.get(frame); }
    }
    private static final class Sequence extends Expr {
        @Children final Expr[] children;
        Sequence(Expr[] children) { this.children = children; }
        @Override @ExplodeLoop Object execute(VirtualFrame frame) {
            Object result = 0L;
            for (Expr child : children) result = child.execute(frame);
            return result;
        }
    }
    private static final class Aggregate extends Expr {
        final String tag;
        @Children final Expr[] fields;
        Aggregate(String tag, Expr[] fields) { this.tag = tag; this.fields = fields; }
        @Override @ExplodeLoop Object execute(VirtualFrame frame) {
            Object[] values = new Object[fields.length];
            for (int i = 0; i < fields.length; i++) values[i] = fields[i].execute(frame);
            return tag == null ? values : new Values.Sexp(tag, values);
        }
    }
    private static final class Binary extends Expr {
        final String operator;
        @Child Expr left;
        @Child Expr right;
        Binary(String operator, Expr left, Expr right) { this.operator = operator; this.left = left; this.right = right; }
        @Override Object execute(VirtualFrame frame) { return Values.binary(operator, left.execute(frame), right.execute(frame)); }
    }
    private static final class Element extends Expr {
        @Child Expr container;
        @Child Expr index;
        final boolean reference;
        Element(Expr container, Expr index, boolean reference) { this.container = container; this.index = index; this.reference = reference; }
        @Override Object execute(VirtualFrame frame) {
            Object object = container.execute(frame);
            long position = Values.integer(index.execute(frame));
            return reference ? new ElementLocation(object, position) : Values.element(object, position);
        }
    }
    private static final class Assign extends Expr {
        @Child Expr target;
        @Child Expr value;
        Assign(Expr target, Expr value) { this.target = target; this.value = value; }
        @Override Object execute(VirtualFrame frame) {
            Location location = (Location) target.execute(frame);
            Object result = value.execute(frame);
            location.set(frame, result);
            return result;
        }
    }
    private static final class If extends Expr {
        @Child Expr condition;
        @Child Expr thenBranch;
        @Child Expr elseBranch;
        final ConditionProfile profile = ConditionProfile.create();
        If(Expr condition, Expr thenBranch, Expr elseBranch) { this.condition = condition; this.thenBranch = thenBranch; this.elseBranch = elseBranch; }
        @Override Object execute(VirtualFrame frame) {
            return profile.profile(Values.truth(condition.execute(frame))) ? thenBranch.execute(frame) : elseBranch.execute(frame);
        }
    }
    private static final class While extends Expr {
        @Child LoopNode loop;
        While(Expr condition, Expr body, boolean postCondition) {
            loop = Truffle.getRuntime().createLoopNode(new Repeat(condition, body, postCondition));
        }
        @Override Object execute(VirtualFrame frame) { loop.execute(frame); return 0L; }
    }
    private static final class Repeat extends Node implements RepeatingNode {
        @Child Expr condition;
        @Child Expr body;
        final boolean postCondition;
        Repeat(Expr condition, Expr body, boolean postCondition) {
            this.condition = condition;
            this.body = body;
            this.postCondition = postCondition;
        }
        @Override public boolean executeRepeating(VirtualFrame frame) {
            if (!postCondition && !Values.truth(condition.execute(frame))) return false;
            body.execute(frame);
            return !postCondition || Values.truth(condition.execute(frame));
        }
    }
    private static final class MakeClosure extends Expr {
        final Function function;
        final Function owner;
        @CompilerDirectives.CompilationFinal(dimensions = 1) Access[] captures;
        MakeClosure(Function function, Function owner) { this.function = function; this.owner = owner; }
        void prepare() {
            captures = new Access[function.captures.size()];
            int index = 0;
            for (Variable variable : function.captures.keySet()) captures[index++] = owner.access(variable);
        }
        @Override @ExplodeLoop Object execute(VirtualFrame frame) {
            if (captures.length == 0) return new Closure(function, NO_CAPTURES);
            Object[] values = new Object[captures.length];
            for (int i = 0; i < captures.length; i++) values[i] = captures[i].get(frame);
            return new Closure(function, values);
        }
    }
    private static final class Invoke extends Expr {
        @Child Expr function;
        @Children final Expr[] arguments;
        @Child DirectCallNode direct;
        @Child IndirectCallNode indirect = IndirectCallNode.create();
        final LamaContext io;
        Invoke(Expr function, Expr[] arguments, LamaContext io) { this.function = function; this.arguments = arguments; this.io = io; }
        @Override @ExplodeLoop Object execute(VirtualFrame frame) {
            Object callee = function.execute(frame);
            int offset = callee instanceof Closure ? 1 : 0;
            Object[] values = new Object[arguments.length + offset];
            for (int i = 0; i < arguments.length; i++) values[i + offset] = arguments[i].execute(frame);

            if (callee instanceof Builtins builtin) return builtin.call(values, io);
            if (!(callee instanceof Closure closure)) throw new LamaException("function expected");
            values[0] = closure;
            RootCallTarget target = closure.function.target;
            if (direct == null) {
                CompilerDirectives.transferToInterpreterAndInvalidate();
                direct = insert(DirectCallNode.create(target));
            }
            return direct.getCallTarget() == target ? direct.call(values) : indirect.call(target, values);
        }
    }

    private abstract static class Pattern extends Node { abstract boolean matches(VirtualFrame frame, Object value); }
    private static final class AnyPattern extends Pattern {
        @Override boolean matches(VirtualFrame frame, Object value) { return true; }
    }
    private static final class BindPattern extends Pattern {
        final Access access;
        @Child Pattern nested;
        BindPattern(Access access, Pattern nested) { this.access = access; this.nested = nested; }
        @Override boolean matches(VirtualFrame frame, Object value) {
            if (!nested.matches(frame, value)) return false;
            access.set(frame, value);
            return true;
        }
    }
    private static final class ConstantPattern extends Pattern {
        final Object expected;
        ConstantPattern(Object expected) { this.expected = expected; }
        @Override boolean matches(VirtualFrame frame, Object value) {
            if (expected instanceof String text) return value instanceof StringBuilder s && text.contentEquals(s);
            return expected.equals(value);
        }
    }
    private static final class TypePattern extends Pattern {
        final String type;
        TypePattern(String type) { this.type = type; }
        @Override boolean matches(VirtualFrame frame, Object value) { return Values.matchesType(type, value); }
    }
    private static final class AggregatePattern extends Pattern {
        final String tag;
        @Children final Pattern[] children;
        AggregatePattern(String tag, Pattern[] children) { this.tag = tag; this.children = children; }
        @Override @ExplodeLoop boolean matches(VirtualFrame frame, Object value) {
            Object[] fields;
            if (tag == null) {
                if (!(value instanceof Object[] array)) return false;
                fields = array;
            } else {
                if (!(value instanceof Values.Sexp sexp) || !tag.equals(sexp.tag)) return false;
                fields = sexp.fields;
            }
            if (fields.length != children.length) return false;
            for (int i = 0; i < children.length; i++) if (!children[i].matches(frame, fields[i])) return false;
            return true;
        }
    }
    private static final class MatchBranch extends Node {
        @Child Pattern pattern;
        @Child Expr body;
        MatchBranch(Pattern pattern, Expr body) { this.pattern = pattern; this.body = body; }
    }
    private static final class Match extends Expr {
        @Child Expr value;
        @Children final MatchBranch[] branches;
        Match(Expr value, MatchBranch[] branches) { this.value = value; this.branches = branches; }
        @Override @ExplodeLoop Object execute(VirtualFrame frame) {
            Object subject = value.execute(frame);
            for (MatchBranch branch : branches) if (branch.pattern.matches(frame, subject)) return branch.body.execute(frame);
            throw new LamaException("pattern matching failed");
        }
    }
}
