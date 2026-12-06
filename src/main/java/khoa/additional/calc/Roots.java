package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** All complex roots of a univariate rational polynomial: exact where rational, high precision otherwise. */
final class Roots {
    static final class Root {
        Num re;
        Num im; // null or zero for real roots
        int mult = 1;

        boolean cx() {
            return im != null && im.signum() != 0;
        }
    }

    static final class Result {
        final List<Root> roots = new ArrayList<>();
        final List<String> forms = new ArrayList<>();
        int degree;
    }

    private final Ctx c;

    Roots(Ctx c) {
        this.c = c;
    }

    // ---------------- polynomial helpers over Num (ascending coefficients) ----------------

    static Num[] trim(Num[] p) {
        int n = p.length;
        while (n > 0 && p[n - 1].isZero()) n--;
        return n == p.length ? p : Arrays.copyOf(p, n);
    }

    static Num[] deriv(Num[] p) {
        if (p.length <= 1) return new Num[0];
        Num[] r = new Num[p.length - 1];
        for (int i = 1; i < p.length; i++) r[i - 1] = Num.eMul(p[i], Num.of(i));
        return trim(r);
    }

    static Num[] sub(Num[] a, Num[] b) {
        int n = Math.max(a.length, b.length);
        Num[] r = new Num[n];
        for (int i = 0; i < n; i++) {
            Num x = i < a.length ? a[i] : Num.ZERO, y = i < b.length ? b[i] : Num.ZERO;
            r[i] = Num.eSub(x, y);
        }
        return trim(r);
    }

    static Num[][] divmod(Num[] a, Num[] b) {
        int db = b.length - 1;
        if (a.length < b.length) return new Num[][] {new Num[0], a};
        Num[] r = a.clone();
        Num[] q = new Num[a.length - db];
        Arrays.fill(q, Num.ZERO);
        Num lead = b[db];
        for (int i = a.length - 1; i >= db; i--) {
            if (r[i].isZero()) continue;
            Num f = Num.eDiv(r[i], lead);
            q[i - db] = f;
            for (int j = 0; j <= db; j++) r[i - db + j] = Num.eSub(r[i - db + j], Num.eMul(f, b[j]));
        }
        return new Num[][] {trim(q), trim(Arrays.copyOf(r, db))};
    }

    static Num[] monic(Num[] p) {
        if (p.length == 0) return p;
        Num l = p[p.length - 1];
        Num[] r = new Num[p.length];
        for (int i = 0; i < p.length; i++) r[i] = Num.eDiv(p[i], l);
        return r;
    }

    Num[] gcd(Num[] a, Num[] b) {
        a = trim(a);
        b = trim(b);
        while (b.length > 0) {
            Num[] r = divmod(a, b)[1];
            a = b;
            b = r;
            c.check();
        }
        return monic(a);
    }

    static BigInteger[] integerize(Num[] p) {
        BigInteger l = BigInteger.ONE;
        for (Num x : p) l = l.divide(l.gcd(x.d)).multiply(x.d);
        BigInteger[] r = new BigInteger[p.length];
        BigInteger g = BigInteger.ZERO;
        for (int i = 0; i < p.length; i++) {
            r[i] = p[i].n.multiply(l.divide(p[i].d));
            g = g.gcd(r[i]);
        }
        if (g.signum() == 0) return r;
        if (r[r.length - 1].signum() < 0) g = g.negate();
        for (int i = 0; i < r.length; i++) r[i] = r[i].divide(g);
        return r;
    }

    private static Num[] toNum(BigInteger[] g) {
        Num[] r = new Num[g.length];
        for (int i = 0; i < g.length; i++) r[i] = Num.of(g[i]);
        return r;
    }

    // ---------------- main entry ----------------

    Result solve(Num[] coef) {
        Num[] p = trim(coef);
        Result res = new Result();
        res.degree = p.length - 1;
        int k = 0;
        while (k < p.length && p[k].isZero()) k++;
        if (k > 0 && k < p.length) {
            Root z = new Root();
            z.re = Num.ZERO;
            z.mult = k;
            res.roots.add(z);
            p = Arrays.copyOfRange(p, k, p.length);
        }
        if (p.length <= 1) return res;
        Num[] dp = deriv(p);
        Num[] a0 = gcd(p, dp);
        Num[] b = divmod(p, a0)[0];
        Num[] cc = divmod(dp, a0)[0];
        Num[] dd = sub(cc, deriv(b));
        int mult = 1;
        while (b.length > 1) {
            Num[] ai = gcd(b, dd);
            Num[] bn = divmod(b, ai)[0];
            Num[] cn = divmod(dd, ai)[0];
            Num[] dn = sub(cn, deriv(bn));
            if (ai.length > 1) squareFree(ai, mult, res);
            b = bn;
            dd = dn;
            mult++;
            c.check();
        }
        return res;
    }

