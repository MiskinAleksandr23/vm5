grammar Lama;

program : ('import' UIDENT ';')? scope EOF ;
scope   : declaration* expression? ;

declaration
    : 'fun' LIDENT parameters '{' scope '}'                  # functionDeclaration
    | infixKind operator placement operator
      parameters '{' scope '}'                               # infixDeclaration
    | 'var' variableItem (',' variableItem)* ';'             # variableDeclaration
    ;

variableItem : LIDENT ('=' basic)? ;
infixKind    : 'infix' | 'infixl' | 'infixr' ;
placement    : 'before' | 'after' | 'at' ;
parameters   : '(' patternList? ')' ;
patternList  : pattern (',' pattern)* ;
arguments    : expression (',' expression)* ;

expression         : letExpression | sequenceExpression ;
letExpression      : 'let' pattern '=' expression 'in' expression ;
sequenceExpression : basic (';' basic)* (';' letExpression)? ;

basic   : primary (operator primary)* ;
primary : minus='-'? atom postfix* ;

postfix
    : '[' expression ']'               # indexPostfix
    | '(' arguments? ')'               # callPostfix
    | '.' LIDENT ('(' arguments ')')?  # memberPostfix
    ;

atom
    : NUMBER                                              # numberAtom
    | STRING                                              # stringAtom
    | CHAR                                                # characterAtom
    | 'true'                                              # trueAtom
    | 'false'                                             # falseAtom
    | LIDENT                                              # variableAtom
    | UIDENT ('(' arguments? ')')?                        # sexpAtom
    | '[' arguments? ']'                                  # arrayAtom
    | '{' arguments? '}'                                  # listAtom
    | '(' scope ')'                                       # scopeAtom
    | 'fun' parameters '{' scope '}'                      # lambdaAtom
    | 'infix' operator                                    # operatorAtom
    | 'skip'                                              # skipAtom
    | 'if' expression 'then' scope
      ('elif' expression 'then' scope)*
      ('else' otherwise=scope)? 'fi'                      # ifAtom
    | 'while' expression 'do' scope 'od'                  # whileAtom
    | 'for' scope ',' expression ',' expression
      'do' scope 'od'                                     # forAtom
    | 'do' scope 'while' expression 'od'                  # doWhileAtom
    | 'case' expression 'of' branch ('|' branch)* 'esac'  # caseAtom
    | 'eta' basic                                         # etaAtom
    ;

branch  : pattern '->' scope ;
pattern : patternPrimary (':' pattern)? ;

patternPrimary
    : '_'                             # wildcardPattern
    | LIDENT ('@' pattern)?           # namedPattern
    | '-'? NUMBER                     # numberPattern
    | STRING                          # stringPattern
    | CHAR                            # characterPattern
    | 'true'                          # truePattern
    | 'false'                         # falsePattern
    | UIDENT ('(' patternList? ')')?  # sexpPattern
    | '[' patternList? ']'            # arrayPattern
    | '{' patternList? '}'            # listPattern
    | '#' patternType                 # typePattern
    | '(' pattern ')'                 # parenthesizedPattern
    ;

patternType : 'box' | 'val' | 'str' | 'sexp' | 'array' | 'fun' ;

operator : OP | ':=' | ':' | '=' | '-' | '|' ;

NUMBER: [0-9]+;
LIDENT: [a-z] [a-zA-Z0-9_']*;
UIDENT: [A-Z] [a-zA-Z0-9_']*;
STRING: '"' ('""' | ~'"')* '"';
CHAR: '\'' ('\'\'' | '\\n' | '\\t' | ~'\'') '\'';
LINE_COMMENT: '--' ~[\r\n]* -> skip;
COMMENT: '(*' (COMMENT | .)*? '*)' -> skip;
OP: [!%&*+/:<=>?^|~$]+;
WS: [ \t\r\n]+ -> skip;
