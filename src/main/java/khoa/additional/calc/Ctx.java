package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/**
 * Evaluation context: limits, deadline, working precision and all arithmetic / function semantics.
 * One instance per evaluate() call; contains no mutable shared state.
 */
final class Ctx {
    static final Map<String, int[]> FN = new HashMap<>();

    private static void fn(String name, int min, int max) {
        FN.put(name, new int[] {min, max});
    }

    static {
        for (String s : new String[] {"sqrt", "cbrt", "abs", "floor", "ceil", "trunc", "sign", "fact", "sin", "cos", "tan", "asin", "acos",
            "atan", "sinh", "cosh", "tanh", "exp", "ln", "log2", "log10", "fib"}) fn(s, 1, 1);
        for (String s : new String[] {"root", "mod", "div", "atan2", "pow", "ncr", "npr"}) fn(s, 2, 2);
        fn("round", 1, 2);
        fn("log", 1, 2);
        fn("min", 1, 99);
        fn("max", 1, 99);
        fn("gcd", 2, 99);
        fn("lcm", 2, 99);
        fn("sigma", 4, 4);
        fn("sum", 4, 4);
        fn("prod", 4, 4);
    }

    final CalcOptions opt;
    final long deadline;
    final int prec;
    final MathContext mc;
    final int maxDigits;
    final long maxBits;
    final long lowBits;
    final boolean deg;

    Ctx(CalcOptions o, long deadlineNanos) {
        this(o, deadlineNanos, Math.max(40, Math.max(0, Math.min(o.decimals, 1000)) + 30));
    }

    private Ctx(CalcOptions o, long deadlineNanos, int prec) {
        this.opt = o;
        this.deadline = deadlineNanos;
        this.prec = prec;
        this.mc = new MathContext(prec);
        this.maxDigits = Math.max(10, o.maxDigits);
        this.maxBits = (long) (this.maxDigits * 3.3219281) + 64;
        this.lowBits = (long) ((this.maxDigits - 3) * 3.3219281);
        this.deg = o.degrees;
    }

    Ctx withPrec(int p) {
        return new Ctx(opt, deadline, p);
    }

    void check() {
        if (System.nanoTime() - deadline > 0) throw new CalcException("Time limit exceeded (" + opt.maxMillis + " ms)");
    }

    // ---- size helpers ----

    static double log10(BigInteger v) {
        v = v.abs();
        if (v.signum() == 0) return Double.NEGATIVE_INFINITY;
        int bl = v.bitLength();
        if (bl < 1000) return Math.log10(v.doubleValue());
        int sh = bl - 900;
        return Math.log10(v.shiftRight(sh).doubleValue()) + sh * 0.30102999566398;
    }

    /** Signed log10 of a positive number. */
    static double lg(Num x) {
        if (x.a == null) return log10(x.n) - log10(x.d);
        return log10(x.a.unscaledValue()) - x.a.scale();
    }

    /** log10 of the larger of |numerator|, denominator (size of the representation). */
    static double sizeLog(Num x) {
        if (x.a == null) return Math.max(log10(x.n), log10(x.d));
        return Math.abs(lg(x.abs()));
    }

    CalcException tooBig(double digits) {
        return new CalcException("Result would have about " + (long) Math.min(digits, 9e18) + " digits (limit " + maxDigits + ")");
    }

    Num norm(Num x) {
        if (x.a == null) {
            if (x.n.bitLength() > lowBits || x.d.bitLength() > lowBits) {
                double ln = Math.max(log10(x.n), log10(x.d));
                if (ln >= maxDigits - 1e-9) throw tooBig(ln + 1);
            }
        } else {
            long mag = (long) x.a.precision() - x.a.scale();
            if (mag > maxDigits + 1) throw tooBig(mag);
        }
        return x;
    }

    Num fromBD(BigDecimal b) {
        return norm(Num.approx(b));
    }

    BigDecimal bd(Num x) {
        if (x.a != null) return x.a;
        if (x.d.equals(BigInteger.ONE)) return new BigDecimal(x.n);
        return new BigDecimal(x.n).divide(new BigDecimal(x.d), mc);
    }

    // ---- basic arithmetic ----

