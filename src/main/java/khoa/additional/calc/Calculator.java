package khoa.additional.calc;

import java.util.ArrayList;
import java.util.List;

/**
 * Exact / high precision calculator with equation, system and inequality solving.
 *
 * <p>Conventions: {@code -2^2 = -4} (unary minus binds weaker than {@code ^}); {@code ^} is right associative;
 * {@code !} binds tighter than {@code ^}; {@code %} and {@code //} are the same remainder operator with the sign
 * of the divisor (floor modulo: {@code -7 % 3 = 2}, {@code 7 % -3 = -2}); {@code 0^0 = 1}.
 * The class holds no shared mutable state and is safe to call from several threads.
 */
public final class Calculator {
    static final int MAX_INPUT = 5000;

    private Calculator() {}

    private static final class Item {
        Parser.Stmt st;
        String error;
    }

    public static CalcResult evaluate(String input, CalcOptions options) {
        CalcResult res = new CalcResult();
        CalcOptions opt = options == null ? new CalcOptions() : options;
        try {
            run(input, opt, res);
        } catch (CalcException e) {
            error(res, "", e.full());
        } catch (StackOverflowError e) {
            error(res, "", "Expression too complex (stack overflow)");
        } catch (OutOfMemoryError e) {
            error(res, "", "Out of memory: the expression is too large");
        } catch (RuntimeException e) {
            error(res, "", "Internal error: " + e);
        }
        return res;
    }

    private static void error(CalcResult res, String prefix, String msg) {
        String m = prefix + msg;
        res.lines.add(new CalcResult.Line(CalcResult.Kind.ERROR, "", m, m));
    }

    private static void run(String input, CalcOptions opt, CalcResult res) {
        if (input == null || input.trim().isEmpty()) {
            error(res, "", "Empty input");
            return;
        }
        if (input.length() > MAX_INPUT) {
            error(res, "", "Input too long (" + input.length() + " characters, limit " + MAX_INPUT + ")");
            return;
        }
        long budget = Math.max(1L, Math.min(opt.maxMillis, 1_000_000_000L)) * 1_000_000L;
        Ctx c = new Ctx(opt, System.nanoTime() + budget);

        // split into statements
        List<int[]> parts = new ArrayList<>();
        int s = 0;
        for (int i = 0; i <= input.length(); i++) {
            if (i == input.length() || input.charAt(i) == ';' || input.charAt(i) == '\n' || input.charAt(i) == '\r') {
                if (!input.substring(s, i).trim().isEmpty()) parts.add(new int[] {s, i});
                s = i + 1;
            }
        }
        if (parts.isEmpty()) {
            error(res, "", "Empty input");
            return;
        }
        boolean multi = parts.size() > 1;
        Parser.Reg reg = new Parser.Reg();
        List<Item> items = new ArrayList<>();
        for (int k = 0; k < parts.size(); k++) {
            Item it = new Item();
            try {
                it.st = Parser.parse(input.substring(parts.get(k)[0], parts.get(k)[1]), parts.get(k)[0], reg, c.maxDigits);
            } catch (CalcException e) {
                it.error = (multi ? "Statement " + (k + 1) + ": " : "") + e.full();
            }
            items.add(it);
        }

        Num guess = null;
        if (opt.startGuess != null && !opt.startGuess.trim().isEmpty()) {
            try {
                Parser.Reg gr = new Parser.Reg();
                Parser.Stmt gs = Parser.parse(opt.startGuess, 0, gr, c.maxDigits);
                if (gs.isRel() || gr.unk.size() > 0) throw new CalcException("not a number");
                guess = gs.lhs.eval(new Node.Env(c, gr.slots, 0));
            } catch (CalcException e) {
                error(res, "", "Invalid start value '" + opt.startGuess + "': " + e.getMessage() + " (ignored)");
                guess = null;
            }
        }

        List<Parser.Stmt> rel = new ArrayList<>();
        for (Item it : items) if (it.st != null && it.st.isRel() && it.st.used.cardinality() > 0) rel.add(it.st);
        boolean system = rel.size() >= 2;

        for (int k = 0; k < items.size(); k++) {
            Item it = items.get(k);
            String prefix = multi ? "Statement " + (k + 1) + ": " : "";
            if (it.error != null) {
                error(res, "", it.error);
                continue;
            }
            Parser.Stmt st = it.st;
            try {
                if (st.isRel() && st.used.cardinality() > 0) {
                    if (system && st != rel.get(0)) continue;
                    new Solver(c, reg, res, guess).solve(system ? rel : java.util.Collections.singletonList(st));
                } else {
                    evalStatement(c, reg, st, opt, res);
                }
            } catch (CalcException e) {
                error(res, prefix, e.full());
                if (e.getMessage() != null && e.getMessage().startsWith("Time limit")) break;
            } catch (StackOverflowError e) {
                error(res, prefix, "Expression too complex (stack overflow)");
            } catch (ArithmeticException e) {
                error(res, prefix, "Arithmetic error: " + e.getMessage());
            }
        }
    }

    private static void evalStatement(Ctx c, Parser.Reg reg, Parser.Stmt st, CalcOptions opt, CalcResult res) {
        Node.Env env = new Node.Env(c, reg.slots, reg.unk.size());
        if (st.isRel()) {
            Num a = st.lhs.eval(env), b = st.rhs.eval(env);
            int cmp = c.cmpTol(a, b);
            boolean r;
            switch (st.op) {
                case "=": r = cmp == 0; break;
                case "!=": r = cmp != 0; break;
                case "<": r = cmp < 0; break;
                case ">": r = cmp > 0; break;
                case "<=": r = cmp <= 0; break;
                default: r = cmp >= 0; break;
            }
            String t = r ? "true" : "false";
            res.lines.add(new CalcResult.Line(CalcResult.Kind.VALUE, "", t, t));
            return;
        }
        Num v = st.lhs.eval(env);
        Fmt.F f = Fmt.num(v, opt);
        res.lines.add(new CalcResult.Line(CalcResult.Kind.VALUE, "", f.display, f.copy));
        if (f.fraction != null) res.lines.add(new CalcResult.Line(CalcResult.Kind.VALUE, "fraction", f.fraction, f.fraction));
    }
}
