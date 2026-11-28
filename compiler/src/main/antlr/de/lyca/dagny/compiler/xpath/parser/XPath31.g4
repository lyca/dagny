grammar XPath31;

@header {
package de.lyca.dagny.compiler.xpath.parser;
}

// --- Entry Point ---
xpath
    : expr EOF
    ;

sequenceTypeTop
    : sequenceType EOF
    ;

expr
    : exprSingle (COMMA exprSingle)*
    ;

exprSingle
    : forExpr
    | letExpr
    | quantExpr
    | ifExpr
    | orExpr
    ;

forExpr
    : FOR DOLLAR varName IN exprSingle (COMMA DOLLAR varName IN exprSingle)* RETURN exprSingle
    ;

letExpr
    : LET DOLLAR varName ASSIGN exprSingle (COMMA DOLLAR varName ASSIGN exprSingle)* RETURN exprSingle
    ;

quantExpr
    : (SOME | EVERY) DOLLAR varName IN exprSingle (COMMA DOLLAR varName IN exprSingle)* SATISFIES exprSingle
    ;

ifExpr
    : IF LPAREN expr RPAREN THEN exprSingle ELSE exprSingle
    ;

orExpr
    : andExpr (OR andExpr)*
    ;

andExpr
    : comparisonExpr (AND comparisonExpr)*
    ;

comparisonExpr
    : stringConcatExpr ((generalComp | valueComp | nodeComp) stringConcatExpr)?
    ;

singleType
    : eqName QUESTION?
    ;

generalComp
    : EQ | NE | LT | LE | GT | GE
    ;

valueComp
    : EQ_V | NE_V | LT_V | LE_V | GT_V | GE_V
    ;

nodeComp
    : IS | NODE_BEFORE | NODE_AFTER
    ;

stringConcatExpr
    : rangeExpr (CONCAT rangeExpr)*
    ;

rangeExpr
    : additiveExpr (TO additiveExpr)?
    ;

additiveExpr
    : multiplicativeExpr ((PLUS | MINUS) multiplicativeExpr)*
    ;

multiplicativeExpr
    : unionExpr ((STAR | DIV | IDIV | MOD) unionExpr)*
    ;

unionExpr
    : intersectExceptExpr ((UNION | PIPE) intersectExceptExpr)*
    ;

intersectExceptExpr
    : instanceOfExpr ((INTERSECT | EXCEPT) instanceOfExpr)*
    ;

instanceOfExpr
    : treatExpr (INSTANCE OF sequenceType)?
    ;

treatExpr
    : castableExpr (TREAT AS sequenceType)?
    ;

castableExpr
    : castExpr (CASTABLE AS singleType)?
    ;

castExpr
    : arrowExpr (CAST AS singleType)?
    ;

arrowExpr
    : unaryExpr (ARROW arrowFunctionCall)*
    ;

arrowFunctionCall
    : (eqName | varRef | parenthesizedExpr) argumentList
    ;

unaryExpr
    : (PLUS | MINUS)* valueExpr
    ;

valueExpr
    : simpleMapExpr
    ;

simpleMapExpr
    : pathExpr (BANG pathExpr)*
    ;

pathExpr
    : SLASH relativePathExpr?
    | SLASH_SLASH relativePathExpr
    | relativePathExpr
    ;

relativePathExpr
    : stepExpr ((SLASH | SLASH_SLASH) stepExpr)*
    ;

stepExpr
    : postfixExpr
    | axisStep
    ;

axisStep
    : (forwardStep | reverseStep) predicate*
    ;

forwardStep
    : forwardAxis nodeTest
    | abbrevForwardStep
    ;

abbrevForwardStep
    : AT nodeTest
    | nodeTest
    ;

forwardAxis
    : (CHILD | DESCENDANT | ATTRIBUTE | SELF | DESCENDANT_OR_SELF | FOLLOWING_SIBLING | FOLLOWING | NAMESPACE) COLON_COLON
    ;