    Num add(Num x, Num y) {
        if (x.a == null && y.a == null) return norm(Num.eAdd(x, y));
        return fromBD(bd(x).add(bd(y), mc));
    }

    Num sub(Num x, Num y) {
        if (x.a == null && y.a == null) return norm(Num.eSub(x, y));
        return fromBD(bd(x).subtract(bd(y), mc));
    }

    Num mul(Num x, Num y) {
        if (x.a == null && y.a == null) return norm(Num.eMul(x, y));
        return fromBD(bd(x).multiply(bd(y), mc));
    }

    Num div(Num x, Num y) {
        if (y.signum() == 0) throw new CalcException("Division by zero");
        if (x.a == null && y.a == null) return norm(Num.eDiv(x, y));
        return fromBD(bd(x).divide(bd(y), mc));
    }

    int cmp(Num x, Num y) {
        if (x.a == null && y.a == null) return Num.eCmp(x, y);
        return bd(x).compareTo(bd(y));
    }

    /** Comparison treating approximate values closer than ~10^-(prec-10) as equal. */
    int cmpTol(Num x, Num y) {
        if (x.a == null && y.a == null) return Num.eCmp(x, y);
        BigDecimal bx = bd(x), by = bd(y);
        BigDecimal diff = bx.subtract(by);
        BigDecimal scale = bx.abs().max(by.abs()).max(BigDecimal.ONE);
        BigDecimal tol = scale.movePointLeft(Math.max(10, prec - 10));
        if (diff.abs().compareTo(tol) <= 0) return 0;
        return diff.signum();
    }

    /** Floor division quotient as an integer (floor(x / y)). */
    Num floorDiv(Num x, Num y) {
        if (y.signum() == 0) throw new CalcException("Division by zero (modulo)");
        if (x.a == null && y.a == null) {
            Num q = Num.eDiv(x, y);
            return Num.of(q.floorInt());
        }
        BigDecimal q = bd(x).divide(bd(y), mc);
        if ((long) q.precision() - q.scale() > prec - 2) throw new CalcException("Operands too large for approximate division");
        return Num.of(q.setScale(0, RoundingMode.FLOOR).toBigIntegerExact());
    }

    /** Remainder with the sign of the divisor (floor modulo): x - y*floor(x/y). */
    Num mod(Num x, Num y) {
        Num q = floorDiv(x, y);
        return sub(x, mul(y, q));
    }

    // ---- powers ----

    Num powInt(Num x, BigInteger e) {
        if (e.signum() == 0) return Num.ONE;
        if (x.a == null) {
            if (x.n.signum() == 0) {
                if (e.signum() < 0) throw new CalcException("Division by zero");
                return Num.ZERO;
            }
            if (x.d.equals(BigInteger.ONE)) {
                if (x.n.equals(BigInteger.ONE)) return Num.ONE;
                if (x.n.equals(BigInteger.ONE.negate())) return e.testBit(0) ? x : Num.ONE;
            }
            if (e.bitLength() > 40) throw new CalcException("Exponent too large");
            long k = e.abs().longValueExact();
            double lgv = k * Math.max(log10(x.n), log10(x.d));
            if (lgv >= maxDigits - 1e-9) throw tooBig(lgv + 1);
            if (k > Integer.MAX_VALUE) throw tooBig(lgv);
            int ki = (int) k;
            check();
            BigInteger pn = x.n.pow(ki), pd = x.d.pow(ki);
            if (e.signum() < 0) {
                if (pn.signum() < 0) {
                    pn = pn.negate();
                    pd = pd.negate();
                }
                return norm(Num.raw(pd, pn));
            }
            return norm(Num.raw(pn, pd));
        }
        BigDecimal b = x.a;
        if (b.signum() == 0) {
            if (e.signum() < 0) throw new CalcException("Division by zero");
            return Num.ZERO;
        }
        if (e.bitLength() > 40) throw new CalcException("Exponent too large");
        long k = e.abs().longValueExact();
        double lgv = k * lg(x.abs());
        if (Math.abs(lgv) >= maxDigits - 1e-9) throw tooBig(Math.abs(lgv) + 1);
        BigDecimal r = b.pow((int) k, mc);
        if (e.signum() < 0) r = BigDecimal.ONE.divide(r, mc);
        return fromBD(r);
    }

