package lama;

import lama.antlr.LamaBaseVisitor;
import lama.antlr.LamaLexer;
import lama.antlr.LamaParser;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static lama.Syntax.*;

public final class Frontend extends LamaBaseVisitor<Expr> {
    private enum Associativity { LEFT, RIGHT, NONE }
    private record Operation(String symbol, int precedence, Associativity associativity, boolean builtin) {}

    private final String sourceName;
    private Map<String, Operation> operatorTable = new HashMap<>();
    private int temporary;

    private Frontend(String sourceName) {
        this.sourceName = sourceName;
        level(0, Associativity.RIGHT, ":=");
        level(1, Associativity.RIGHT, ":");
        level(2, Associativity.LEFT, "!!");
        level(3, Associativity.LEFT, "&&");
        level(4, Associativity.NONE, "==", "!=", "<=", "<", ">=", ">");
        level(5, Associativity.LEFT, "+", "-");
        level(6, Associativity.LEFT, "*", "/", "%");
    }

    public static Scope parse(String text, String sourceName) {
        Frontend frontend = new Frontend(sourceName);
        var program = frontend.parser(text).program();
        if (program.UIDENT() != null && !program.UIDENT().getText().equals("Std")) {
            throw frontend.error(program.start, "unsupported import");
        }
        return frontend.scope(program.scope());
    }