reverseStep
    : reverseAxis nodeTest
    | abbrevReverseStep
    ;

abbrevReverseStep
    : DOT_DOT
    ;

reverseAxis
    : (PARENT | ANCESTOR | PRECEDING_SIBLING | PRECEDING | ANCESTOR_OR_SELF) COLON_COLON
    ;

nodeTest
    : kindTest
    | nameTest
    ;

nameTest
    : eqName
    | wildcard
    ;

wildcard
    : STAR
    | prefix COLON STAR
    | STAR COLON localPart
    | BRACED_URI_LITERAL STAR
    ;

kindTest
    : textTest
    | commentTest
    | piTest
    | anyKindTest
    | elementTest
    | attributeTest
    | schemaElementTest
    | schemaAttributeTest
    | documentTest
    | namespaceNodeTest
    ;

textTest
    : TEXT LPAREN RPAREN
    ;

commentTest
    : COMMENT LPAREN RPAREN
    ;

anyKindTest
    : NODE LPAREN RPAREN
    ;

piTest
    : PROCESSING_INSTRUCTION LPAREN (NCName | StringLiteral)? RPAREN
    ;

elementTest
    : ELEMENT LPAREN (elementNameOrWildcard (COMMA typeName QUESTION?)?)? RPAREN
    ;

attributeTest
    : ATTRIBUTE LPAREN (attribNameOrWildcard (COMMA typeName)?)? RPAREN
    ;

schemaElementTest
    : SCHEMA_ELEMENT LPAREN eqName RPAREN
    ;

schemaAttributeTest
    : SCHEMA_ATTRIBUTE LPAREN eqName RPAREN
    ;

documentTest
    : DOCUMENT_NODE LPAREN (elementTest | schemaElementTest)? RPAREN
    ;

namespaceNodeTest
    : NAMESPACE_NODE LPAREN RPAREN
    ;

elementNameOrWildcard
    : eqName | STAR
    ;

attribNameOrWildcard
    : eqName | STAR
    ;

typeName
    : eqName
    ;

// --- Sequence Types ---
sequenceType
    : EMPTY_SEQUENCE LPAREN RPAREN
    | itemType occurrenceIndicator?
    ;

occurrenceIndicator
    : QUESTION
    | STAR
    | PLUS
    ;

itemType
    : kindTest
    | ITEM LPAREN RPAREN
    | functionTest
    | MAP LPAREN (STAR | (atomicOrUnionType COMMA sequenceType)) RPAREN
    | ARRAY LPAREN (STAR | sequenceType) RPAREN
    | atomicOrUnionType
    | LPAREN itemType RPAREN
    ;

functionTest
    : anyFunctionTest
    | typedFunctionTest
    ;

anyFunctionTest
    : FUNCTION LPAREN STAR RPAREN
    ;

typedFunctionTest
    : FUNCTION LPAREN (sequenceType (COMMA sequenceType)*)? RPAREN AS sequenceType
    ;

atomicOrUnionType
    : eqName
    ;

postfixExpr
    : primaryExpr (predicate | argumentList | lookup)*
    ;

predicate
    : LBRACKET expr RBRACKET
    ;

primaryExpr
    : literal
    | varRef
    | parenthesizedExpr
    | contextItemExpr
    | functionItemExpr
    | functionCall
    | mapConstructor
    | arrayConstructor
    | unaryLookup
    ;

functionItemExpr
    : namedFunctionRef
    | inlineFunctionExpr
    ;

namedFunctionRef
    : eqName HASH IntegerLiteral
    ;

inlineFunctionExpr
    : FUNCTION LPAREN (param (COMMA param)*)? RPAREN (AS sequenceType)? enclosedExpr
    ;

param
    : DOLLAR eqName (AS sequenceType)?
    ;

enclosedExpr
    : LBRACE expr? RBRACE
    ;

literal
    : IntegerLiteral
    | DecimalLiteral
    | DoubleLiteral
    | StringLiteral
    ;

varRef
    : DOLLAR varName
    ;