    static BigInteger iroot(BigInteger a, int q) {
        if (a.signum() == 0 || a.equals(BigInteger.ONE) || q == 1) return a;
        int bl = a.bitLength();
        if (q > bl) return null;
        if (q == 2) {
            BigInteger r = a.sqrt();
            return r.multiply(r).equals(a) ? r : null;
        }
        BigInteger x = BigInteger.ONE.shiftLeft(bl / q + 1);
        BigInteger qm1 = BigInteger.valueOf(q - 1), bq = BigInteger.valueOf(q);
        while (true) {
            BigInteger y = qm1.multiply(x).add(a.divide(x.pow(q - 1))).divide(bq);
            if (y.compareTo(x) >= 0) break;
            x = y;
        }
        return x.pow(q).equals(a) ? x : null;
    }

    /** Exact q-th root of an exact rational (sign allowed for odd q), or null. */
    Num exactRoot(Num x, int q) {
        boolean neg = x.signum() < 0;
        if (neg && (q & 1) == 0) return null;
        BigInteger rn = iroot(x.n.abs(), q);
        if (rn == null) return null;
        BigInteger rd = iroot(x.d, q);
        if (rd == null) return null;
        return Num.raw(neg ? rn.negate() : rn, rd);
    }

    Num pow(Num x, Num y) {
        if (y.a == null && y.d.equals(BigInteger.ONE)) return powInt(x, y.n);
        if (y.a == null && x.a == null) {
            if (x.signum() == 0) {
                if (y.signum() > 0) return Num.ZERO;
                throw new CalcException("Division by zero");
            }
            BigInteger p = y.n, q = y.d;
            double lgv = Math.abs(p.doubleValue() / q.doubleValue()) * Math.max(log10(x.n), log10(x.d));
            if (lgv >= maxDigits - 1e-9) throw tooBig(lgv + 1);
            if (q.bitLength() < 31) {
                Num r = exactRoot(x, q.intValue());
                if (r != null) return powInt(r, p);
                if (x.signum() < 0) {
                    if (!q.testBit(0)) throw new CalcException("Negative base with a fractional exponent (real numbers only)");
                    Num r2 = pow(x.neg(), y);
                    return p.testBit(0) ? r2.neg() : r2;
                }
            } else if (x.signum() < 0) {
                throw new CalcException("Negative base with a fractional exponent (real numbers only)");
            }
        }
        BigDecimal bx = bd(x), by = bd(y);
        if (bx.signum() == 0) {
            if (by.signum() > 0) return Num.ZERO;
            throw new CalcException("Division by zero");
        }
        if (bx.signum() < 0 && y.a == null && !y.isInt() && y.d.testBit(0)) {
            Num r = pow(Num.approx(bx.negate()), y);
            return y.n.testBit(0) ? r.neg() : r;
        }
        if (bx.signum() < 0) {
            BigDecimal st = by.stripTrailingZeros();
            if (st.scale() <= 0) return powInt(x, st.toBigIntegerExact());
            throw new CalcException("Negative base with a fractional exponent (real numbers only)");
        }
        BigDecimal t = by.multiply(BigMath.ln(this, bx, prec + 5), new MathContext(prec + 5));
        if (t.compareTo(BigDecimal.valueOf(maxDigits * 2.3026 + 10)) > 0) throw tooBig(t.doubleValue() / 2.3026);
        if (t.compareTo(BigDecimal.valueOf(-(maxDigits * 2.3026 + 10))) < 0) return fromBD(BigDecimal.ZERO);
        return fromBD(BigMath.exp(this, t, prec));
    }

    Num sqrt(Num x) {
        if (x.signum() < 0) throw new CalcException("sqrt of a negative number (real numbers only)");
        if (x.a == null) {
            BigInteger sn = x.n.sqrt(), sd = x.d.sqrt();
            if (sn.multiply(sn).equals(x.n) && sd.multiply(sd).equals(x.d)) return Num.raw(sn, sd);
        }
        return fromBD(BigMath.sqrt(this, bd(x), prec));
    }

    // ---- integer helpers ----

