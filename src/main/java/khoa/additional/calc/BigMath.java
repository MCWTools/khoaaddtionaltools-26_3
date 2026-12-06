package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

/** Arbitrary precision elementary functions on BigDecimal (own implementations). */
final class BigMath {
    private BigMath() {}

    private static final class Cache {
        final int prec;
        final BigDecimal v;

        Cache(int prec, BigDecimal v) {
            this.prec = prec;
            this.v = v;
        }
    }

    private static volatile Cache PI, E, LN2, LN10;

    private static BigDecimal cached(Cache k, int prec) {
        return k.v.round(new MathContext(prec));
    }

    // ---- constants (fixed point BigInteger series) ----

    private static BigInteger atanInv(Ctx c, int n, BigInteger one) {
        BigInteger x = one.divide(BigInteger.valueOf(n));
        BigInteger sum = x;
        BigInteger n2 = BigInteger.valueOf((long) n * n);
        int k = 1;
        boolean neg = true;
        while (x.signum() != 0) {
            x = x.divide(n2);
            k += 2;
            BigInteger t = x.divide(BigInteger.valueOf(k));
            sum = neg ? sum.subtract(t) : sum.add(t);
            neg = !neg;
            if ((k & 63) == 1) c.check();
        }
        return sum;
    }

    private static BigInteger atanhInv(Ctx c, int n, BigInteger one) {
        BigInteger x = one.divide(BigInteger.valueOf(n));
        BigInteger sum = x;
        BigInteger n2 = BigInteger.valueOf((long) n * n);
        int k = 1;
        while (x.signum() != 0) {
            x = x.divide(n2);
            k += 2;
            sum = sum.add(x.divide(BigInteger.valueOf(k)));
            if ((k & 63) == 1) c.check();
        }
        return sum;
    }

    static BigDecimal pi(Ctx c, int prec) {
        Cache k = PI;
        if (k != null && k.prec >= prec) return cached(k, prec);
        int wp = Math.max(prec, k == null ? 0 : k.prec * 2) + 15;
        BigInteger one = BigInteger.TEN.pow(wp);
        BigInteger a = atanInv(c, 5, one).multiply(BigInteger.valueOf(16)).subtract(atanInv(c, 239, one).multiply(BigInteger.valueOf(4)));
        PI = new Cache(wp - 5, new BigDecimal(a, wp));
        return cached(PI, prec);
    }

    static BigDecimal e(Ctx c, int prec) {
        Cache k = E;
        if (k != null && k.prec >= prec) return cached(k, prec);
        int wp = prec + 15;
        BigInteger one = BigInteger.TEN.pow(wp);
        BigInteger term = one, sum = one;
        for (int i = 1; term.signum() != 0; i++) {
            term = term.divide(BigInteger.valueOf(i));
            sum = sum.add(term);
            if ((i & 63) == 0) c.check();
        }
        E = new Cache(prec, new BigDecimal(sum, wp));
        return cached(E, prec);
    }

    static BigDecimal ln2(Ctx c, int prec) {
        Cache k = LN2;
        if (k != null && k.prec >= prec) return cached(k, prec);
        int wp = prec + 15;
        BigInteger one = BigInteger.TEN.pow(wp);
        LN2 = new Cache(prec, new BigDecimal(atanhInv(c, 3, one).shiftLeft(1), wp));
        return cached(LN2, prec);
    }

    static BigDecimal ln10(Ctx c, int prec) {
        Cache k = LN10;
        if (k != null && k.prec >= prec) return cached(k, prec);
        int wp = prec + 15;
        BigInteger one = BigInteger.TEN.pow(wp);
        BigInteger v = atanhInv(c, 3, one).shiftLeft(1).multiply(BigInteger.valueOf(3)).add(atanhInv(c, 9, one).shiftLeft(1));
        LN10 = new Cache(prec, new BigDecimal(v, wp));
        return cached(LN10, prec);
    }