    private Root exactRoot(Num r, int mult) {
        Root z = new Root();
        z.re = r;
        z.mult = mult;
        return z;
    }

    private void squareFree(Num[] f, int mult, Result res) {
        BigInteger[] g = integerize(f);
        int n = g.length - 1;
        if (n == 1) {
            res.roots.add(exactRoot(Num.ratio(g[0].negate(), g[1]), mult));
        } else if (n == 2) {
            quadratic(g, mult, res);
        } else {
            numeric(f, g, mult, res);
        }
    }

    // ---------------- quadratics ----------------

    private void quadratic(BigInteger[] g, int mult, Result res) {
        BigInteger a = g[2], b = g[1], cc = g[0];
        BigInteger D = b.multiply(b).subtract(a.multiply(cc).shiftLeft(2));
        BigInteger a2 = a.shiftLeft(1);
        if (D.signum() == 0) {
            res.roots.add(exactRoot(Num.ratio(b.negate(), a2), mult * 2));
            return;
        }
        BigInteger s = D.abs().sqrt();
        boolean perfect = s.multiply(s).equals(D.abs());
        if (D.signum() > 0) {
            if (perfect) {
                res.roots.add(exactRoot(Num.ratio(b.negate().subtract(s), a2), mult));
                res.roots.add(exactRoot(Num.ratio(b.negate().add(s), a2), mult));
                return;
            }
            MathContext m = new MathContext(c.prec + 10);
            BigDecimal sq = BigMath.sqrt(c, new BigDecimal(D), c.prec + 10);
            BigDecimal bb = new BigDecimal(b);
            BigDecimal q = b.signum() >= 0 ? bb.add(sq, m).negate().divide(BigDecimal.valueOf(2), m) : bb.negate().add(sq, m).divide(BigDecimal.valueOf(2), m);
            BigDecimal r1 = q.divide(new BigDecimal(a), m), r2 = new BigDecimal(cc).divide(q, m);
            Root x1 = new Root(), x2 = new Root();
            x1.re = Num.approx(r1.round(c.mc));
            x2.re = Num.approx(r2.round(c.mc));
            x1.mult = x2.mult = mult;
            res.roots.add(x1);
            res.roots.add(x2);
        } else {
            Num re = Num.ratio(b.negate(), a2);
            Num im;
            if (perfect) im = Num.ratio(s, a2);
            else {
                BigDecimal sq = BigMath.sqrt(c, new BigDecimal(D.negate()), c.prec + 10);
                im = Num.approx(sq.divide(new BigDecimal(a2), new MathContext(c.prec + 10)).round(c.mc));
            }
            Root x1 = new Root(), x2 = new Root();
            x1.re = x2.re = re;
            x1.im = im;
            x2.im = im.neg();
            x1.mult = x2.mult = mult;
            res.roots.add(x1);
            res.roots.add(x2);
        }
        if (!perfect) {
            String form = quadForm(a, b, D);
            if (form != null) res.forms.add(form);
        }
    }

    private static String quadForm(BigInteger a, BigInteger b, BigInteger D) {
        BigInteger absD = D.abs();
        if (absD.bitLength() > 300) return null;
        BigInteger k = BigInteger.ONE, m = absD;
        for (long p = 2; p <= 20000 && BigInteger.valueOf(p * p).compareTo(m) <= 0; p += (p == 2 ? 1 : 2)) {
            BigInteger p2 = BigInteger.valueOf(p * p), bp = BigInteger.valueOf(p);
            while (m.mod(p2).signum() == 0) {
                m = m.divide(p2);
                k = k.multiply(bp);
            }
        }
        BigInteger den = a.shiftLeft(1), B = b.negate();
        BigInteger g = B.abs().gcd(k).gcd(den);
        B = B.divide(g);
        k = k.divide(g);
        den = den.divide(g);
        String rad = (D.signum() < 0 ? "i*" : "") + (k.equals(BigInteger.ONE) ? "" : k + "*") + "sqrt(" + m + ")";
        String top = B.signum() == 0 ? "±" + rad : B + " ± " + rad;
        if (den.equals(BigInteger.ONE)) return top;
        return B.signum() == 0 ? top + "/" + den : "(" + top + ")/" + den;
    }

    // ---------------- numeric roots (Aberth-Ehrlich) ----------------

    private static final class Cx {
        final BigDecimal re, im;

        Cx(BigDecimal re, BigDecimal im) {
            this.re = re;
            this.im = im;
        }
    }

    private static Cx cmul(Cx x, Cx y, MathContext m) {
        return new Cx(x.re.multiply(y.re, m).subtract(x.im.multiply(y.im, m), m), x.re.multiply(y.im, m).add(x.im.multiply(y.re, m), m));
    }