    BigInteger needInt(Num x, String fn) {
        if (x.a == null && x.d.equals(BigInteger.ONE)) return x.n;
        throw new CalcException(fn + " needs an integer argument");
    }

    Num factorial(Num x) {
        BigInteger n = needInt(x, "Factorial (!)");
        if (n.signum() < 0) throw new CalcException("Factorial of a negative number is undefined");
        if (n.bitLength() > 40) throw tooBig(1e18);
        long m = n.longValueExact();
        if (m >= 2) {
            double digits = (m * Math.log(m) - m + 0.5 * Math.log(2 * Math.PI * m)) / Math.log(10);
            if (digits > maxDigits + 1) throw tooBig(digits);
        }
        return norm(Num.of(prodRange(1, m)));
    }

    BigInteger prodRange(long lo, long hi) {
        if (lo > hi) return BigInteger.ONE;
        if (hi - lo < 12) {
            BigInteger r = BigInteger.valueOf(lo);
            for (long i = lo + 1; i <= hi; i++) r = r.multiply(BigInteger.valueOf(i));
            return r;
        }
        check();
        long mid = (lo + hi) >>> 1;
        return prodRange(lo, mid).multiply(prodRange(mid + 1, hi));
    }

    Num ncr(Num nn, Num kk) {
        BigInteger n = needInt(nn, "nCr"), k = needInt(kk, "nCr");
        if (n.signum() < 0 || k.signum() < 0 || k.compareTo(n) > 0) throw new CalcException("nCr needs 0 <= k <= n");
        BigInteger k2 = k.min(n.subtract(k));
        if (k2.bitLength() > 40) throw tooBig(1e18);
        long kl = k2.longValueExact();
        BigInteger base = n.subtract(k2);
        BigInteger r = BigInteger.ONE;
        for (long i = 1; i <= kl; i++) {
            r = r.multiply(base.add(BigInteger.valueOf(i))).divide(BigInteger.valueOf(i));
            if ((i & 63) == 0) check();
            if (r.bitLength() > maxBits) throw tooBig(log10(r));
        }
        return Num.of(r);
    }

    Num npr(Num nn, Num rr) {
        BigInteger n = needInt(nn, "nPr"), r = needInt(rr, "nPr");
        if (n.signum() < 0 || r.signum() < 0 || r.compareTo(n) > 0) throw new CalcException("nPr needs 0 <= r <= n");
        if (r.bitLength() > 40) throw tooBig(1e18);
        long rl = r.longValueExact();
        BigInteger res = BigInteger.ONE;
        for (long i = 0; i < rl; i++) {
            res = res.multiply(n.subtract(BigInteger.valueOf(i)));
            if ((i & 63) == 0) check();
            if (res.bitLength() > maxBits) throw tooBig(log10(res));
        }
        return Num.of(res);
    }

    Num fib(Num x) {
        BigInteger n = needInt(x, "fib");
        boolean negEven = n.signum() < 0 && !n.testBit(0);
        n = n.abs();
        if (n.bitLength() > 40) throw tooBig(1e18);
        long m = n.longValueExact();
        if (m * 0.20899 > maxDigits + 1) throw tooBig(m * 0.20899);
        BigInteger a = BigInteger.ZERO, b = BigInteger.ONE;
        for (int i = 63 - Long.numberOfLeadingZeros(Math.max(m, 1)); i >= 0 && m > 0; i--) {
            BigInteger t = b.shiftLeft(1).subtract(a);
            BigInteger c2 = a.multiply(t);
            BigInteger d2 = a.multiply(a).add(b.multiply(b));
            if (((m >> i) & 1) == 0) {
                a = c2;
                b = d2;
            } else {
                a = d2;
                b = c2.add(d2);
            }
            check();
        }
        return Num.of(negEven ? a.negate() : a);
    }

    // ---- logs / trig ----

    Num exactLog(Num x, Num b) {
        if (x.a != null || b.a != null) return null;
        if (x.eq(Num.ONE)) return Num.ZERO;
        double lx = lg(x), lb = lg(b);
        if (lb == 0 || Math.abs(lx) > 1e7) return null;
        double kd = lx / lb;
        long k = Math.round(kd);
        if (k == 0 || Math.abs(kd - k) > 1e-6) return null;
        if (Math.abs(k) * sizeLog(b) > maxDigits) return null;
        Num p = powInt(b, BigInteger.valueOf(k));
        return p.eq(x) ? Num.of(k) : null;
    }