varName
    : eqName
    ;

parenthesizedExpr
    : LPAREN expr? RPAREN
    ;

contextItemExpr
    : DOT
    ;

functionCall
    : functionEQName argumentList
    ;

functionEQName
    : prefixedName
    | BRACED_URI_LITERAL localPart
    | unprefixedFunctionName
    ;

unprefixedFunctionName
    : NCName
    | FOR | LET | SOME | EVERY | IN | RETURN | SATISFIES
    | THEN | ELSE | OR | AND | TO | DIV | IDIV | MOD
    | UNION | INTERSECT | EXCEPT | INSTANCE | OF | TREAT | AS | CASTABLE | CAST
    | EQ_V | NE_V | LT_V | LE_V | GT_V | GE_V | IS
    | CHILD | DESCENDANT | SELF | DESCENDANT_OR_SELF
    | FOLLOWING_SIBLING | FOLLOWING | NAMESPACE | PARENT | ANCESTOR
    | PRECEDING_SIBLING | PRECEDING | ANCESTOR_OR_SELF
    ;

argumentList
    : LPAREN (argument (COMMA argument)*)? RPAREN
    ;

argument
    : QUESTION
    | exprSingle
    ;

mapConstructor
    : MAP LBRACE (mapEntry (COMMA mapEntry)*)? RBRACE
    ;

mapEntry
    : exprSingle COLON exprSingle
    ;

arrayConstructor
    : LBRACKET (exprSingle (COMMA exprSingle)*)? RBRACKET
    | ARRAY LBRACE expr? RBRACE
    ;

lookup
    : QUESTION keySpecifier
    ;

unaryLookup
    : QUESTION keySpecifier
    ;

keySpecifier
    : localPart
    | IntegerLiteral
    | parenthesizedExpr
    | STAR
    ;

eqName
    : qName
    | BRACED_URI_LITERAL localPart
    ;

qName
    : prefixedName
    | unprefixedName
    ;

prefixedName
    : prefix COLON localPart
    ;

unprefixedName
    : localPart
    ;

prefix
    : NCName
    | FOR | LET | SOME | EVERY | IN | RETURN | SATISFIES
    | IF | THEN | ELSE | OR | AND | TO | DIV | IDIV | MOD
    | UNION | INTERSECT | EXCEPT | INSTANCE | OF | TREAT | AS | CASTABLE | CAST
    | MAP | ARRAY | FUNCTION
    | EMPTY_SEQUENCE | ITEM
    ;

localPart
    : NCName
    | FOR | LET | SOME | EVERY | IN | RETURN | SATISFIES
    | IF | THEN | ELSE | OR | AND | TO | DIV | IDIV | MOD
    | UNION | INTERSECT | EXCEPT | INSTANCE | OF | TREAT | AS | CASTABLE | CAST
    | MAP | ARRAY | FUNCTION
    | EQ_V | NE_V | LT_V | LE_V | GT_V | GE_V | IS
    | CHILD | DESCENDANT | ATTRIBUTE | SELF | DESCENDANT_OR_SELF
    | FOLLOWING_SIBLING | FOLLOWING | NAMESPACE | PARENT | ANCESTOR
    | PRECEDING_SIBLING | PRECEDING | ANCESTOR_OR_SELF
    | NODE | TEXT | COMMENT | PROCESSING_INSTRUCTION | ELEMENT | DOCUMENT_NODE
    | NAMESPACE_NODE | SCHEMA_ELEMENT | SCHEMA_ATTRIBUTE | SWITCH | TYPESWITCH
    | EMPTY_SEQUENCE | ITEM
    ;

// --- Lexer Rules ---

