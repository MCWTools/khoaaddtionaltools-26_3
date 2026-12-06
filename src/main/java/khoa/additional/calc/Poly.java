package khoa.additional.calc;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/** Sparse multivariate polynomial with exact rational coefficients. */
final class Poly {
    static final int MAX_DEGREE = 120;
    static final int MAX_TERMS = 4000;

    static final class Mono implements Comparable<Mono> {
        final int[] e;

        Mono(int[] e) {
            this.e = e;
        }

        public int compareTo(Mono o) {
            for (int i = 0; i < e.length; i++) {
                if (e[i] != o.e[i]) return Integer.compare(e[i], o.e[i]);
            }
            return 0;
        }

        int total() {
            int s = 0;
            for (int x : e) s += x;
            return s;
        }
    }

    final int nv;
    final Ctx c;
    final TreeMap<Mono, Num> t = new TreeMap<>();

    Poly(int nv, Ctx c) {
        this.nv = nv;
        this.c = c;
    }

    static Poly constant(int nv, Ctx c, Num v) {
        Poly p = new Poly(nv, c);
        if (!v.isZero()) p.t.put(new Mono(new int[nv]), v);
        return p;
    }

    static Poly var(int nv, Ctx c, int i) {
        Poly p = new Poly(nv, c);
        int[] e = new int[nv];
        e[i] = 1;
        p.t.put(new Mono(e), Num.ONE);
        return p;
    }

    private void put(Mono m, Num v) {
        if (v.isZero()) {
            t.remove(m);
            return;
        }
        if (v.n.bitLength() > c.maxBits || v.d.bitLength() > c.maxBits) throw c.tooBig(Ctx.sizeLog(v));
        t.put(m, v);
    }

    boolean isZero() {
        return t.isEmpty();
    }

    boolean isConst() {
        return t.isEmpty() || (t.size() == 1 && t.firstKey().total() == 0);
    }

    Num constTerm() {
        Num v = t.get(new Mono(new int[nv]));
        return v == null ? Num.ZERO : v;
    }

    int totalDegree() {
        int d = 0;
        for (Mono m : t.keySet()) d = Math.max(d, m.total());
        return d;
    }

    int degree(int v) {
        int d = 0;
        for (Mono m : t.keySet()) d = Math.max(d, m.e[v]);
        return d;
    }

    Poly add(Poly o) {
        Poly r = copy();
        for (Map.Entry<Mono, Num> en : o.t.entrySet()) {
            Num cur = r.t.get(en.getKey());
            r.put(en.getKey(), cur == null ? en.getValue() : Num.eAdd(cur, en.getValue()));
        }
        return r;
    }

    Poly neg() {
        Poly r = new Poly(nv, c);
        for (Map.Entry<Mono, Num> en : t.entrySet()) r.t.put(en.getKey(), en.getValue().neg());
        return r;
    }

    Poly sub(Poly o) {
        return add(o.neg());
    }

    Poly copy() {
        Poly r = new Poly(nv, c);
        r.t.putAll(t);
        return r;
    }

    Poly scale(Num k) {
        Poly r = new Poly(nv, c);
        if (k.isZero()) return r;
        for (Map.Entry<Mono, Num> en : t.entrySet()) r.put(en.getKey(), Num.eMul(en.getValue(), k));
        return r;
    }

    Poly mul(Poly o) {
        Poly r = new Poly(nv, c);
        if (isZero() || o.isZero()) return r;
        if ((long) t.size() * o.t.size() > 400000) throw new CalcException("Polynomial too large to expand");
        int n = 0;
        for (Map.Entry<Mono, Num> a : t.entrySet()) {
            for (Map.Entry<Mono, Num> b : o.t.entrySet()) {
                int[] e = new int[nv];
                int tot = 0;
                for (int i = 0; i < nv; i++) {
                    e[i] = a.getKey().e[i] + b.getKey().e[i];
                    tot += e[i];
                }
                if (tot > MAX_DEGREE) throw new CalcException("Polynomial degree too high (limit " + MAX_DEGREE + ")");
                Mono m = new Mono(e);
                Num prod = Num.eMul(a.getValue(), b.getValue());
                Num cur = r.t.get(m);
                r.t.put(m, cur == null ? prod : Num.eAdd(cur, prod));
                if ((++n & 1023) == 0) c.check();
            }
        }
        r.t.values().removeIf(Num::isZero);
        if (r.t.size() > MAX_TERMS) throw new CalcException("Polynomial has too many terms (limit " + MAX_TERMS + ")");
        for (Num v : r.t.values()) {
            if (v.n.bitLength() > c.maxBits || v.d.bitLength() > c.maxBits) throw c.tooBig(Ctx.sizeLog(v));
        }
        return r;
    }