    BigDecimal ln(Num x) {
        if (x.signum() <= 0) throw new CalcException("ln/log of a non-positive number (real numbers only)");
        return BigMath.ln(this, bd(x), prec + 5);
    }

    Num log(Num x, Num base) {
        if (x.signum() <= 0) throw new CalcException("ln/log of a non-positive number (real numbers only)");
        if (base.signum() <= 0 || cmp(base, Num.ONE) == 0) throw new CalcException("log base must be positive and not 1");
        Num ex = exactLog(x, base);
        if (ex != null) return ex;
        MathContext m = new MathContext(prec + 5);
        return fromBD(ln(x).divide(ln(base), m).round(mc));
    }

    private BigDecimal radians(Num x) {
        BigDecimal v = bd(x);
        if (!deg) return v;
        MathContext m = new MathContext(prec + 10);
        return v.multiply(BigMath.pi(this, prec + 10), m).divide(BigDecimal.valueOf(180), m);
    }

    private Num fromRadians(BigDecimal r) {
        if (!deg) return fromBD(r.round(mc));
        MathContext m = new MathContext(prec + 10);
        return fromBD(r.multiply(BigDecimal.valueOf(180), m).divide(BigMath.pi(this, prec + 10), m).round(mc));
    }

    private static final int[][] SIN30 = {{0, 1}, {1, 2}, {0, 0}, {1, 1}, {0, 0}, {1, 2}, {0, 1}, {-1, 2}, {0, 0}, {-1, 1}, {0, 0}, {-1, 2}};

    /** Exact sine for exact degree arguments that are multiples of 30 with rational result, else null. */
    private Num sinDegExact(Num x) {
        Num r = mod(x, Num.of(360));
        Num t = Num.eDiv(r, Num.of(30));
        if (!t.isInt()) return null;
        int k = t.n.intValue();
        int[] e = SIN30[k];
        if (e[0] == 0 && e[1] == 0) return null;
        return e[0] == 0 ? Num.ZERO : Num.ratio(BigInteger.valueOf(e[0]), BigInteger.valueOf(e[1]));
    }

    Num sin(Num x) {
        if (x.a == null) {
            if (x.n.signum() == 0) return Num.ZERO;
            if (deg) {
                Num s = sinDegExact(x);
                if (s != null) return s;
            }
        }
        return fromBD(BigMath.sinCos(this, radians(x), prec, false));
    }

    Num cos(Num x) {
        if (x.a == null) {
            if (x.n.signum() == 0) return Num.ONE;
            if (deg) {
                Num s = sinDegExact(Num.eAdd(x, Num.of(90)));
                if (s != null) return s;
            }
        }
        return fromBD(BigMath.sinCos(this, radians(x), prec, true));
    }

    Num tan(Num x) {
        if (x.a == null) {
            if (x.n.signum() == 0) return Num.ZERO;
            if (deg) {
                Num t = Num.eDiv(mod(x, Num.of(180)), Num.of(45));
                if (t.isInt()) {
                    int j = t.n.intValue();
                    if (j == 0) return Num.ZERO;
                    if (j == 1) return Num.ONE;
                    if (j == 2) throw new CalcException("tan is undefined at this angle");
                    return Num.MINUS_ONE;
                }
            }
        }
        BigDecimal r = radians(x);
        BigDecimal s = BigMath.sinCos(this, r, prec + 5, false), co = BigMath.sinCos(this, r, prec + 5, true);
        if (co.abs().compareTo(BigDecimal.ONE.movePointLeft(prec / 2)) < 0) throw new CalcException("tan is undefined at this angle");
        return fromBD(s.divide(co, mc));
    }

    private BigDecimal halfPi() {
        return BigMath.pi(this, prec + 10).divide(BigDecimal.valueOf(2), new MathContext(prec + 10));
    }

