package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/**
 * Immutable number: either an exact normalised rational n/d (d &gt; 0, gcd = 1)
 * or an approximate BigDecimal.
 */
final class Num {
    static final Num ZERO = new Num(BigInteger.ZERO, BigInteger.ONE, null);
    static final Num ONE = new Num(BigInteger.ONE, BigInteger.ONE, null);
    static final Num TWO = new Num(BigInteger.TWO, BigInteger.ONE, null);
    static final Num MINUS_ONE = new Num(BigInteger.ONE.negate(), BigInteger.ONE, null);
    static final Num HALF = new Num(BigInteger.ONE, BigInteger.TWO, null);

    final BigInteger n, d;
    final BigDecimal a;

    private Num(BigInteger n, BigInteger d, BigDecimal a) {
        this.n = n;
        this.d = d;
        this.a = a;
    }

    static Num of(long v) {
        if (v == 0) return ZERO;
        if (v == 1) return ONE;
        return new Num(BigInteger.valueOf(v), BigInteger.ONE, null);
    }

    static Num of(BigInteger v) {
        return new Num(v, BigInteger.ONE, null);
    }

    static Num ratio(BigInteger n, BigInteger d) {
        if (d.signum() == 0) throw new CalcException("Division by zero");
        if (d.signum() < 0) {
            n = n.negate();
            d = d.negate();
        }
        if (!d.equals(BigInteger.ONE)) {
            BigInteger g = n.gcd(d);
            if (!g.equals(BigInteger.ONE)) {
                n = n.divide(g);
                d = d.divide(g);
            }
        }
        return new Num(n, d, null);
    }

    /** n/d that is already normalised (d &gt; 0, coprime). */
    static Num raw(BigInteger n, BigInteger d) {
        return new Num(n, d, null);
    }

    static Num approx(BigDecimal b) {
        return new Num(null, null, b);
    }

    /** Exact conversion of a BigDecimal value to a rational. */
    static Num exactOf(BigDecimal b) {
        BigInteger u = b.unscaledValue();
        int s = b.scale();
        if (s <= 0) return of(u.multiply(BigInteger.TEN.pow(-s)));
        return ratio(u, BigInteger.TEN.pow(s));
    }

    static Num fromDouble(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) throw new CalcException("Value out of range");
        if (v == Math.rint(v) && Math.abs(v) < 9e15) return of((long) v);
        return approx(new BigDecimal(v));
    }

    boolean exact() {
        return a == null;
    }

    boolean isInt() {
        return a == null && d.equals(BigInteger.ONE);
    }

    int signum() {
        return a == null ? n.signum() : a.signum();
    }

    boolean isZero() {
        return signum() == 0;
    }

    Num neg() {
        return a == null ? new Num(n.negate(), d, null) : approx(a.negate());
    }

    Num abs() {
        return signum() < 0 ? neg() : this;
    }

    double toDouble() {
        if (a != null) return a.doubleValue();
        if (n.bitLength() < 1000 && d.bitLength() < 1000) return n.doubleValue() / d.doubleValue();
        return new BigDecimal(n).divide(new BigDecimal(d), MathContext.DECIMAL64).doubleValue();
    }

    boolean eq(Num o) {
        return a == null && o.a == null && n.equals(o.n) && d.equals(o.d);
    }

    // ---- exact arithmetic (both operands must be exact) ----

    static Num eAdd(Num x, Num y) {
        if (x.d.equals(BigInteger.ONE) && y.d.equals(BigInteger.ONE)) return new Num(x.n.add(y.n), BigInteger.ONE, null);
        return ratio(x.n.multiply(y.d).add(y.n.multiply(x.d)), x.d.multiply(y.d));
    }

    static Num eSub(Num x, Num y) {
        if (x.d.equals(BigInteger.ONE) && y.d.equals(BigInteger.ONE)) return new Num(x.n.subtract(y.n), BigInteger.ONE, null);
        return ratio(x.n.multiply(y.d).subtract(y.n.multiply(x.d)), x.d.multiply(y.d));
    }

    static Num eMul(Num x, Num y) {
        if (x.d.equals(BigInteger.ONE) && y.d.equals(BigInteger.ONE)) return new Num(x.n.multiply(y.n), BigInteger.ONE, null);
        return ratio(x.n.multiply(y.n), x.d.multiply(y.d));
    }

    static Num eDiv(Num x, Num y) {
        if (y.n.signum() == 0) throw new CalcException("Division by zero");
        return ratio(x.n.multiply(y.d), x.d.multiply(y.n));
    }

    static int eCmp(Num x, Num y) {
        if (x.d.equals(y.d)) return x.n.compareTo(y.n);
        return x.n.multiply(y.d).compareTo(y.n.multiply(x.d));
    }

    /** floor(x) of an exact number as BigInteger. */
    BigInteger floorInt() {
        if (d.equals(BigInteger.ONE)) return n;
        return n.subtract(n.mod(d)).divide(d);
    }

    @Override
    public String toString() {
        return a != null ? "~" + a.toPlainString() : (d.equals(BigInteger.ONE) ? n.toString() : n + "/" + d);
    }
}