    private static Cx cdiv(Cx x, Cx y, MathContext m) {
        BigDecimal den = y.re.multiply(y.re, m).add(y.im.multiply(y.im, m), m);
        BigDecimal re = x.re.multiply(y.re, m).add(x.im.multiply(y.im, m), m).divide(den, m);
        BigDecimal im = x.im.multiply(y.re, m).subtract(x.re.multiply(y.im, m), m).divide(den, m);
        return new Cx(re, im);
    }

    private static BigDecimal abs2(Cx x, MathContext m) {
        return x.re.multiply(x.re, m).add(x.im.multiply(x.im, m), m);
    }

    private Cx[] aberth(BigDecimal[] cd, Cx[] z, MathContext m, int tolDigits, int maxSweeps) {
        int n = cd.length - 1;
        boolean[] done = new boolean[n];
        BigDecimal tol = BigDecimal.ONE.movePointLeft(2 * tolDigits);
        Cx one = new Cx(BigDecimal.ONE, BigDecimal.ZERO);
        for (int sweep = 0; sweep < maxSweeps; sweep++) {
            boolean all = true;
            for (int k = 0; k < n; k++) {
                if (done[k]) continue;
                Cx zk = z[k];
                BigDecimal pr = cd[n], pi = BigDecimal.ZERO, dr = BigDecimal.ZERO, di = BigDecimal.ZERO;
                for (int i = n - 1; i >= 0; i--) {
                    BigDecimal ndr = dr.multiply(zk.re, m).subtract(di.multiply(zk.im, m), m).add(pr, m);
                    BigDecimal ndi = dr.multiply(zk.im, m).add(di.multiply(zk.re, m), m).add(pi, m);
                    dr = ndr;
                    di = ndi;
                    BigDecimal npr = pr.multiply(zk.re, m).subtract(pi.multiply(zk.im, m), m).add(cd[i], m);
                    BigDecimal npi = pr.multiply(zk.im, m).add(pi.multiply(zk.re, m), m);
                    pr = npr;
                    pi = npi;
                }
                Cx pz = new Cx(pr, pi), dz = new Cx(dr, di);
                if (pr.signum() == 0 && pi.signum() == 0) {
                    done[k] = true;
                    continue;
                }
                if (dr.signum() == 0 && di.signum() == 0) {
                    z[k] = new Cx(zk.re.add(new BigDecimal("0.0137"), m), zk.im.add(new BigDecimal("0.0291"), m));
                    all = false;
                    continue;
                }
                Cx ratio = cdiv(pz, dz, m);
                BigDecimal sr = BigDecimal.ZERO, si = BigDecimal.ZERO;
                for (int j = 0; j < n; j++) {
                    if (j == k) continue;
                    Cx diff = new Cx(zk.re.subtract(z[j].re, m), zk.im.subtract(z[j].im, m));
                    if (diff.re.signum() == 0 && diff.im.signum() == 0) diff = new Cx(new BigDecimal("1e-20"), BigDecimal.ZERO);
                    Cx inv = cdiv(one, diff, m);
                    sr = sr.add(inv.re, m);
                    si = si.add(inv.im, m);
                }
                Cx rs = cmul(ratio, new Cx(sr, si), m);
                Cx den = new Cx(BigDecimal.ONE.subtract(rs.re, m), rs.im.negate());
                Cx w = (den.re.signum() == 0 && den.im.signum() == 0) ? ratio : cdiv(ratio, den, m);
                z[k] = new Cx(zk.re.subtract(w.re, m), zk.im.subtract(w.im, m));
                BigDecimal zz = abs2(z[k], m).max(BigDecimal.ONE);
                if (abs2(w, m).compareTo(tol.multiply(zz, m)) <= 0) done[k] = true;
                else all = false;
            }
            c.check();
            if (all) break;
        }
        return z;
    }

    private static int digits(BigInteger v) {
        return (int) (v.abs().bitLength() * 0.30103) + 1;
    }