    Num asin(Num x) {
        if (x.signum() == 0) return Num.ZERO;
        BigDecimal v = bd(x);
        int c = v.abs().compareTo(BigDecimal.ONE);
        if (c > 0) throw new CalcException("asin is defined only for -1 <= x <= 1");
        if (c == 0) return fromRadians(v.signum() > 0 ? halfPi() : halfPi().negate());
        MathContext m = new MathContext(prec + 10);
        BigDecimal den = BigMath.sqrt(this, BigDecimal.ONE.subtract(v.multiply(v, m), m), prec + 10);
        return fromRadians(BigMath.atan(this, v.divide(den, m), prec + 5));
    }

    Num acos(Num x) {
        BigDecimal v = bd(x);
        int c = v.abs().compareTo(BigDecimal.ONE);
        if (c > 0) throw new CalcException("acos is defined only for -1 <= x <= 1");
        if (x.a == null && x.eq(Num.ONE)) return Num.ZERO;
        MathContext m = new MathContext(prec + 10);
        BigDecimal as;
        if (c == 0) as = v.signum() > 0 ? halfPi() : halfPi().negate();
        else {
            BigDecimal den = BigMath.sqrt(this, BigDecimal.ONE.subtract(v.multiply(v, m), m), prec + 10);
            as = v.signum() == 0 ? BigDecimal.ZERO : BigMath.atan(this, v.divide(den, m), prec + 5);
        }
        return fromRadians(halfPi().subtract(as, m));
    }

    Num atan(Num x) {
        if (x.signum() == 0) return Num.ZERO;
        return fromRadians(BigMath.atan(this, bd(x), prec + 5));
    }

    Num atan2(Num y, Num x) {
        if (x.signum() == 0 && y.signum() == 0) throw new CalcException("atan2(0, 0) is undefined");
        if (y.signum() == 0 && x.signum() > 0) return Num.ZERO;
        MathContext m = new MathContext(prec + 10);
        BigDecimal r;
        if (x.signum() == 0) r = y.signum() > 0 ? halfPi() : halfPi().negate();
        else {
            r = BigMath.atan(this, bd(y).divide(bd(x), m), prec + 5);
            if (x.signum() < 0) {
                BigDecimal pi = BigMath.pi(this, prec + 10);
                r = y.signum() >= 0 ? r.add(pi, m) : r.subtract(pi, m);
            }
        }
        return fromRadians(r);
    }

    Num exp(Num x) {
        if (x.signum() == 0 && x.a == null) return Num.ONE;
        BigDecimal v = bd(x);
        if (v.compareTo(BigDecimal.valueOf(maxDigits * 2.3026 + 10)) > 0) throw tooBig(v.doubleValue() / 2.3026);
        return fromBD(BigMath.exp(this, v, prec));
    }

    Num hyper(String fn, Num x) {
        BigDecimal v = bd(x);
        if (v.abs().compareTo(BigDecimal.valueOf(maxDigits * 2.3026 + 10)) > 0) {
            if (fn.equals("tanh")) return v.signum() > 0 ? Num.ONE : Num.MINUS_ONE;
            throw tooBig(v.abs().doubleValue() / 2.3026);
        }
        MathContext m = new MathContext(prec + 10);
        BigDecimal ep = BigMath.exp(this, v, prec + 10), en = BigDecimal.ONE.divide(ep, m);
        switch (fn) {
            case "sinh":
                if (x.signum() == 0) return Num.ZERO;
                return fromBD(ep.subtract(en, m).divide(BigDecimal.valueOf(2), m).round(mc));
            case "cosh":
                if (x.signum() == 0 && x.a == null) return Num.ONE;
                return fromBD(ep.add(en, m).divide(BigDecimal.valueOf(2), m).round(mc));
            default:
                if (x.signum() == 0) return Num.ZERO;
                return fromBD(ep.subtract(en, m).divide(ep.add(en, m), m).round(mc));
        }
    }

    // ---- rounding family ----

    Num intRound(Num x, RoundingMode rm) {
        if (x.a == null) {
            if (x.d.equals(BigInteger.ONE)) return x;
            BigDecimal b = new BigDecimal(x.n).divide(new BigDecimal(x.d), 0, rm);
            return Num.of(b.toBigIntegerExact());
        }
        return Num.of(x.a.setScale(0, rm).toBigIntegerExact());
    }