// Keywords
FOR: 'for';
LET: 'let';
SOME: 'some';
EVERY: 'every';
IN: 'in';
RETURN: 'return';
SATISFIES: 'satisfies';
IF: 'if';
THEN: 'then';
ELSE: 'else';
OR: 'or';
AND: 'and';
TO: 'to';
DIV: 'div';
IDIV: 'idiv';
MOD: 'mod';
UNION: 'union';
INTERSECT: 'intersect';
EXCEPT: 'except';
INSTANCE: 'instance';
OF: 'of';
TREAT: 'treat';
AS: 'as';
CASTABLE: 'castable';
CAST: 'cast';
MAP: 'map';
ARRAY: 'array';
FUNCTION: 'function';
EMPTY_SEQUENCE: 'empty-sequence';
ITEM: 'item';
NAMESPACE_NODE: 'namespace-node';
SCHEMA_ELEMENT: 'schema-element';
SCHEMA_ATTRIBUTE: 'schema-attribute';
SWITCH: 'switch';
TYPESWITCH: 'typeswitch';

// Value comparisons
EQ_V: 'eq';
NE_V: 'ne';
LT_V: 'lt';
LE_V: 'le';
GT_V: 'gt';
GE_V: 'ge';
IS: 'is';

// Axes
CHILD: 'child';
DESCENDANT: 'descendant';
ATTRIBUTE: 'attribute';
SELF: 'self';
DESCENDANT_OR_SELF: 'descendant-or-self';
FOLLOWING_SIBLING: 'following-sibling';
FOLLOWING: 'following';
NAMESPACE: 'namespace';
PARENT: 'parent';
ANCESTOR: 'ancestor';
PRECEDING_SIBLING: 'preceding-sibling';
PRECEDING: 'preceding';
ANCESTOR_OR_SELF: 'ancestor-or-self';

// Kind tests
NODE: 'node';
TEXT: 'text';
COMMENT: 'comment';
PROCESSING_INSTRUCTION: 'processing-instruction';
ELEMENT: 'element';
DOCUMENT_NODE: 'document-node';

// Punctuation & Operators
SLASH_SLASH: '//';
SLASH: '/';
COLON_COLON: '::';
DOT_DOT: '..';
DOT: '.';
CONCAT: '||';
ARROW: '=>';
ASSIGN: ':=';
EQ: '=';
NE: '!=';
LE: '<=';
GE: '>=';
LT: '<';
GT: '>';
NODE_BEFORE: '<<';
NODE_AFTER: '>>';
PLUS: '+';
MINUS: '-';
STAR: '*';
PIPE: '|';
BANG: '!';
QUESTION: '?';
DOLLAR: '$';
COMMA: ',';
COLON: ':';
LPAREN: '(';
RPAREN: ')';
LBRACKET: '[';
RBRACKET: ']';
LBRACE: '{';
RBRACE: '}';
AT: '@';
HASH: '#';

// Literals
IntegerLiteral
    : [0-9]+
    ;

DecimalLiteral
    : [0-9]* '.' [0-9]+
    | [0-9]+ '.'
    ;

DoubleLiteral
    : (DecimalLiteral | [0-9]+) [eE] [+-]? [0-9]+
    ;

StringLiteral
    : '"' ('""' | ~'"')* '"'
    | '\'' ('\'\'' | ~'\'')* '\''
    ;

BRACED_URI_LITERAL
    : 'Q{' (~'}' )* '}'
    ;

NCName
    : NCNameStartChar NCNameChar*
    ;

fragment NCNameStartChar
    : [a-zA-Z_]
    | [\u00C0-\u00D6]
    | [\u00D8-\u00F6]
    | [\u00F8-\u02FF]
    | [\u0370-\u037D]
    | [\u037F-\u1FFF]
    | [\u200C-\u200D]
    | [\u2070-\u218F]
    | [\u2C00-\u2FEF]
    | [\u3001-\uD7FF]
    | [\uF900-\uFDCF]
    | [\uFDF0-\uFFFD]
    ;

fragment NCNameChar
    : NCNameStartChar
    | [0-9]
    | '-'
    | '.'
    | [\u00B7]
    | [\u0300-\u036F]
    | [\u203F-\u2040]
    ;

WS
    : [ \t\r\n]+ -> skip
    ;