    // ---- sqrt ----

    /** Newton iteration square root of x &gt;= 0 rounded to prec digits. */
    static BigDecimal sqrt(Ctx c, BigDecimal x, int prec) {
        if (x.signum() == 0) return BigDecimal.ZERO;
        int wp = prec + 6;
        int e = x.precision() - x.scale() - 1;
        int h = Math.floorDiv(e, 2);
        BigDecimal s = x.movePointLeft(2 * h);
        BigDecimal g = new BigDecimal(Math.sqrt(s.doubleValue()));
        int cur = 14;
        do {
            cur = Math.min(cur * 2, wp);
            MathContext m = new MathContext(cur + 5);
            g = g.add(s.divide(g, m), m).divide(BigDecimal.valueOf(2), m);
            c.check();
        } while (cur < wp);
        MathContext m = new MathContext(wp + 5);
        g = g.add(s.divide(g, m), m).divide(BigDecimal.valueOf(2), m);
        return g.movePointRight(h).round(new MathContext(prec));
    }

    // ---- exp / ln ----

    static BigDecimal exp(Ctx c, BigDecimal x, int prec) {
        if (x.signum() == 0) return BigDecimal.ONE;
        int mag = Math.max(0, x.precision() - x.scale());
        int wp = prec + 20 + mag * 2;
        MathContext mw = new MathContext(wp);
        double dm = Math.abs(x.doubleValue());
        if (Double.isInfinite(dm)) throw new CalcException("Argument too large");
        int s = 0;
        BigDecimal r = x;
        if (dm > 1.0 / 256) {
            s = (int) Math.ceil(Math.log(dm * 256) / Math.log(2));
            r = x.divide(new BigDecimal(BigInteger.ONE.shiftLeft(s)), mw);
        }
        BigDecimal eps = BigDecimal.ONE.movePointLeft(wp);
        BigDecimal term = BigDecimal.ONE, sum = BigDecimal.ONE;
        for (int k = 1; ; k++) {
            term = term.multiply(r, mw).divide(BigDecimal.valueOf(k), mw);
            sum = sum.add(term, mw);
            if (term.abs().compareTo(eps) < 0) break;
            if ((k & 31) == 0) c.check();
        }
        for (int i = 0; i < s; i++) sum = sum.multiply(sum, mw);
        return sum.round(new MathContext(prec));
    }

    private static BigDecimal lnSmall(Ctx c, BigDecimal m, int wp) {
        MathContext mw = new MathContext(wp);
        BigDecimal z = m.subtract(BigDecimal.ONE).divide(m.add(BigDecimal.ONE), mw);
        if (z.signum() == 0) return BigDecimal.ZERO;
        BigDecimal z2 = z.multiply(z, mw);
        BigDecimal eps = BigDecimal.ONE.movePointLeft(wp + 2);
        BigDecimal pw = z, sum = z;
        for (int k = 3; ; k += 2) {
            pw = pw.multiply(z2, mw);
            BigDecimal t = pw.divide(BigDecimal.valueOf(k), mw);
            sum = sum.add(t, mw);
            if (t.abs().compareTo(eps) < 0) break;
            if ((k & 63) == 1) c.check();
        }
        return sum.multiply(BigDecimal.valueOf(2), mw);
    }