    private void numeric(Num[] f, BigInteger[] g, int mult, Result res) {
        int n = g.length - 1;
        int needP = 2 * digits(g[n]) + digits(g[0]) + 30;
        boolean canRecon = needP <= 3000;
        int P2 = Math.min(Math.max(c.prec, needP), 3000);
        // initial radius from coefficient sizes
        double lead = Ctx.log10(g[n]);
        double best = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (g[i].signum() == 0) continue;
            best = Math.max(best, (Ctx.log10(g[i]) - lead) / (n - i));
        }
        double r = Double.isInfinite(best) ? 1 : Math.pow(10, Math.min(best, 300));
        Cx[] z = new Cx[n];
        MathContext m30 = new MathContext(34);
        for (int k = 0; k < n; k++) {
            double ang = 2 * Math.PI * k / n + 0.4;
            z[k] = new Cx(new BigDecimal(r * Math.cos(ang) * 0.9), new BigDecimal(r * Math.sin(ang) * 0.9));
        }
        BigDecimal[] cd30 = new BigDecimal[n + 1];
        for (int i = 0; i <= n; i++) cd30[i] = new BigDecimal(g[i], m30);
        z = aberth(cd30, z, m30, 24, 600);
        MathContext mP = new MathContext(P2 + 10);
        BigDecimal[] cdP = new BigDecimal[n + 1];
        for (int i = 0; i <= n; i++) cdP[i] = new BigDecimal(g[i]);
        z = aberth(cdP, z, mP, Math.max(P2 - 4, 30), 40);

        BigDecimal realTol = BigDecimal.ONE.movePointLeft(Math.max(15, P2 / 3));
        Num[] rat = new Num[n];
        int nrat = 0;
        for (int k = 0; k < n; k++) {
            if (z[k].im.abs().compareTo(realTol.multiply(z[k].re.abs().max(BigDecimal.ONE))) < 0) {
                if (canRecon) {
                    rat[k] = reconstruct(z[k].re, g);
                    if (rat[k] != null) nrat++;
                }
            }
        }
        if (nrat > 0) {
            Num[] rem = f;
            for (int k = 0; k < n; k++) {
                if (rat[k] == null) continue;
                res.roots.add(exactRoot(rat[k], mult));
                rem = divmod(rem, new Num[] {rat[k].neg(), Num.ONE})[0];
            }
            int dr = rem.length - 1;
            if (dr == 1) {
                res.roots.add(exactRoot(Num.eDiv(rem[0].neg(), rem[1]), mult));
                return;
            }
            if (dr == 2) {
                quadratic(integerize(rem), mult, res);
                return;
            }
        }
        for (int k = 0; k < n; k++) {
            if (rat[k] != null) continue;
            Root x = new Root();
            MathContext mc = c.mc;
            boolean real = z[k].im.abs().compareTo(realTol.multiply(z[k].re.abs().max(BigDecimal.ONE))) < 0;
            x.re = Num.approx(z[k].re.round(mc));
            if (!real) x.im = Num.approx(z[k].im.round(mc));
            x.mult = mult;
            res.roots.add(x);
        }
    }

    /** Find a rational root p/q (q divides the leading coefficient) close to r, verified exactly; else null. */
    private Num reconstruct(BigDecimal r, BigInteger[] g) {
        boolean neg = r.signum() < 0;
        r = r.abs();
        BigInteger N = r.unscaledValue(), D;
        if (r.scale() > 0) D = BigInteger.TEN.pow(r.scale());
        else {
            N = N.multiply(BigInteger.TEN.pow(-r.scale()));
            D = BigInteger.ONE;
        }
        int n = g.length - 1;
        BigInteger bound = g[n].abs();
        BigInteger h1 = BigInteger.ONE, h0 = BigInteger.ZERO, k1 = BigInteger.ZERO, k0 = BigInteger.ONE;
        while (D.signum() != 0) {
            BigInteger[] qr = N.divideAndRemainder(D);
            BigInteger a = qr[0];
            BigInteger h = a.multiply(h1).add(h0), k = a.multiply(k1).add(k0);
            if (k.compareTo(bound) > 0) break;
            BigInteger hh = neg ? h.negate() : h;
            if (isRoot(g, hh, k)) {
                BigDecimal diff = new BigDecimal(h).divide(new BigDecimal(k), new MathContext(r.precision() + 5)).subtract(r).abs();
                if (diff.compareTo(BigDecimal.ONE.movePointLeft(Math.max(10, r.precision() / 2))) < 0) return Num.ratio(hh, k);
            }
            h0 = h1;
            h1 = h;
            k0 = k1;
            k1 = k;
            N = D;
            D = qr[1];
            c.check();
        }
        return null;
    }

    private static boolean isRoot(BigInteger[] g, BigInteger h, BigInteger k) {
        int n = g.length - 1;
        BigInteger[] kp = new BigInteger[n + 1];
        kp[0] = BigInteger.ONE;
        for (int j = 1; j <= n; j++) kp[j] = kp[j - 1].multiply(k);
        BigInteger sum = BigInteger.ZERO, hp = BigInteger.ONE;
        for (int i = 0; i <= n; i++) {
            sum = sum.add(g[i].multiply(hp).multiply(kp[n - i]));
            hp = hp.multiply(h);
        }
        return sum.signum() == 0;
    }

    /** Exact conversion helper used by tests. */
    static Num[] coefs(BigInteger[] g) {
        return toNum(g);
    }
}