    private LamaParser parser(String text) {
        BaseErrorListener errors = new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line,
                                    int column, String message, RecognitionException exception) {
                String reason = symbol instanceof Token token ? "unexpected token " + token.getText() : "invalid character";
                throw new LamaException(sourceName + ":" + line + ":" + (column + 1) + ": " + reason, exception);
            }
        };
        LamaLexer lexer = new LamaLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        lexer.addErrorListener(errors);

        LamaParser parser = new LamaParser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(errors);
        return parser;
    }

    private LamaException error(Token location, String message) {
        int column = location.getCharPositionInLine() + 1;
        return new LamaException(sourceName + ":" + location.getLine() + ":" + column + ": " + message);
    }

    private Scope scope(LamaParser.ScopeContext context) {
        Map<String, Operation> outer = operatorTable;
        List<Decl> items = new ArrayList<>();
        for (var declaration : context.declaration()) {
            switch (declaration) {
                case LamaParser.VariableDeclarationContext vars -> variables(vars, items);
                case LamaParser.FunctionDeclarationContext fn -> items.add(function(fn));
                case LamaParser.InfixDeclarationContext op -> items.add(infix(op));
                default -> throw error(declaration.start, "unknown declaration");
            }
        }
        Expr body = context.expression() == null ? new Skip() : visit(context.expression());
        operatorTable = outer;
        return new Scope(List.copyOf(items), body);
    }

    private void variables(LamaParser.VariableDeclarationContext context, List<Decl> items) {
        for (var item : context.variableItem()) {
            Expr initial = item.basic() == null ? null : visit(item.basic());
            items.add(new VariableDecl(item.LIDENT().getText(), initial));
        }
    }

    private FunctionDecl function(LamaParser.FunctionDeclarationContext context) {
        Lambda fn = lambda(context.parameters(), scope(context.scope()));
        return new FunctionDecl(context.LIDENT().getText(), fn.parameters(), fn.body());
    }

    private FunctionDecl infix(LamaParser.InfixDeclarationContext context) {
        Associativity associativity = switch (context.infixKind().getText()) {
            case "infixl" -> Associativity.LEFT;
            case "infixr" -> Associativity.RIGHT;
            default -> Associativity.NONE;
        };
        String symbol = context.operator(0).getText();
        String placement = context.placement().getText();
        if (placement.equals("at") && associativity != Associativity.NONE) {
            throw error(context.start, "cannot override associativity");
        }
        Operation anchor = operation(context.operator(1).getText(), context.start);
        int priority = anchor.precedence() + (placement.equals("after") ? 1 : 0);
        operatorTable = new HashMap<>(operatorTable);
        if (placement.equals("at")) {
            associativity = anchor.associativity();
        } else {
            operatorTable.replaceAll((name, op) -> op.precedence() < priority ? op
                    : new Operation(name, op.precedence() + 1, op.associativity(), op.builtin()));
        }
        operatorTable.put(symbol, new Operation(symbol, priority, associativity, false));

        Lambda fn = lambda(context.parameters(), scope(context.scope()));
        if (fn.parameters().size() != 2) throw error(context.start, "two parameters required");
        return new FunctionDecl(symbol, fn.parameters(), fn.body());
    }

    private Lambda lambda(LamaParser.ParametersContext context, Expr body) {
        List<String> names = new ArrayList<>();
        for (Pattern pattern : patterns(context.patternList()).reversed()) {
            if (pattern instanceof NamedPattern named && named.pattern() instanceof Wildcard) {
                names.add(named.name());
            } else {
                String name = temporary();
                names.add(name);
                body = new Match(new Variable(name), List.of(new Branch(pattern, body)));
            }
        }
        return new Lambda(List.copyOf(names.reversed()), body);
    }

    private String temporary() { return "__temporary_" + temporary++; }

    @Override public Expr visitSequenceExpression(LamaParser.SequenceExpressionContext context) {
        List<Expr> expressions = new ArrayList<>();
        for (var item : context.basic()) expressions.add(visit(item));
        if (context.letExpression() != null) expressions.add(visit(context.letExpression()));
        return expressions.size() == 1 ? expressions.getFirst() : new Sequence(List.copyOf(expressions));
    }

    @Override public Expr visitLetExpression(LamaParser.LetExpressionContext context) {
        return new Match(visit(context.expression(0)), List.of(new Branch(pattern(context.pattern()), visit(context.expression(1)))));
    }

    private void level(int precedence, Associativity associativity, String... symbols) {
        for (String symbol : symbols) {
            operatorTable.put(symbol, new Operation(symbol, precedence, associativity, true));
        }
    }

    private Operation operation(String symbol, Token location) {
        Operation op = operatorTable.get(symbol);
        if (op == null) throw error(location, "unknown operator " + symbol);
        return op;
    }

    @Override public Expr visitBasic(LamaParser.BasicContext context) {
        var terms = context.primary();
        if (terms.size() == 1) return visit(terms.getFirst());

        var infixes = context.operator();
        List<Expr> operands = new ArrayList<>();
        List<Operation> operators = new ArrayList<>();
        operands.add(visit(terms.getFirst()));
        for (int i = 0; i < infixes.size(); i++) {
            var current = infixes.get(i);
            Operation next = operation(current.getText(), current.start);
            while (!operators.isEmpty() && shouldReduce(operators.getLast(), next, current.start)) {
                reduce(operands, operators.removeLast());
            }
            operators.add(next);
            operands.add(visit(terms.get(i + 1)));
        }
        while (!operators.isEmpty()) reduce(operands, operators.removeLast());
        return operands.getFirst();
    }

    private boolean shouldReduce(Operation top, Operation next, Token location) {
        if (top.precedence() != next.precedence()) return top.precedence() > next.precedence();
        return switch (next.associativity()) {
            case LEFT -> true;
            case RIGHT -> false;
            case NONE -> throw error(location, "parentheses required");
        };
    }

    private static void reduce(List<Expr> operands, Operation op) {
        Expr right = operands.removeLast();
        Expr left = operands.removeLast();
        if (!op.builtin()) {
            operands.add(new Call(new Variable(op.symbol()), List.of(left, right)));
            return;
        }
        operands.add(switch (op.symbol()) {
            case ":=" -> new Assign(left, right);
            case ":" -> new SexpLiteral("cons", List.of(left, right));
            default -> new Binary(op.symbol(), left, right);
        });
    }

    @Override public Expr visitPrimary(LamaParser.PrimaryContext context) {
        Expr result = visit(context.atom());
        for (var postfix : context.postfix()) {
            switch (postfix) {
                case LamaParser.IndexPostfixContext index -> result = new Element(result, visit(index.expression()));
                case LamaParser.CallPostfixContext call -> result = new Call(result, arguments(call.arguments()));
                case LamaParser.MemberPostfixContext member -> {
                    List<Expr> args = new ArrayList<>();
                    args.add(result);
                    args.addAll(arguments(member.arguments()));
                    result = new Call(new Variable(member.LIDENT().getText()), List.copyOf(args));
                }
                default -> throw error(postfix.start, "unknown postfix");
            }
        }
        return context.minus == null ? result : new Binary("-", new NumberLiteral(0), result);
    }

    private List<Expr> arguments(LamaParser.ArgumentsContext context) {
        return context == null ? List.of() : context.expression().stream().map(this::visit).toList();
    }

    @Override public Expr visitNumberAtom(LamaParser.NumberAtomContext context) { return new NumberLiteral(number(context.NUMBER().getText(), context.start)); }
    @Override public Expr visitStringAtom(LamaParser.StringAtomContext context) { return new StringLiteral(quoted(context.STRING().getText())); }
    @Override public Expr visitCharacterAtom(LamaParser.CharacterAtomContext context) { return new NumberLiteral(character(context.CHAR().getText(), context.start)); }
    @Override public Expr visitTrueAtom(LamaParser.TrueAtomContext context) { return new NumberLiteral(1); }
    @Override public Expr visitFalseAtom(LamaParser.FalseAtomContext context) { return new NumberLiteral(0); }
    @Override public Expr visitVariableAtom(LamaParser.VariableAtomContext context) { return new Variable(context.LIDENT().getText()); }
    @Override public Expr visitSexpAtom(LamaParser.SexpAtomContext context) { return new SexpLiteral(context.UIDENT().getText(), arguments(context.arguments())); }
    @Override public Expr visitArrayAtom(LamaParser.ArrayAtomContext context) { return new ArrayLiteral(arguments(context.arguments())); }
    @Override public Expr visitListAtom(LamaParser.ListAtomContext context) {
        List<Expr> items = arguments(context.arguments());
        Expr result = new NumberLiteral(0);
        for (int i = items.size() - 1; i >= 0; i--) result = new SexpLiteral("cons", List.of(items.get(i), result));
        return result;
    }
    @Override public Expr visitScopeAtom(LamaParser.ScopeAtomContext context) { return scope(context.scope()); }
    @Override public Expr visitLambdaAtom(LamaParser.LambdaAtomContext context) {
        return lambda(context.parameters(), scope(context.scope()));
    }
    @Override public Expr visitOperatorAtom(LamaParser.OperatorAtomContext context) {
        return new Variable(context.operator().getText());
    }
    @Override public Expr visitSkipAtom(LamaParser.SkipAtomContext context) { return new Skip(); }
    @Override public Expr visitIfAtom(LamaParser.IfAtomContext context) {
        int conditions = context.expression().size();
        Expr result = context.otherwise == null ? new Skip() : scope(context.otherwise);
        for (int i = conditions - 1; i >= 0; i--) result = new Conditional(visit(context.expression(i)), scope(context.scope(i)), result);
        return result;
    }
    @Override public Expr visitWhileAtom(LamaParser.WhileAtomContext context) { return new While(visit(context.expression()), scope(context.scope())); }
    @Override public Expr visitForAtom(LamaParser.ForAtomContext context) {
        Scope initialize = scope(context.scope(0));
        Expr loop = new While(visit(context.expression(0)), new Sequence(List.of(scope(context.scope(1)), visit(context.expression(1)))));
        return new Scope(initialize.declarations(), new Sequence(List.of(initialize.body(), loop)));
    }
    @Override public Expr visitDoWhileAtom(LamaParser.DoWhileAtomContext context) {
        Scope body = scope(context.scope());
        List<Decl> declarations = new ArrayList<>();
        List<Expr> sequence = new ArrayList<>();
        for (Decl declaration : body.declarations()) {
            if (declaration instanceof VariableDecl variable && variable.initializer() != null) {
                declarations.add(new VariableDecl(variable.name(), null));
                sequence.add(new Assign(new Variable(variable.name()), variable.initializer()));
            } else declarations.add(declaration);
        }
        sequence.add(body.body());
        return new Scope(List.copyOf(declarations), new DoWhile(new Sequence(List.copyOf(sequence)), visit(context.expression())));
    }
    @Override public Expr visitCaseAtom(LamaParser.CaseAtomContext context) {
        List<Branch> branches = context.branch().stream().map(branch -> new Branch(pattern(branch.pattern()), scope(branch.scope()))).toList();
        return new Match(visit(context.expression()), branches);
    }
    @Override public Expr visitEtaAtom(LamaParser.EtaAtomContext context) {
        String argument = temporary();
        return new Lambda(List.of(argument), new Call(visit(context.basic()), List.of(new Variable(argument))));
    }

    private List<Pattern> patterns(LamaParser.PatternListContext context) {
        return context == null ? List.of() : context.pattern().stream().map(this::pattern).toList();
    }
    private Pattern pattern(LamaParser.PatternContext context) {
        Pattern result = patternPrimary(context.patternPrimary());
        return context.pattern() == null ? result : new SexpPattern("cons", List.of(result, pattern(context.pattern())));
    }
    private Pattern patternPrimary(LamaParser.PatternPrimaryContext context) {
        if (context instanceof LamaParser.WildcardPatternContext) return new Wildcard();
        if (context instanceof LamaParser.NamedPatternContext named) return new NamedPattern(named.LIDENT().getText(), named.pattern() == null ? new Wildcard() : pattern(named.pattern()));
        if (context instanceof LamaParser.NumberPatternContext number) return new NumberPattern(number(number.getText(), number.start));
        if (context instanceof LamaParser.StringPatternContext string) return new StringPattern(quoted(string.STRING().getText()));
        if (context instanceof LamaParser.CharacterPatternContext character) return new NumberPattern(character(character.CHAR().getText(), character.start));
        if (context instanceof LamaParser.TruePatternContext) return new NumberPattern(1);
        if (context instanceof LamaParser.FalsePatternContext) return new NumberPattern(0);
        if (context instanceof LamaParser.SexpPatternContext sexp) return new SexpPattern(sexp.UIDENT().getText(), patterns(sexp.patternList()));
        if (context instanceof LamaParser.ArrayPatternContext array) return new ArrayPattern(patterns(array.patternList()));
        if (context instanceof LamaParser.TypePatternContext type) return new TypePattern(type.patternType().getText());
        if (context instanceof LamaParser.ParenthesizedPatternContext group) return pattern(group.pattern());
        LamaParser.ListPatternContext list = (LamaParser.ListPatternContext) context;
        List<Pattern> items = patterns(list.patternList());
        Pattern result = new NumberPattern(0);
        for (int i = items.size() - 1; i >= 0; i--) result = new SexpPattern("cons", List.of(items.get(i), result));
        return result;
    }

    private long number(String number, Token location) {
        try {
            long value = Long.parseLong(number);
            if (value < -(1L << 62) || value >= (1L << 62)) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException exception) {
            throw error(location, "integer overflow");
        }
    }

    private long character(String token, Token location) {
        String value = quoted(token);
        if (value.length() != 1 || value.charAt(0) > 127) {
            throw error(location, "single byte required");
        }
        return value.charAt(0);
    }

    private static String quoted(String token) {
        String quote = token.substring(0, 1);
        return token.substring(1, token.length() - 1)
                .replace(quote + quote, quote)
                .replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r");
    }
}