    Num round(Num x, Num digits) {
        BigInteger dg = digits == null ? BigInteger.ZERO : needInt(digits, "round");
        if (dg.bitLength() > 12 || dg.intValue() < 0 || dg.intValue() > 1000) throw new CalcException("round digits must be between 0 and 1000");
        int n = dg.intValue();
        if (x.a == null) {
            Num sc = Num.of(BigInteger.TEN.pow(n));
            Num r = intRound(Num.eMul(x, sc), RoundingMode.HALF_UP);
            return n == 0 ? r : norm(Num.eDiv(r, sc));
        }
        return n == 0 ? Num.of(x.a.setScale(0, RoundingMode.HALF_UP).toBigIntegerExact()) : fromBD(x.a.setScale(n, RoundingMode.HALF_UP));
    }

    // ---- function dispatch ----

    Num call(String fn, Num[] a) {
        switch (fn) {
            case "sqrt": return sqrt(a[0]);
            case "cbrt": return root(a[0], Num.of(3));
            case "root": return root(a[0], a[1]);
            case "abs": return a[0].abs();
            case "floor": return intRound(a[0], RoundingMode.FLOOR);
            case "ceil": return intRound(a[0], RoundingMode.CEILING);
            case "trunc": return intRound(a[0], RoundingMode.DOWN);
            case "round": return round(a[0], a.length > 1 ? a[1] : null);
            case "sign": return Num.of(a[0].signum());
            case "min": {
                Num m = a[0];
                for (int i = 1; i < a.length; i++) if (cmp(a[i], m) < 0) m = a[i];
                return m;
            }
            case "max": {
                Num m = a[0];
                for (int i = 1; i < a.length; i++) if (cmp(a[i], m) > 0) m = a[i];
                return m;
            }
            case "gcd": {
                BigInteger g = needInt(a[0], "gcd").abs();
                for (int i = 1; i < a.length; i++) g = g.gcd(needInt(a[i], "gcd"));
                return Num.of(g);
            }
            case "lcm": {
                BigInteger l = needInt(a[0], "lcm").abs();
                for (int i = 1; i < a.length; i++) {
                    BigInteger b = needInt(a[i], "lcm").abs();
                    if (l.signum() == 0 || b.signum() == 0) l = BigInteger.ZERO;
                    else l = l.divide(l.gcd(b)).multiply(b);
                    if (l.bitLength() > maxBits) throw tooBig(log10(l));
                }
                return Num.of(l);
            }
            case "mod": return mod(a[0], a[1]);
            case "div": return floorDiv(a[0], a[1]);
            case "fact": return factorial(a[0]);
            case "sin": return sin(a[0]);
            case "cos": return cos(a[0]);
            case "tan": return tan(a[0]);
            case "asin": return asin(a[0]);
            case "acos": return acos(a[0]);
            case "atan": return atan(a[0]);
            case "atan2": return atan2(a[0], a[1]);
            case "sinh": case "cosh": case "tanh": return hyper(fn, a[0]);
            case "exp": return exp(a[0]);
            case "ln": {
                if (a[0].signum() > 0 && a[0].a == null && a[0].eq(Num.ONE)) return Num.ZERO;
                return fromBD(ln(a[0]).round(mc));
            }
            case "log10": return log(a[0], Num.of(10));
            case "log2": return log(a[0], Num.TWO);
            case "log": return log(a[0], a.length > 1 ? a[1] : Num.of(10));
            case "pow": return pow(a[0], a[1]);
            case "ncr": return ncr(a[0], a[1]);
            case "npr": return npr(a[0], a[1]);
            case "fib": return fib(a[0]);
            default: throw new CalcException("Unknown function '" + fn + "'");
        }
    }

    Num root(Num x, Num n) {
        if (!n.isInt() || n.n.signum() <= 0) throw new CalcException("root degree must be a positive integer");
        if (n.n.equals(BigInteger.ONE)) return x;
        if (n.n.equals(BigInteger.TWO)) return sqrt(x);
        if (x.signum() < 0 && !n.n.testBit(0)) throw new CalcException("Even root of a negative number (real numbers only)");
        return pow(x, Num.ratio(BigInteger.ONE, n.n));
    }
}