    Poly pow(int k) {
        Poly r = constant(nv, c, Num.ONE);
        Poly b = this;
        while (k > 0) {
            if ((k & 1) != 0) r = r.mul(b);
            k >>= 1;
            if (k > 0) b = b.mul(b);
        }
        return r;
    }

    /** Coefficient polynomial of v^k (variable v removed). */
    Poly coefOf(int v, int k) {
        Poly r = new Poly(nv, c);
        for (Map.Entry<Mono, Num> en : t.entrySet()) {
            if (en.getKey().e[v] == k) {
                int[] e = en.getKey().e.clone();
                e[v] = 0;
                r.t.put(new Mono(e), en.getValue());
            }
        }
        return r;
    }

    /** Substitute variable v by polynomial r. */
    Poly subst(int v, Poly r) {
        Poly[] img = new Poly[nv];
        for (int i = 0; i < nv; i++) img[i] = var(nv, c, i);
        img[v] = r;
        return compose(img);
    }

    /** Replace every variable i by img[i]. */
    Poly compose(Poly[] img) {
        Poly res = new Poly(nv, c);
        Poly[][] pw = new Poly[nv][];
        for (Map.Entry<Mono, Num> en : t.entrySet()) {
            Poly term = constant(nv, c, en.getValue());
            for (int i = 0; i < nv; i++) {
                int k = en.getKey().e[i];
                if (k == 0) continue;
                if (pw[i] == null) pw[i] = new Poly[MAX_DEGREE + 1];
                if (pw[i][k] == null) pw[i][k] = img[i].pow(k);
                term = term.mul(pw[i][k]);
            }
            res = res.add(term);
            c.check();
        }
        return res;
    }

    /** Coefficients (ascending powers) of a polynomial that only uses variable v. */
    Num[] univariate(int v) {
        int d = degree(v);
        Num[] co = new Num[d + 1];
        Arrays.fill(co, Num.ZERO);
        for (Map.Entry<Mono, Num> en : t.entrySet()) co[en.getKey().e[v]] = en.getValue();
        return co;
    }

    boolean onlyVar(int v) {
        for (Mono m : t.keySet()) {
            for (int i = 0; i < nv; i++) if (i != v && m.e[i] != 0) return false;
        }
        return true;
    }

    /** Evaluate with the given values (exact or approximate); null entries must not be used. */
    Num eval(Num[] vals) {
        Num sum = Num.ZERO;
        for (Map.Entry<Mono, Num> en : t.entrySet()) {
            Num term = en.getValue();
            for (int i = 0; i < nv; i++) {
                int k = en.getKey().e[i];
                if (k == 0) continue;
                if (vals[i] == null) throw new CalcException("Internal error: variable without value");
                term = c.mul(term, c.powInt(vals[i], BigInteger.valueOf(k)));
            }
            sum = c.add(sum, term);
        }
        return sum;
    }

    boolean hasVar(int v) {
        for (Mono m : t.keySet()) if (m.e[v] != 0) return true;
        return false;
    }

    /** Text such as "5 - 2*t1 + (1/2)*t2^2" using the given variable names. */
    String text(String[] names) {
        if (t.isEmpty()) return "0";
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        java.util.List<Map.Entry<Mono, Num>> ordered = new java.util.ArrayList<>();
        for (Map.Entry<Mono, Num> en : t.descendingMap().entrySet()) {
            if (en.getKey().total() == 0) ordered.add(0, en);
            else ordered.add(en);
        }
        for (Map.Entry<Mono, Num> en : ordered) {
            Num v = en.getValue();
            boolean neg = v.signum() < 0;
            Num av = v.abs();
            StringBuilder mono = new StringBuilder();
            for (int i = 0; i < nv; i++) {
                int k = en.getKey().e[i];
                if (k == 0) continue;
                if (mono.length() > 0) mono.append('*');
                mono.append(names[i]);
                if (k > 1) mono.append('^').append(k);
            }
            String body;
            if (mono.length() == 0) body = ratText(av);
            else if (av.eq(Num.ONE)) body = mono.toString();
            else body = (av.isInt() ? av.n.toString() : "(" + ratText(av) + ")") + "*" + mono;
            if (first) sb.append(neg ? "-" : "").append(body);
            else sb.append(neg ? " - " : " + ").append(body);
            first = false;
        }
        return sb.toString();
    }

    private static String ratText(Num v) {
        return v.isInt() ? v.n.toString() : v.n + "/" + v.d;
    }
}
