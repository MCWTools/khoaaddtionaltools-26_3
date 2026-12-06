package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Solves equations, systems and inequalities (see Calculator for how statements are grouped). */
final class Solver {
    private final Ctx c;
    private final CalcOptions o;
    private final Parser.Reg reg;
    private final CalcResult out;
    private final Num guess;

    private int nv;
    private String[] nm;
    private int[] g2l;
    private int[] l2g;

    Solver(Ctx c, Parser.Reg reg, CalcResult out, Num guess) {
        this.c = c;
        this.o = c.opt;
        this.reg = reg;
        this.out = out;
        this.guess = guess;
    }

    private static final class NotPoly extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NotPoly() {
            super(null, null, false, false);
        }
    }

    private static final class Cond {
        String op;
        Poly p;
        Node lhs, rhs;
    }

    // ---------------- output helpers ----------------

    private void info(String s) {
        out.lines.add(new CalcResult.Line(CalcResult.Kind.INFO, "", s, s));
    }

    private void solLine(String label, String display, String copy) {
        out.lines.add(new CalcResult.Line(CalcResult.Kind.SOLUTION, label, display, copy));
    }

    private void solNum(String label, Num v, String suffix) {
        Fmt.F f = Fmt.num(v, o);
        solLine(label, f.display + suffix, f.copy);
    }

    private Node.Env newEnv() {
        return new Node.Env(c, reg.slots, reg.unk.size());
    }

    private static String multSuffix(int m) {
        if (m <= 1) return "";
        if (m == 2) return " (double root)";
        if (m == 3) return " (triple root)";
        return " (root of multiplicity " + m + ")";
    }

    private double guessD() {
        return guess == null ? 0 : guess.toDouble();
    }

    // ---------------- entry ----------------

    void solve(List<Parser.Stmt> rel) {
        BitSet used = new BitSet();
        for (Parser.Stmt s : rel) {
            if (s.sigUnk) throw new CalcException("Unknowns inside sigma/prod are not supported");
            used.or(s.used);
        }
        nv = used.cardinality();
        l2g = new int[nv];
        g2l = new int[reg.unk.size() + 1];
        java.util.Arrays.fill(g2l, -1);
        nm = new String[nv];
        String[] gn = reg.names();
        int k = 0;
        for (int i = used.nextSetBit(0); i >= 0; i = used.nextSetBit(i + 1)) {
            l2g[k] = i;
            g2l[i] = k;
            nm[k] = gn[i];
            k++;
        }
        List<Cond> conds = new ArrayList<>();
        Node.Env cenv = newEnv();
        for (Parser.Stmt s : rel) {
            Cond cd = new Cond();
            cd.op = s.op;
            cd.lhs = s.lhs;
            cd.rhs = s.rhs;
            try {
                cd.p = build(s.lhs, cenv).sub(build(s.rhs, cenv));
            } catch (NotPoly e) {
                cd.p = null;
            }
            conds.add(cd);
        }
        if (nv == 1) oneVar(conds);
        else manyVars(conds);
    }

    // ---------------- polynomial builder ----------------

    private Poly build(Node n, Node.Env env) {
        if (!n.hasUnk) {
            Num v = n.eval(env);
            if (!v.exact()) throw new NotPoly();
            return Poly.constant(nv, c, v);
        }
        if (n instanceof Node.Unk) return Poly.var(nv, c, g2l[((Node.Unk) n).idx]);
        if (n instanceof Node.Neg) return build(((Node.Neg) n).a, env).neg();
        if (n instanceof Node.Bin) {
            Node.Bin b = (Node.Bin) n;
            switch (b.op) {
                case '+': return build(b.l, env).add(build(b.r, env));
                case '-': return build(b.l, env).sub(build(b.r, env));
                case '*': return build(b.l, env).mul(build(b.r, env));
                case '/': {
                    if (b.r.hasUnk) throw new NotPoly();
                    Num dv = b.r.eval(env);
                    if (!dv.exact()) throw new NotPoly();
                    if (dv.isZero()) throw new CalcException("Division by zero", b.pos);
                    return build(b.l, env).scale(Num.eDiv(Num.ONE, dv));
                }
                case '^': {
                    if (b.r.hasUnk) throw new NotPoly();
                    Num ev = b.r.eval(env);
                    if (!ev.isInt() || ev.n.signum() < 0) throw new NotPoly();
                    if (ev.n.compareTo(BigInteger.valueOf(Poly.MAX_DEGREE)) > 0) throw new CalcException("Polynomial degree too high (limit " + Poly.MAX_DEGREE + ")", b.pos);
                    return build(b.l, env).pow(ev.n.intValue());
                }
                default: throw new NotPoly();
            }
        }
        throw new NotPoly();
    }

    // ---------------- helpers ----------------

    private Num ratExact(Num x) {
        return x.exact() ? x : Num.exactOf(x.a);
    }

    private boolean holds(Cond cd, Num[] vals) {
        Num val;
        if (cd.p != null) val = cd.p.eval(vals);
        else {
            Node.Env env = newEnv();
            for (int i = 0; i < nv; i++) env.unk[l2g[i]] = vals[i];
            val = c.sub(cd.lhs.eval(env), cd.rhs.eval(env));
        }
        int s = c.cmpTol(val, Num.ZERO);
        switch (cd.op) {
            case "<": return s < 0;
            case ">": return s > 0;
            case "<=": return s <= 0;
            case ">=": return s >= 0;
            case "!=": return s != 0;
            default: return s == 0;
        }
    }

    private boolean sameRoot(Num a, Num b) {
        if (a.exact() && b.exact()) return a.eq(b);
        BigDecimal d = c.bd(a).subtract(c.bd(b)).abs();
        BigDecimal sc = c.bd(a).abs().max(BigDecimal.ONE);
        return d.compareTo(sc.movePointLeft(Math.max(10, c.prec / 2))) < 0;
    }

    private static boolean hasTrig(Node n) {
        if (n instanceof Node.Bin) return hasTrig(((Node.Bin) n).l) || hasTrig(((Node.Bin) n).r);
        if (n instanceof Node.Neg) return hasTrig(((Node.Neg) n).a);
        if (n instanceof Node.Fact) return hasTrig(((Node.Fact) n).a);
        if (n instanceof Node.Sig) return hasTrig(((Node.Sig) n).body);
        if (n instanceof Node.Call) {
            Node.Call k = (Node.Call) n;
            if (k.fn.equals("sin") || k.fn.equals("cos") || k.fn.equals("tan")) return true;
            for (Node a : k.args) if (hasTrig(a)) return true;
        }
        return false;
    }

    // ---------------- one unknown ----------------

    private void oneVar(List<Cond> conds) {
        String name = nm[0];
        List<Cond> eqs = new ArrayList<>(), ins = new ArrayList<>();
        boolean allPoly = true;
        for (Cond cd : conds) {
            (cd.op.equals("=") ? eqs : ins).add(cd);
            if (cd.p == null) allPoly = false;
        }
        if (!allPoly) {
            oneVarNumeric(eqs, ins, conds);
            return;
        }
        if (eqs.isEmpty()) {
            ineqPoly(ins);
            return;
        }
        Num[] g = null;
        for (Cond cd : eqs) {
            Num[] co = Roots.trim(cd.p.univariate(0));
            if (co.length == 0) continue;
            g = g == null ? co : new Roots(c).gcd(g, co);
        }
        if (g == null) {
            if (ins.isEmpty()) info("infinitely many solutions (every " + name + ")");
            else ineqPoly(ins);
            return;
        }
        if (g.length == 1) {
            info("no solution");
            return;
        }
        Roots.Result rr = new Roots(c).solve(g);
        emitUniRoots(name, rr, ins);
    }

    private void emitUniRoots(String name, Roots.Result rr, List<Cond> ins) {
        List<Roots.Root> real = new ArrayList<>(), cx = new ArrayList<>();
        for (Roots.Root r : rr.roots) (r.cx() ? cx : real).add(r);
        if (!ins.isEmpty()) {
            cx.clear();
            List<Roots.Root> keep = new ArrayList<>();
            for (Roots.Root r : real) {
                boolean ok = true;
                for (Cond cd : ins) ok &= holds(cd, new Num[] {r.re});
                if (ok) keep.add(r);
            }
            real = keep;
            if (real.isEmpty()) {
                info("no solution");
                return;
            }
        }
        sortRoots(real);
        cx.sort((a, b) -> {
            int k = c.cmp(a.re, b.re);
            return k != 0 ? k : c.cmp(a.im, b.im);
        });
        if (rr.degree >= 2 || real.size() + cx.size() != 1) {
            info(real.size() + " real solution" + (real.size() == 1 ? "" : "s") + (cx.isEmpty() ? "" : ", " + cx.size() + " complex"));
        }
        for (Roots.Root r : real) solNum(name, r.re, multSuffix(r.mult));
        for (Roots.Root r : cx) {
            Fmt.F f = Fmt.complex(r.re, r.im, o);
            solLine(name, f.display + multSuffix(r.mult), f.copy);
        }
        if (ins.isEmpty()) {
            for (String form : rr.forms) info("exact: " + name + " = " + form);
        }
    }

    private void sortRoots(List<Roots.Root> real) {
        if (guess != null) {
            BigDecimal gb = c.bd(guess);
            real.sort(Comparator.comparing(r -> c.bd(r.re).subtract(gb).abs()));
        } else {
            real.sort((a, b) -> c.cmp(a.re, b.re));
        }
    }

    // ---------------- inequalities (exact, polynomial) ----------------

    private void ineqPoly(List<Cond> conds) {
        String name = nm[0];
        Roots rt = new Roots(c);
        int nc = conds.size();
        List<List<Num>> rootsOf = new ArrayList<>();
        List<Num> all = new ArrayList<>();
        for (Cond cd : conds) {
            List<Num> rs = new ArrayList<>();
            Num[] co = Roots.trim(cd.p.univariate(0));
            if (co.length > 1) {
                for (Roots.Root r : rt.solve(co).roots) if (!r.cx()) rs.add(r.re);
            }
            rootsOf.add(rs);
            for (Num r : rs) {
                boolean dup = false;
                for (Num q : all) dup |= sameRoot(q, r);
                if (!dup) all.add(r);
            }
        }
        all.sort((a, b) -> c.cmp(a, b));
        int m = all.size();
        boolean[] sat = new boolean[2 * m + 1];
        for (int s = 0; s <= 2 * m; s++) {
            Num x;
            boolean point = (s & 1) == 1;
            if (point) x = ratExact(all.get((s - 1) / 2));
            else {
                int j = s / 2;
                Num l = j == 0 ? null : ratExact(all.get(j - 1)), r = j == m ? null : ratExact(all.get(j));
                if (l == null && r == null) x = Num.ZERO;
                else if (l == null) x = Num.eSub(r, Num.ONE);
                else if (r == null) x = Num.eAdd(l, Num.ONE);
                else x = Num.eDiv(Num.eAdd(l, r), Num.TWO);
            }
            boolean ok = true;
            for (int k = 0; k < nc && ok; k++) {
                Cond cd = conds.get(k);
                int sg;
                boolean isRoot = false;
                if (point) for (Num q : rootsOf.get(k)) isRoot |= sameRoot(q, all.get((s - 1) / 2));
                if (isRoot) sg = 0;
                else sg = cd.p.eval(new Num[] {x}).signum();
                switch (cd.op) {
                    case "<": ok = sg < 0; break;
                    case ">": ok = sg > 0; break;
                    case "<=": ok = sg <= 0; break;
                    case ">=": ok = sg >= 0; break;
                    default: ok = sg != 0; break;
                }
            }
            sat[s] = ok;
            c.check();
        }
        int cnt = 0;
        for (boolean b : sat) if (b) cnt++;
        if (cnt == sat.length) {
            info("all real " + name);
            return;
        }
        if (cnt == 0) {
            info("no solution");
            return;
        }
        boolean allIntervals = true;
        for (int s = 0; s < sat.length; s += 2) allIntervals &= sat[s];
        if (allIntervals) {
            StringBuilder sb = new StringBuilder();
            for (int s = 1; s < sat.length; s += 2) {
                if (sat[s]) continue;
                if (sb.length() > 0) sb.append(" and ");
                sb.append(name).append(" != ").append(Fmt.endpoint(all.get((s - 1) / 2), o));
            }
            solLine("", sb.toString(), sb.toString());
            return;
        }
        List<String> parts = new ArrayList<>();
        int s = 0;
        while (s < sat.length) {
            if (!sat[s]) {
                s++;
                continue;
            }
            int e = s;
            while (e + 1 < sat.length && sat[e + 1]) e++;
            String lo = null, hi = null;
            boolean loClosed = false, hiClosed = false;
            if (s > 0) {
                lo = Fmt.endpoint(all.get(s % 2 == 1 ? (s - 1) / 2 : s / 2 - 1), o);
                loClosed = s % 2 == 1;
            }
            if (e < sat.length - 1) {
                hi = Fmt.endpoint(all.get(e % 2 == 1 ? (e - 1) / 2 : e / 2), o);
                hiClosed = e % 2 == 1;
            }
            if (lo == null) parts.add(name + (hiClosed ? " <= " : " < ") + hi);
            else if (hi == null) parts.add(name + (loClosed ? " >= " : " > ") + lo);
            else if (s == e && s % 2 == 1) parts.add(name + " = " + lo);
            else parts.add(lo + (loClosed ? " <= " : " < ") + name + (hiClosed ? " <= " : " < ") + hi);
            s = e + 1;
        }
        String txt = String.join(" or ", parts);
        solLine("", txt, txt);
    }

    // ---------------- numeric: one unknown ----------------

    private double fD(Cond cd, Node.Env env, double x) {
        env.unkD[l2g[0]] = x;
        return cd.lhs.evalD(env) - cd.rhs.evalD(env);
    }

    private BigDecimal fB(Cond cd, Node.Env env, BigDecimal x) {
        env.unk[l2g[0]] = Num.approx(x);
        try {
            Num v = c.sub(cd.lhs.eval(env), cd.rhs.eval(env));
            return c.bd(v);
        } catch (CalcException | ArithmeticException e) {
            if (e instanceof CalcException && ((CalcException) e).getMessage().startsWith("Time limit")) throw (CalcException) e;
            return null;
        }
    }

    /** Newton (or modified Newton for double roots) at full precision; null when it fails. */
    private BigDecimal polish(Cond cd, Node.Env env, double start, int mult) {
        MathContext m = new MathContext(c.prec + 10);
        BigDecimal x = new BigDecimal(start);
        BigDecimal h = BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 3));
        BigDecimal two = BigDecimal.valueOf(2);
        BigDecimal stopTol = BigDecimal.ONE.movePointLeft(c.prec - 6);
        boolean conv = false;
        for (int it = 0; it < 200; it++) {
            c.check();
            BigDecimal f0 = fB(cd, env, x);
            if (f0 == null) return null;
            if (f0.signum() == 0) {
                conv = true;
                break;
            }
            BigDecimal f1 = fB(cd, env, x.add(h, m)), f2 = fB(cd, env, x.subtract(h, m));
            if (f1 == null || f2 == null) return null;
            BigDecimal d = f1.subtract(f2, m).divide(h.multiply(two), m);
            if (d.signum() == 0) return null;
            BigDecimal step = f0.divide(d, m);
            if (mult == 2) step = step.multiply(two, m);
            x = x.subtract(step, m);
            if (step.abs().compareTo(stopTol.multiply(x.abs().max(BigDecimal.ONE), m)) < 0) {
                conv = true;
                break;
            }
        }
        if (!conv) return null;
        BigDecimal fx = fB(cd, env, x);
        if (fx == null) return null;
        BigDecimal resTol = BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 3));
        if (fx.abs().compareTo(resTol) > 0) return null;
        return x.round(new MathContext(c.prec));
    }

    /** Try to express a numeric root as an exact rational p/q (small q) that satisfies the equation exactly. */
    private Num snap(Cond cd, Node.Env env, BigDecimal x) {
        BigDecimal ax = x.abs();
        BigInteger bound = BigInteger.valueOf(1_000_000_000L);
        BigInteger N = ax.unscaledValue(), D;
        if (ax.scale() > 0) D = BigInteger.TEN.pow(ax.scale());
        else {
            N = N.multiply(BigInteger.TEN.pow(-ax.scale()));
            D = BigInteger.ONE;
        }
        BigInteger h1 = BigInteger.ONE, h0 = BigInteger.ZERO, k1 = BigInteger.ZERO, k0 = BigInteger.ONE;
        BigInteger bh = null, bk = null;
        while (D.signum() != 0) {
            BigInteger[] qr = N.divideAndRemainder(D);
            BigInteger h = qr[0].multiply(h1).add(h0), k = qr[0].multiply(k1).add(k0);
            if (k.compareTo(bound) > 0) break;
            bh = h;
            bk = k;
            h0 = h1;
            h1 = h;
            k0 = k1;
            k1 = k;
            N = D;
            D = qr[1];
        }
        if (bh == null) return null;
        BigDecimal approx = new BigDecimal(bh).divide(new BigDecimal(bk), new MathContext(c.prec + 10));
        if (approx.subtract(ax).abs().compareTo(BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 2))) > 0) return null;
        Num cand = Num.ratio(x.signum() < 0 ? bh.negate() : bh, bk);
        env.unk[l2g[0]] = cand;
        try {
            Num v = c.sub(cd.lhs.eval(env), cd.rhs.eval(env));
            if (v.exact() && v.isZero()) return cand;
        } catch (CalcException e) {
            // not exactly representable; keep numeric value
        }
        return null;
    }

    private double[] window(int level) {
        double half = level == 0 ? 100 : level == 1 ? 1e4 : 1e6;
        double ctr = guess == null ? 0 : guess.toDouble();
        return new double[] {ctr - half, ctr + half};
    }

    private List<Num> findNumericRoots(Cond cd, double[] usedWindow, boolean[] identity) {
        Node.Env env = newEnv();
        List<double[]> cands = new ArrayList<>();
        final int N = 20000;
        for (int level = 0; level < 3 && cands.isEmpty(); level++) {
            double[] w = window(level);
            usedWindow[0] = w[0];
            usedWindow[1] = w[1];
            double[] xs = new double[N + 1], ys = new double[N + 1];
            boolean allZero = true;
            for (int i = 0; i <= N; i++) {
                xs[i] = w[0] + (w[1] - w[0]) * i / N;
                ys[i] = fD(cd, env, xs[i]);
                if (!(Math.abs(ys[i]) < 1e-12)) allZero = false;
                if ((i & 4095) == 0) c.check();
            }
            if (allZero) {
                identity[0] = true;
                return new ArrayList<>();
            }
            for (int i = 0; i < N; i++) {
                double y0 = ys[i], y1 = ys[i + 1];
                if (Double.isNaN(y0) || Double.isNaN(y1) || Double.isInfinite(y0) || Double.isInfinite(y1)) continue;
                if (y0 == 0) cands.add(new double[] {xs[i], xs[i], 1});
                else if (y0 * y1 < 0) cands.add(new double[] {xs[i], xs[i + 1], 0});
                else if (i > 0 && !Double.isNaN(ys[i - 1]) && Math.abs(y0) <= Math.abs(ys[i - 1]) && Math.abs(y0) < Math.abs(y1)
                    && Math.abs(y0) < 1e-3 && y0 * ys[i - 1] > 0 && y0 * y1 > 0) {
                    double a = xs[i - 1], b = xs[i + 1];
                    for (int it = 0; it < 100; it++) {
                        double m1 = a + (b - a) / 3, m2 = b - (b - a) / 3;
                        if (Math.abs(fD(cd, env, m1)) < Math.abs(fD(cd, env, m2))) b = m2;
                        else a = m1;
                    }
                    double xm = (a + b) / 2;
                    if (Math.abs(fD(cd, env, xm)) < 1e-9) cands.add(new double[] {xm, xm, 2});
                }
            }
            if (w[1] - w[0] > 1e5) break;
        }
        if (guess != null) cands.add(0, new double[] {guess.toDouble(), guess.toDouble(), 3});
        List<Num> roots = new ArrayList<>();
        List<Double> seen = new ArrayList<>();
        for (double[] cn : cands) {
            c.check();
            if (roots.size() >= 40) break;
            double r;
            if (cn[2] == 0) {
                double a = cn[0], b = cn[1], fa = fD(cd, env, a);
                for (int it = 0; it < 200 && b - a > 1e-15 * Math.max(1, Math.abs(a)); it++) {
                    double mid = (a + b) / 2, fm = fD(cd, env, mid);
                    if (fm == 0) {
                        a = b = mid;
                        break;
                    }
                    if ((fm < 0) == (fa < 0)) {
                        a = mid;
                        fa = fm;
                    } else b = mid;
                }
                r = (a + b) / 2;
            } else r = cn[0];
            boolean dup = false;
            for (double s : seen) dup |= Math.abs(s - r) < 1e-9 * (1 + Math.abs(r));
            if (dup) continue;
            BigDecimal x = polish(cd, env, r, cn[2] == 2 ? 2 : 1);
            if (x == null && cn[2] == 2) x = polish(cd, env, r, 1);
            if (x == null) continue;
            boolean dup2 = false;
            for (Num q : roots) dup2 |= sameRoot(q, Num.approx(x)) || Math.abs(c.bd(q).doubleValue() - x.doubleValue()) < 1e-9 * (1 + Math.abs(r));
            seen.add(r);
            if (dup2) continue;
            Num sn = snap(cd, env, x);
            roots.add(sn != null ? sn : Num.approx(x));
        }
        return roots;
    }

    private String dnum(double v) {
        return new BigDecimal(v).round(new MathContext(8)).stripTrailingZeros().toPlainString();
    }

    private void oneVarNumeric(List<Cond> eqs, List<Cond> ins, List<Cond> conds) {
        String name = nm[0];
        if (eqs.isEmpty()) {
            ineqNumeric(conds);
            return;
        }
        Cond e0 = eqs.get(0);
        double[] win = new double[2];
        boolean[] ident = new boolean[1];
        List<Num> roots = findNumericRoots(e0, win, ident);
        if (ident[0]) {
            info("the equation holds for every " + name + " in the search window (identity?)");
            return;
        }
        List<Num> keep = new ArrayList<>();
        for (Num r : roots) {
            boolean ok = true;
            for (Cond cd : conds) {
                if (cd == e0) continue;
                try {
                    ok &= holds(cd, new Num[] {r});
                } catch (CalcException e) {
                    ok = false;
                }
            }
            if (ok) keep.add(r);
        }
        boolean periodic = hasTrig(e0.lhs) || hasTrig(e0.rhs);
        double ctr = guess == null ? 0 : guess.toDouble();
        if (periodic || guess != null) keep.sort(Comparator.comparingDouble(r -> Math.abs(c.bd(r).doubleValue() - ctr)));
        else keep.sort((a, b) -> c.cmp(a, b));
        if (keep.isEmpty()) {
            info("no real solution found (numerical search in [" + dnum(win[0]) + ", " + dnum(win[1]) + "])");
            return;
        }
        boolean cut = keep.size() > 20;
        if (cut) keep = new ArrayList<>(keep.subList(0, 20));
        if (periodic) {
            info("periodic (trigonometric) equation: infinitely many solutions; showing the ones closest to " + dnum(ctr)
                + " found in [" + dnum(win[0]) + ", " + dnum(win[1]) + "]");
        } else {
            info("numerical search in [" + dnum(win[0]) + ", " + dnum(win[1]) + "]; there may be more solutions"
                + (cut ? " (list capped at 20)" : ""));
        }
        if (!periodic && !cut && keep.size() > 1) keep.sort((a, b) -> c.cmp(a, b));
        for (Num r : keep) solNum(name, r, "");
    }

    private void ineqNumeric(List<Cond> conds) {
        String name = nm[0];
        Node.Env env = newEnv();
        double[] w = window(0);
        final int N = 20000;
        boolean[] tr = new boolean[N + 1];
        double[] xs = new double[N + 1];
        for (int i = 0; i <= N; i++) {
            xs[i] = w[0] + (w[1] - w[0]) * i / N;
            tr[i] = truthD(conds, env, xs[i]);
            if ((i & 4095) == 0) c.check();
        }
        boolean closed = false;
        for (Cond cd : conds) closed |= cd.op.equals("<=") || cd.op.equals(">=");
        List<String> parts = new ArrayList<>();
        int i = 0, total = 0;
        while (i <= N) {
            if (!tr[i]) {
                i++;
                continue;
            }
            int j = i;
            while (j < N && tr[j + 1]) j++;
            String lo = null, hi = null;
            if (i > 0) lo = "≈" + dnum(bisectTruth(conds, env, xs[i - 1], xs[i]));
            if (j < N) hi = "≈" + dnum(bisectTruth(conds, env, xs[j + 1], xs[j]));
            if (lo == null && hi == null) parts.add("all " + name + " in the search window");
            else if (lo == null) parts.add(name + (closed ? " <= " : " < ") + hi);
            else if (hi == null) parts.add(name + (closed ? " >= " : " > ") + lo);
            else parts.add(lo + (closed ? " <= " : " < ") + name + (closed ? " <= " : " < ") + hi);
            total++;
            i = j + 1;
        }
        if (parts.isEmpty()) {
            info("no solution found (numerical scan of [" + dnum(w[0]) + ", " + dnum(w[1]) + "])");
            return;
        }
        info("numerical sign scan of [" + dnum(w[0]) + ", " + dnum(w[1]) + "]; results outside this range are unknown");
        if (parts.size() > 20) {
            info("showing the first 20 of " + parts.size() + " intervals");
            parts = parts.subList(0, 20);
        }
        String txt = String.join(" or ", parts);
        solLine("", txt, txt);
    }

    private boolean truthD(List<Cond> conds, Node.Env env, double x) {
        for (Cond cd : conds) {
            double v = fD(cd, env, x);
            if (Double.isNaN(v)) return false;
            boolean ok;
            switch (cd.op) {
                case "<": ok = v < 0; break;
                case ">": ok = v > 0; break;
                case "<=": ok = v <= 1e-12; break;
                case ">=": ok = v >= -1e-12; break;
                case "!=": ok = Math.abs(v) > 1e-12; break;
                default: ok = Math.abs(v) < 1e-12; break;
            }
            if (!ok) return false;
        }
        return true;
    }

    /** a is false, b is true (or vice versa): find the boundary. */
    private double bisectTruth(List<Cond> conds, Node.Env env, double a, double b) {
        boolean ta = truthD(conds, env, a);
        for (int i = 0; i < 100; i++) {
            double m = (a + b) / 2;
            if (truthD(conds, env, m) == ta) a = m;
            else b = m;
        }
        return (a + b) / 2;
    }

    // ---------------- several unknowns ----------------

    private void manyVars(List<Cond> conds) {
        List<Cond> eqs = new ArrayList<>(), ins = new ArrayList<>();
        boolean allPoly = true;
        for (Cond cd : conds) {
            (cd.op.equals("=") ? eqs : ins).add(cd);
            if (cd.op.equals("=") && cd.p == null) allPoly = false;
        }
        if (eqs.isEmpty()) throw new CalcException("Inequalities with several unknowns are not supported");
        if (allPoly && eliminate(eqs, ins)) return;
        numericSystem(eqs, ins);
    }

    private static final class Sub {
        int v;
        Poly expr;
    }

    /** Substitution elimination. Returns false when it cannot finish (caller falls back to numerics). */
    private boolean eliminate(List<Cond> eqs, List<Cond> ins) {
        List<Poly> E = new ArrayList<>();
        for (Cond cd : eqs) E.add(cd.p);
        List<Sub> subs = new ArrayList<>();
        boolean[] elim = new boolean[nv];
        for (;;) {
            E.removeIf(Poly::isZero);
            for (Poly p : E) {
                if (p.isConst()) {
                    info("no solution");
                    return true;
                }
            }
            boolean found = false;
            for (int ei = 0; ei < E.size() && !found; ei++) {
                Poly e = E.get(ei);
                for (int v = 0; v < nv && !found; v++) {
                    if (elim[v] || e.degree(v) != 1) continue;
                    Poly cf = e.coefOf(v, 1);
                    if (!cf.isConst()) continue;
                    Num k = cf.constTerm();
                    Sub sb = new Sub();
                    sb.v = v;
                    sb.expr = e.coefOf(v, 0).scale(Num.eDiv(Num.MINUS_ONE, k));
                    subs.add(sb);
                    elim[v] = true;
                    E.remove(ei);
                    for (int j = 0; j < E.size(); j++) E.set(j, E.get(j).subst(v, sb.expr));
                    found = true;
                }
            }
            if (!found) break;
            c.check();
        }
        E.removeIf(Poly::isZero);
        for (Poly p : E) {
            if (p.isConst()) {
                info("no solution");
                return true;
            }
        }
        if (E.isEmpty()) {
            emitParametric(subs, elim, ins);
            return true;
        }
        int w = -1;
        for (int v = 0; v < nv; v++) {
            boolean in = false;
            for (Poly p : E) in |= p.hasVar(v);
            if (in) {
                if (w >= 0) return false;
                w = v;
            }
        }
        for (int v = 0; v < nv; v++) {
            if (v != w && !elim[v]) throw new CalcException("Mixed nonlinear and underdetermined systems are not supported");
        }
        Roots rt = new Roots(c);
        Num[] g = null;
        for (Poly p : E) {
            Num[] co = Roots.trim(p.univariate(w));
            g = g == null ? co : rt.gcd(g, co);
        }
        if (g.length <= 1) {
            info("no solution");
            return true;
        }
        Roots.Result rr = rt.solve(g);
        List<Num[]> sols = new ArrayList<>();
        int ncx = 0;
        for (Roots.Root r : rr.roots) {
            if (r.cx()) {
                ncx++;
                continue;
            }
            Num[] vals = new Num[nv];
            vals[w] = r.re;
            for (int i = subs.size() - 1; i >= 0; i--) vals[subs.get(i).v] = subs.get(i).expr.eval(vals);
            boolean ok = true;
            for (Cond cd : ins) ok &= holds(cd, vals);
            if (ok) sols.add(vals);
        }
        emitSolutions(sols, ncx, false);
        return true;
    }

    private void emitParametric(List<Sub> subs, boolean[] elim, List<Cond> ins) {
        List<Integer> free = new ArrayList<>();
        for (int v = 0; v < nv; v++) if (!elim[v]) free.add(v);
        if (free.isEmpty()) {
            Num[] vals = new Num[nv];
            for (int i = subs.size() - 1; i >= 0; i--) vals[subs.get(i).v] = subs.get(i).expr.eval(vals);
            for (Cond cd : ins) {
                if (!holds(cd, vals)) {
                    info("no solution");
                    return;
                }
            }
            for (int v = 0; v < nv; v++) solNum(nm[v], vals[v], "");
            return;
        }
        if (!ins.isEmpty()) throw new CalcException("Inequalities together with infinitely many solutions are not supported");
        Set<String> taken = new HashSet<>(java.util.Arrays.asList(nm));
        for (String s : reg.unk.keySet()) taken.add(s);
        String prefix = "t";
        for (String cand : new String[] {"t", "s", "k", "p", "q"}) {
            boolean clash = false;
            for (int i = 1; i <= free.size(); i++) clash |= taken.contains(cand + i);
            if (!clash) {
                prefix = cand;
                break;
            }
        }
        String[] pn = new String[nv];
        Poly[] resolved = new Poly[nv];
        StringBuilder pl = new StringBuilder();
        for (int i = 0; i < free.size(); i++) {
            int v = free.get(i);
            pn[v] = prefix + (i + 1);
            resolved[v] = Poly.var(nv, c, v);
            if (i > 0) pl.append(", ");
            pl.append(pn[v]);
        }
        for (int i = subs.size() - 1; i >= 0; i--) {
            Sub sb = subs.get(i);
            Poly[] img = new Poly[nv];
            for (int j = 0; j < nv; j++) img[j] = resolved[j] != null ? resolved[j] : Poly.var(nv, c, j);
            resolved[sb.v] = sb.expr.compose(img);
        }
        info("infinitely many solutions (" + subs.size() + " independent equation" + (subs.size() == 1 ? "" : "s") + ", " + free.size()
            + " free parameter" + (free.size() == 1 ? "" : "s") + ": " + pl + ")");
        for (int v = 0; v < nv; v++) {
            String t = elim[v] ? resolved[v].text(pn) : pn[v];
            solLine(nm[v], t, t);
        }
    }

    private void emitSolutions(List<Num[]> sols, int ncx, boolean numeric) {
        if (guess != null) {
            final double[] gv = new double[] {guess.toDouble()};
            sols.sort(Comparator.comparingDouble(s -> dist(s, gv[0])));
        } else {
            sols.sort((a, b) -> {
                for (int i = 0; i < nv; i++) {
                    int k = c.cmpTol(a[i], b[i]);
                    if (k != 0) return k;
                }
                return 0;
            });
        }
        if (sols.isEmpty()) {
            info("no real solution" + (ncx > 0 ? " (" + ncx + " complex solution" + (ncx == 1 ? "" : "s") + " not shown)" : ""));
            return;
        }
        if (numeric) info("numerical solution (found by Newton iteration from several start points; other solutions may exist)");
        if (sols.size() == 1) {
            for (int v = 0; v < nv; v++) solNum(nm[v], sols.get(0)[v], "");
        } else {
            info(sols.size() + " solutions" + (ncx > 0 ? " (+" + ncx + " complex not shown)" : ""));
            int i = 1;
            for (Num[] s : sols) {
                info("solution " + i++ + " of " + sols.size());
                for (int v = 0; v < nv; v++) solNum(nm[v], s[v], "");
            }
        }
    }

    private double dist(Num[] s, double g) {
        double d = 0;
        for (Num x : s) d += (x.toDouble() - g) * (x.toDouble() - g);
        return d;
    }

    // ---------------- numeric systems ----------------

    private double[] residual(List<Cond> eqs, Node.Env env, double[] x) {
        for (int i = 0; i < nv; i++) env.unkD[l2g[i]] = x[i];
        double[] f = new double[eqs.size()];
        for (int i = 0; i < f.length; i++) f[i] = eqs.get(i).lhs.evalD(env) - eqs.get(i).rhs.evalD(env);
        return f;
    }

    private static double norm2(double[] f) {
        double s = 0;
        for (double v : f) s += v * v;
        return s;
    }

    private static double[] solveD(double[][] A, double[] b) {
        int n = b.length;
        double[][] M = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(A[i], 0, M[i], 0, n);
            M[i][n] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int piv = col;
            for (int r = col + 1; r < n; r++) if (Math.abs(M[r][col]) > Math.abs(M[piv][col])) piv = r;
            if (Math.abs(M[piv][col]) < 1e-300) return null;
            double[] t = M[col];
            M[col] = M[piv];
            M[piv] = t;
            for (int r = col + 1; r < n; r++) {
                double f = M[r][col] / M[col][col];
                for (int k = col; k <= n; k++) M[r][k] -= f * M[col][k];
            }
        }
        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            double s = M[i][n];
            for (int k = i + 1; k < n; k++) s -= M[i][k] * x[k];
            x[i] = s / M[i][i];
        }
        return x;
    }

    private double[] lm(List<Cond> eqs, Node.Env env, double[] x0) {
        int n = nv, m = eqs.size();
        double[] x = x0.clone();
        double[] f = residual(eqs, env, x);
        double nf = norm2(f), lam = 1e-3;
        if (Double.isNaN(nf)) return null;
        for (int it = 0; it < 120; it++) {
            if (nf < 1e-26) return x;
            double[][] J = new double[m][n];
            for (int j = 0; j < n; j++) {
                double h = 1e-7 * Math.max(1, Math.abs(x[j]));
                double[] xp = x.clone();
                xp[j] += h;
                double[] fp = residual(eqs, env, xp);
                for (int i = 0; i < m; i++) J[i][j] = (fp[i] - f[i]) / h;
            }
            double[][] A = new double[n][n];
            double[] g = new double[n];
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < n; b++) {
                    double s = 0;
                    for (int i = 0; i < m; i++) s += J[i][a] * J[i][b];
                    A[a][b] = s;
                }
                double s = 0;
                for (int i = 0; i < m; i++) s += J[i][a] * f[i];
                g[a] = -s;
            }
            boolean improved = false;
            for (int tries = 0; tries < 12 && !improved; tries++) {
                double[][] B = new double[n][n];
                for (int a = 0; a < n; a++) {
                    for (int b = 0; b < n; b++) B[a][b] = A[a][b];
                    B[a][a] += lam * (1 + A[a][a]);
                }
                double[] dx = solveD(B, g);
                if (dx == null) {
                    lam *= 10;
                    continue;
                }
                double[] xn = x.clone();
                for (int a = 0; a < n; a++) xn[a] += dx[a];
                double[] fn = residual(eqs, env, xn);
                double nn = norm2(fn);
                if (!Double.isNaN(nn) && nn < nf) {
                    x = xn;
                    f = fn;
                    nf = nn;
                    lam = Math.max(lam / 10, 1e-15);
                    improved = true;
                } else lam *= 10;
            }
            if (!improved) break;
        }
        return nf < 1e-20 ? x : null;
    }

    private BigDecimal[] polishSystem(List<Cond> eqs, Node.Env env, double[] x0) {
        int n = nv, m = eqs.size();
        int work = m == n ? c.prec + 10 : 2 * c.prec;
        MathContext mw = new MathContext(work);
        BigDecimal[] x = new BigDecimal[n];
        for (int i = 0; i < n; i++) x[i] = new BigDecimal(x0[i]);
        BigDecimal h = BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 3));
        BigDecimal stop = BigDecimal.ONE.movePointLeft(c.prec - 6);
        for (int it = 0; it < 30; it++) {
            c.check();
            BigDecimal[] f = residualB(eqs, env, x);
            if (f == null) return null;
            BigDecimal[][] J = new BigDecimal[m][n];
            for (int j = 0; j < n; j++) {
                BigDecimal[] xp = x.clone(), xm = x.clone();
                xp[j] = x[j].add(h, mw);
                xm[j] = x[j].subtract(h, mw);
                BigDecimal[] fp = residualB(eqs, env, xp), fm = residualB(eqs, env, xm);
                if (fp == null || fm == null) return null;
                for (int i = 0; i < m; i++) J[i][j] = fp[i].subtract(fm[i], mw).divide(h.multiply(BigDecimal.valueOf(2), mw), mw);
            }
            BigDecimal[][] A = new BigDecimal[n][n];
            BigDecimal[] g = new BigDecimal[n];
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < n; b++) {
                    BigDecimal s = BigDecimal.ZERO;
                    if (m == n) s = J[a][b];
                    else for (int i = 0; i < m; i++) s = s.add(J[i][a].multiply(J[i][b], mw), mw);
                    A[a][b] = s;
                }
                BigDecimal s = BigDecimal.ZERO;
                if (m == n) s = f[a];
                else for (int i = 0; i < m; i++) s = s.add(J[i][a].multiply(f[i], mw), mw);
                g[a] = s.negate();
            }
            BigDecimal[] dx = gaussBD(A, g, mw);
            if (dx == null) return null;
            boolean small = true;
            for (int i = 0; i < n; i++) {
                x[i] = x[i].add(dx[i], mw);
                if (dx[i].abs().compareTo(stop.multiply(x[i].abs().max(BigDecimal.ONE), mw)) >= 0) small = false;
            }
            if (small) break;
        }
        BigDecimal[] f = residualB(eqs, env, x);
        if (f == null) return null;
        BigDecimal tol = BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 3));
        for (BigDecimal v : f) if (v.abs().compareTo(tol) > 0) return null;
        for (int i = 0; i < n; i++) x[i] = x[i].round(c.mc);
        return x;
    }

    private BigDecimal[] residualB(List<Cond> eqs, Node.Env env, BigDecimal[] x) {
        for (int i = 0; i < nv; i++) env.unk[l2g[i]] = Num.approx(x[i]);
        BigDecimal[] f = new BigDecimal[eqs.size()];
        try {
            for (int i = 0; i < f.length; i++) f[i] = c.bd(c.sub(eqs.get(i).lhs.eval(env), eqs.get(i).rhs.eval(env)));
        } catch (CalcException | ArithmeticException e) {
            if (e instanceof CalcException && ((CalcException) e).getMessage().startsWith("Time limit")) throw (CalcException) e;
            return null;
        }
        return f;
    }

    private static BigDecimal[] gaussBD(BigDecimal[][] A, BigDecimal[] b, MathContext m) {
        int n = b.length;
        BigDecimal[][] M = new BigDecimal[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(A[i], 0, M[i], 0, n);
            M[i][n] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int piv = col;
            for (int r = col + 1; r < n; r++) if (M[r][col].abs().compareTo(M[piv][col].abs()) > 0) piv = r;
            if (M[piv][col].signum() == 0) return null;
            BigDecimal[] t = M[col];
            M[col] = M[piv];
            M[piv] = t;
            for (int r = col + 1; r < n; r++) {
                BigDecimal f = M[r][col].divide(M[col][col], m);
                for (int k = col; k <= n; k++) M[r][k] = M[r][k].subtract(f.multiply(M[col][k], m), m);
            }
        }
        BigDecimal[] x = new BigDecimal[n];
        for (int i = n - 1; i >= 0; i--) {
            BigDecimal s = M[i][n];
            for (int k = i + 1; k < n; k++) s = s.subtract(M[i][k].multiply(x[k], m), m);
            x[i] = s.divide(M[i][i], m);
        }
        return x;
    }

    private Num snapCoord(BigDecimal x) {
        BigDecimal ax = x.abs();
        BigInteger bound = BigInteger.valueOf(1_000_000L);
        BigInteger N = ax.unscaledValue(), D;
        if (ax.scale() > 0) D = BigInteger.TEN.pow(ax.scale());
        else {
            N = N.multiply(BigInteger.TEN.pow(-ax.scale()));
            D = BigInteger.ONE;
        }
        BigInteger h1 = BigInteger.ONE, h0 = BigInteger.ZERO, k1 = BigInteger.ZERO, k0 = BigInteger.ONE, bh = null, bk = null;
        while (D.signum() != 0) {
            BigInteger[] qr = N.divideAndRemainder(D);
            BigInteger h = qr[0].multiply(h1).add(h0), k = qr[0].multiply(k1).add(k0);
            if (k.compareTo(bound) > 0) break;
            bh = h;
            bk = k;
            h0 = h1;
            h1 = h;
            k0 = k1;
            k1 = k;
            N = D;
            D = qr[1];
        }
        if (bh == null) return null;
        BigDecimal approx = new BigDecimal(bh).divide(new BigDecimal(bk), new MathContext(c.prec + 10));
        if (approx.subtract(ax).abs().compareTo(BigDecimal.ONE.movePointLeft(Math.max(12, c.prec / 2))) > 0) return null;
        return Num.ratio(x.signum() < 0 ? bh.negate() : bh, bk);
    }

    private void numericSystem(List<Cond> eqs, List<Cond> ins) {
        if (eqs.size() < nv) throw new CalcException("Cannot solve: fewer equations than unknowns (only linear systems can be underdetermined)");
        Node.Env env = newEnv();
        List<double[]> starts = new ArrayList<>();
        if (guess != null) {
            double[] s = new double[nv];
            java.util.Arrays.fill(s, guess.toDouble());
            starts.add(s);
        }
        long seed = 12345;
        for (int k = 0; k < 300; k++) {
            double[] s = new double[nv];
            double range = k < 150 ? 10 : 100;
            for (int i = 0; i < nv; i++) {
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                double u = ((seed >>> 11) & ((1L << 53) - 1)) / (double) (1L << 53);
                s[i] = (u * 2 - 1) * range;
            }
            starts.add(s);
        }
        List<double[]> found = new ArrayList<>();
        for (double[] s : starts) {
            c.check();
            double[] r = lm(eqs, env, s);
            if (r == null) continue;
            boolean dup = false;
            for (double[] q : found) {
                double d = 0;
                for (int i = 0; i < nv; i++) d = Math.max(d, Math.abs(q[i] - r[i]) / (1 + Math.abs(r[i])));
                dup |= d < 1e-6;
            }
            if (!dup) found.add(r);
            if (found.size() >= 40) break;
        }
        List<Num[]> sols = new ArrayList<>();
        for (double[] r : found) {
            BigDecimal[] x = polishSystem(eqs, env, r);
            if (x == null) continue;
            Num[] vals = new Num[nv];
            for (int i = 0; i < nv; i++) {
                Num sn = snapCoord(x[i]);
                vals[i] = sn != null ? sn : Num.approx(x[i]);
            }
            boolean ok = true;
            for (Cond cd : ins) {
                try {
                    ok &= holds(cd, vals);
                } catch (CalcException e) {
                    ok = false;
                }
            }
            if (ok) sols.add(vals);
        }
        emitSolutions(sols, 0, true);
    }

    static RoundingMode unused() {
        return RoundingMode.HALF_UP;
    }
}
