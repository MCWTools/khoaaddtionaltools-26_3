package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** Tokenizer and recursive descent parser for one statement. */
final class Parser {
    static final int MAX_DEPTH = 200;
    static final int MAX_UNKNOWNS = 8;

    /** Registry shared by all statements of one input: unknown names and sigma slot counter. */
    static final class Reg {
        final LinkedHashMap<String, Integer> unk = new LinkedHashMap<>();
        int slots = 0;

        String[] names() {
            return unk.keySet().toArray(new String[0]);
        }
    }

    /** One parsed statement: an expression (op == null) or a relation lhs op rhs. */
    static final class Stmt {
        Node lhs, rhs;
        String op;
        int start;
        String text;
        final BitSet used = new BitSet();
        boolean sigUnk;

        boolean isRel() {
            return op != null;
        }
    }

    private static final int NUM = 0, ID = 1, OP = 2, LP = 3, RP = 4, COMMA = 5, REL = 6, EOF = 7;

    private static final class Tok {
        int kind;
        String s;
        Num num;
        int pos;
    }

    private final List<Tok> toks;
    private int i = 0;
    private int depth = 0;
    private final Reg reg;
    private final Stmt st = new Stmt();
    private final Deque<Object[]> scope = new ArrayDeque<>();

    private Parser(List<Tok> toks, Reg reg) {
        this.toks = toks;
        this.reg = reg;
    }

    static Stmt parse(String text, int offset, Reg reg, int maxDigits) {
        List<Tok> t = tokenize(text, offset, maxDigits);
        Parser p = new Parser(t, reg);
        p.st.text = text;
        p.st.start = offset;
        p.run();
        return p.st;
    }

    // ---------------- tokenizer ----------------

    private static boolean isIdStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static List<Tok> tokenize(String s, int off, int maxDigits) {
        List<Tok> out = new ArrayList<>();
        int n = s.length();
        Deque<int[]> br = new ArrayDeque<>();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            Tok t = new Tok();
            t.pos = off + i;
            if (Character.isDigit(c) && c < 128 || (c == '.' && i + 1 < n && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '9')) {
                int j = i;
                while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
                if (j < n && s.charAt(j) == '.') {
                    j++;
                    while (j < n && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
                }
                if (j < n && (s.charAt(j) == 'e' || s.charAt(j) == 'E')) {
                    int k = j + 1;
                    if (k < n && (s.charAt(k) == '+' || s.charAt(k) == '-')) k++;
                    if (k < n && s.charAt(k) >= '0' && s.charAt(k) <= '9') {
                        while (k < n && s.charAt(k) >= '0' && s.charAt(k) <= '9') k++;
                        j = k;
                    }
                }
                String lit = s.substring(i, j);
                BigDecimal bd;
                try {
                    bd = new BigDecimal(lit);
                } catch (NumberFormatException ex) {
                    throw new CalcException("Invalid number '" + lit + "'", t.pos);
                }
                if (Math.abs((long) bd.scale()) > maxDigits + 10L || bd.precision() > maxDigits + 10L) {
                    throw new CalcException("Number out of range (more than " + maxDigits + " digits)", t.pos);
                }
                t.kind = NUM;
                t.num = Num.exactOf(bd);
                t.s = lit;
                i = j;
            } else if (isIdStart(c)) {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                t.kind = ID;
                t.s = s.substring(i, j);
                i = j;
            } else if (c == '(' || c == '[' || c == '{') {
                t.kind = LP;
                t.s = String.valueOf(c);
                br.push(new int[] {c, t.pos});
                i++;
            } else if (c == ')' || c == ']' || c == '}') {
                if (br.isEmpty()) throw new CalcException("Unexpected closing bracket '" + c + "'", t.pos);
                int[] o = br.pop();
                char want = o[0] == '(' ? ')' : o[0] == '[' ? ']' : '}';
                if (want != c) {
                    throw new CalcException("Mismatched bracket: '" + c + "' closes '" + (char) o[0] + "' opened at position " + (o[1] + 1)
                        + " (expected '" + want + "')", t.pos);
                }
                t.kind = RP;
                t.s = String.valueOf(c);
                i++;
            } else if (c == ',') {
                t.kind = COMMA;
                t.s = ",";
                i++;
            } else {
                t.kind = OP;
                char d = i + 1 < n ? s.charAt(i + 1) : '\0';
                switch (c) {
                    case '+': case '-': case '^': case '%':
                        t.s = String.valueOf(c);
                        i++;
                        break;
                    case '−':
                        t.s = "-";
                        i++;
                        break;
                    case '×': case '·':
                        t.s = "*";
                        i++;
                        break;
                    case '÷':
                        t.s = "/";
                        i++;
                        break;
                    case '*':
                        if (d == '*') {
                            t.s = "^";
                            i += 2;
                        } else {
                            t.s = "*";
                            i++;
                        }
                        break;
                    case '/':
                        if (d == '/') {
                            t.s = "%";
                            i += 2;
                        } else {
                            t.s = "/";
                            i++;
                        }
                        break;
                    case '!':
                        if (d == '=') {
                            t.kind = REL;
                            t.s = "!=";
                            i += 2;
                        } else {
                            t.s = "!";
                            i++;
                        }
                        break;
                    case '=':
                        t.kind = REL;
                        t.s = "=";
                        i += d == '=' ? 2 : 1;
                        break;
                    case '<':
                        t.kind = REL;
                        if (d == '=') {
                            t.s = "<=";
                            i += 2;
                        } else if (d == '>') {
                            t.s = "!=";
                            i += 2;
                        } else {
                            t.s = "<";
                            i++;
                        }
                        break;
                    case '>':
                        t.kind = REL;
                        if (d == '=') {
                            t.s = ">=";
                            i += 2;
                        } else {
                            t.s = ">";
                            i++;
                        }
                        break;
                    case '≤':
                        t.kind = REL;
                        t.s = "<=";
                        i++;
                        break;
                    case '≥':
                        t.kind = REL;
                        t.s = ">=";
                        i++;
                        break;
                    case '≠':
                        t.kind = REL;
                        t.s = "!=";
                        i++;
                        break;
                    default:
                        throw new CalcException("Unexpected character '" + c + "'", t.pos);
                }
            }
            out.add(t);
        }
        if (!br.isEmpty()) {
            int[] o = br.peek();
            throw new CalcException("Unclosed bracket '" + (char) o[0] + "' (missing closing bracket)", o[1]);
        }
        Tok e = new Tok();
        e.kind = EOF;
        e.s = "";
        e.pos = off + n;
        out.add(e);
        return out;
    }