    /** Natural logarithm of x &gt; 0. */
    static BigDecimal ln(Ctx c, BigDecimal x, int prec) {
        if (x.compareTo(BigDecimal.ONE) == 0) return BigDecimal.ZERO;
        int p = x.precision() - x.scale();
        int wp = prec + 15 + String.valueOf(Math.abs(p)).length();
        MathContext mw = new MathContext(wp);
        if (x.subtract(BigDecimal.ONE).abs().compareTo(new BigDecimal("0.3")) < 0) {
            return lnSmall(c, x, wp).round(new MathContext(prec));
        }
        BigDecimal y = x.movePointLeft(p);
        int k = (int) Math.round(Math.log(y.doubleValue()) / Math.log(2));
        BigDecimal m = k >= 0 ? y.divide(BigDecimal.valueOf(1L << k), mw) : y.multiply(BigDecimal.valueOf(1L << -k), mw);
        BigDecimal res = lnSmall(c, m, wp);
        if (k != 0) res = res.add(ln2(c, wp).multiply(BigDecimal.valueOf(k), mw), mw);
        if (p != 0) res = res.add(ln10(c, wp).multiply(BigDecimal.valueOf(p), mw), mw);
        return res.round(new MathContext(prec));
    }

    // ---- trig ----

    /** sin (cos=false) or cos (cos=true) of x radians. */
    static BigDecimal sinCos(Ctx c, BigDecimal x, int prec, boolean cos) {
        int mag = Math.max(0, x.precision() - x.scale());
        int wp = prec + mag + 15;
        MathContext mw = new MathContext(wp);
        BigDecimal pi = pi(c, wp);
        BigDecimal twoPi = pi.multiply(BigDecimal.valueOf(2), mw);
        BigDecimal r = mag > 0 ? x.remainder(twoPi, mw) : x;
        if (r.compareTo(pi) > 0) r = r.subtract(twoPi, mw);
        if (r.compareTo(pi.negate()) < 0) r = r.add(twoPi, mw);
        BigDecimal r2 = r.multiply(r, mw);
        BigDecimal term = cos ? BigDecimal.ONE : r;
        BigDecimal sum = term;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(wp);
        for (int k = cos ? 1 : 2; ; k += 2) {
            // sin: term_{k} = -term * r2 / ((k)(k+1)) with k = 2,4,... ; cos: k = 1,3,...
            term = term.multiply(r2, mw).divide(BigDecimal.valueOf((long) k * (k + 1)), mw).negate();
            sum = sum.add(term, mw);
            if (term.abs().compareTo(eps) < 0) break;
            if ((k & 31) == 1) c.check();
        }
        return sum.round(new MathContext(prec));
    }

    static BigDecimal atan(Ctx c, BigDecimal x, int prec) {
        if (x.signum() == 0) return BigDecimal.ZERO;
        int wp = prec + 20;
        MathContext mw = new MathContext(wp);
        boolean neg = x.signum() < 0;
        x = x.abs();
        boolean inv = false;
        if (x.compareTo(BigDecimal.ONE) > 0) {
            x = BigDecimal.ONE.divide(x, mw);
            inv = true;
        }
        int h = 0;
        BigDecimal tenth = new BigDecimal("0.1");
        while (x.compareTo(tenth) > 0) {
            BigDecimal s = sqrt(c, BigDecimal.ONE.add(x.multiply(x, mw), mw), wp);
            x = x.divide(BigDecimal.ONE.add(s, mw), mw);
            h++;
        }
        BigDecimal x2 = x.multiply(x, mw);
        BigDecimal pw = x, sum = x;
        BigDecimal eps = BigDecimal.ONE.movePointLeft(wp);
        for (int k = 3; ; k += 2) {
            pw = pw.multiply(x2, mw).negate();
            BigDecimal t = pw.divide(BigDecimal.valueOf(k), mw);
            sum = sum.add(t, mw);
            if (t.abs().compareTo(eps) < 0) break;
            if ((k & 63) == 1) c.check();
        }
        sum = sum.multiply(new BigDecimal(BigInteger.ONE.shiftLeft(h)), mw);
        if (inv) sum = pi(c, wp).divide(BigDecimal.valueOf(2), mw).subtract(sum, mw);
        if (neg) sum = sum.negate();
        return sum.round(new MathContext(prec));
    }

    static BigDecimal round(BigDecimal v, int prec) {
        return v.round(new MathContext(prec, RoundingMode.HALF_EVEN));
    }
}
