package lama;

import java.util.List;

public final class Syntax {
    private Syntax() {}

    public interface Expr {}
    public record NumberLiteral(long value) implements Expr {}
    public record StringLiteral(String value) implements Expr {}
    public record Variable(String name) implements Expr {}
    public record ArrayLiteral(List<Expr> elements) implements Expr {}
    public record SexpLiteral(String tag, List<Expr> fields) implements Expr {}
    public record Binary(String operator, Expr left, Expr right) implements Expr {}
    public record Assign(Expr target, Expr value) implements Expr {}
    public record Element(Expr object, Expr index) implements Expr {}
    public record Call(Expr function, List<Expr> arguments) implements Expr {}
    public record Sequence(List<Expr> expressions) implements Expr {}
    public record Skip() implements Expr {}
    public record Conditional(Expr condition, Expr thenBranch, Expr elseBranch) implements Expr {}
    public record While(Expr condition, Expr body) implements Expr {}
    public record DoWhile(Expr body, Expr condition) implements Expr {}
    public record Match(Expr value, List<Branch> branches) implements Expr {}
    public record Branch(Pattern pattern, Expr body) {}
    public record Scope(List<Decl> declarations, Expr body) implements Expr {}
    public record Lambda(List<String> parameters, Expr body) implements Expr {}

    public interface Decl { String name(); }
    public record VariableDecl(String name, Expr initializer) implements Decl {}
    public record FunctionDecl(String name, List<String> parameters, Expr body) implements Decl {}

    public interface Pattern {}
    public record Wildcard() implements Pattern {}
    public record NamedPattern(String name, Pattern pattern) implements Pattern {}
    public record NumberPattern(long value) implements Pattern {}
    public record StringPattern(String value) implements Pattern {}
    public record ArrayPattern(List<Pattern> elements) implements Pattern {}
    public record SexpPattern(String tag, List<Pattern> fields) implements Pattern {}
    public record TypePattern(String type) implements Pattern {}
}