    // ---------------- parser ----------------

    private Tok peek() {
        return toks.get(i);
    }

    private Tok next() {
        return toks.get(i++);
    }

    private boolean isOp(String s) {
        Tok t = peek();
        return t.kind == OP && t.s.equals(s);
    }

    private CalcException unexpected(Tok t) {
        if (t.kind == EOF) return new CalcException("Unexpected end of expression (something is missing)", t.pos);
        return new CalcException("Unexpected '" + t.s + "'", t.pos);
    }

    /** Remove brackets that wrap a whole relation, e.g. "{x - y = 5}". */
    private void stripWrapping() {
        for (;;) {
            int n = toks.size();
            if (n < 4 || toks.get(0).kind != LP) return;
            int depthB = 0;
            boolean rel = false;
            for (int k = 0; k < n - 1; k++) {
                Tok x = toks.get(k);
                if (x.kind == LP) depthB++;
                else if (x.kind == RP) {
                    depthB--;
                    if (depthB == 0 && k != n - 2) return;
                } else if (x.kind == REL && depthB == 1) rel = true;
            }
            if (!rel || toks.get(n - 2).kind != RP) return;
            toks.remove(n - 2);
            toks.remove(0);
        }
    }

    private void run() {
        stripWrapping();
        st.lhs = expr();
        if (peek().kind == REL) {
            st.op = next().s;
            st.rhs = expr();
            if (peek().kind == REL) throw new CalcException("Chained comparisons are not supported", peek().pos);
        }
        if (peek().kind != EOF) throw unexpected(peek());
    }

    private Node expr() {
        Node l = term();
        while (isOp("+") || isOp("-")) {
            Tok t = next();
            Node r = term();
            l = new Node.Bin(t.s.charAt(0), l, r, t.pos);
        }
        return l;
    }

    private Node term() {
        Node l = unary();
        for (;;) {
            Tok t = peek();
            if (t.kind == OP && (t.s.equals("*") || t.s.equals("/") || t.s.equals("%"))) {
                next();
                Node r = unary();
                l = new Node.Bin(t.s.charAt(0), l, r, t.pos);
            } else if (t.kind == NUM || t.kind == ID || t.kind == LP) {
                Node r = unary();
                l = new Node.Bin('*', l, r, t.pos);
            } else {
                return l;
            }
        }
    }

    private Node unary() {
        if (++depth > MAX_DEPTH) throw new CalcException("Expression nested too deeply (limit " + MAX_DEPTH + ")", peek().pos);
        try {
            if (isOp("-")) {
                next();
                return new Node.Neg(unary());
            }
            if (isOp("+")) {
                next();
                return unary();
            }
            Node b = postfix();
            if (isOp("^")) {
                Tok t = next();
                Node ex = unary();
                return new Node.Bin('^', b, ex, t.pos);
            }
            return b;
        } finally {
            depth--;
        }
    }

    private Node postfix() {
        Node p = primary();
        while (isOp("!")) {
            Tok t = next();
            p = new Node.Fact(p, t.pos);
        }
        return p;
    }

    private Node expect(Node n, int kind, String what) {
        Tok t = next();
        if (t.kind != kind) {
            i--;
            if (t.kind == EOF) throw new CalcException("Expected " + what + " but the expression ended", t.pos);
            throw new CalcException("Expected " + what + " but found '" + t.s + "'", t.pos);
        }
        return n;
    }

    private Node primary() {
        Tok t = next();
        switch (t.kind) {
            case NUM: {
                Node n = new Node.Const(t.num);
                n.pos = t.pos;
                return n;
            }
            case LP: {
                if (peek().kind == RP) throw new CalcException("Empty brackets", t.pos);
                Node e = expr();
                expect(null, RP, "a closing bracket");
                return e;
            }
            case ID:
                return identifier(t);
            default:
                i--;
                throw unexpected(t);
        }
    }

    private Node identifier(Tok t) {
        String name = t.s;
        String low = name.toLowerCase(Locale.ROOT);
        boolean call = peek().kind == LP;
        if (call && Ctx.FN.containsKey(low)) {
            if (low.equals("sigma") || low.equals("sum") || low.equals("prod")) return sigma(t, low.equals("prod"));
            next();
            List<Node> args = new ArrayList<>();
            if (peek().kind != RP) {
                for (;;) {
                    args.add(expr());
                    if (peek().kind == COMMA) {
                        next();
                        continue;
                    }
                    break;
                }
            }
            expect(null, RP, "')' or ','");
            int[] ar = Ctx.FN.get(low);
            if (args.size() < ar[0] || args.size() > ar[1]) {
                throw new CalcException("Function '" + low + "' expects " + (ar[0] == ar[1] ? String.valueOf(ar[0]) : ar[0] + ".." + ar[1])
                    + " argument(s), got " + args.size(), t.pos);
            }
            return new Node.Call(low, args.toArray(new Node[0]), t.pos);
        }
        for (Object[] sc : scope) {
            if (sc[0].equals(name)) {
                Node n = new Node.Slot((Integer) sc[1]);
                n.pos = t.pos;
                return n;
            }
        }
        if (low.equals("pi") || name.equals("π")) {
            Node n = new Node.Cst('p');
            n.pos = t.pos;
            return n;
        }
        if (name.equals("e")) {
            Node n = new Node.Cst('e');
            n.pos = t.pos;
            return n;
        }
        if (call && name.length() > 1) throw new CalcException("Unknown function '" + name + "'", t.pos);
        Integer idx = reg.unk.get(name);
        if (idx == null) {
            if (reg.unk.size() >= MAX_UNKNOWNS) throw new CalcException("Too many unknowns (limit " + MAX_UNKNOWNS + ")", t.pos);
            idx = reg.unk.size();
            reg.unk.put(name, idx);
        }
        st.used.set(idx);
        Node.Unk u = new Node.Unk(idx, name);
        u.pos = t.pos;
        return u;
    }

    private Node sigma(Tok nameTok, boolean prod) {
        next(); // LP
        int depthB = 0, c1 = -1, c2 = -1;
        for (int k = i; k < toks.size(); k++) {
            Tok x = toks.get(k);
            if (x.kind == LP) depthB++;
            else if (x.kind == RP) {
                if (depthB == 0) break;
                depthB--;
            } else if (x.kind == COMMA && depthB == 0) {
                if (c1 < 0) c1 = k;
                else if (c2 < 0) c2 = k;
            }
        }
        String form = nameTok.s + "(expression, variable, from, to)";
        if (c1 < 0 || c2 < 0 || c2 != c1 + 2 || toks.get(c1 + 1).kind != ID) {
            throw new CalcException("Wrong arguments: use " + form, nameTok.pos);
        }
        String var = toks.get(c1 + 1).s;
        int slot = reg.slots++;
        scope.push(new Object[] {var, slot});
        Node body;
        try {
            body = expr();
        } finally {
            scope.pop();
        }
        expect(null, COMMA, "','");
        next(); // variable name
        expect(null, COMMA, "','");
        Node from = expr();
        if (peek().kind != COMMA) throw new CalcException("Wrong arguments: use " + form, nameTok.pos);
        next();
        Node to = expr();
        expect(null, RP, "')'");
        Node.Sig sg = new Node.Sig(prod, body, slot, from, to, nameTok.pos);
        if (sg.hasUnk) st.sigUnk = true;
        return sg;
    }

    static BigInteger unused() {
        return BigInteger.ZERO;
    }
}
