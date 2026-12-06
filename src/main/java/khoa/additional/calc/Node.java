package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;

/** AST node. Every node can be evaluated exactly (Num) or in plain doubles (for numeric scanning). */
abstract class Node {
    int pos;
    boolean hasUnk;
    boolean sigUnk;

    abstract Num eval(Env e);

    abstract double evalD(Env e);

    /** Evaluation environment. */
    static final class Env {
        final Ctx ctx;
        final Ctx fast;
        final Num[] slot;
        final Num[] unk;
        final double[] slotD;
        final double[] unkD;

        Env(Ctx c, int slots, int unks) {
            ctx = c;
            fast = c.withPrec(25);
            slot = new Num[Math.max(slots, 1)];
            unk = new Num[Math.max(unks, 1)];
            slotD = new double[Math.max(slots, 1)];
            unkD = new double[Math.max(unks, 1)];
            Arrays.fill(unkD, Double.NaN);
        }
    }

    static double d(Num v) {
        return v.toDouble();
    }

    static final class Const extends Node {
        final Num v;

        Const(Num v) {
            this.v = v;
        }

        Num eval(Env e) {
            return v;
        }

        double evalD(Env e) {
            return v.toDouble();
        }
    }

    /** Named constant: 'p' = pi, 'e' = Euler's number. */
    static final class Cst extends Node {
        final char kind;

        Cst(char k) {
            kind = k;
        }

        Num eval(Env e) {
            Ctx c = e.ctx;
            return Num.approx(kind == 'p' ? BigMath.pi(c, c.prec) : BigMath.e(c, c.prec));
        }

        double evalD(Env e) {
            return kind == 'p' ? Math.PI : Math.E;
        }
    }

    static final class Unk extends Node {
        final int idx;
        final String name;

        Unk(int idx, String name) {
            this.idx = idx;
            this.name = name;
            hasUnk = true;
        }

        Num eval(Env e) {
            Num v = e.unk[idx];
            if (v == null) throw new CalcException("Unknown name '" + name + "'", pos);
            return v;
        }

        double evalD(Env e) {
            return e.unkD[idx];
        }
    }

    static final class Slot extends Node {
        final int slot;

        Slot(int s) {
            slot = s;
        }

        Num eval(Env e) {
            return e.slot[slot];
        }

        double evalD(Env e) {
            return e.slotD[slot];
        }
    }

    static final class Neg extends Node {
        final Node a;

        Neg(Node a) {
            this.a = a;
            hasUnk = a.hasUnk;
            sigUnk = a.sigUnk;
        }

        Num eval(Env e) {
            Num v = a.eval(e);
            return v.neg();
        }

        double evalD(Env e) {
            return -a.evalD(e);
        }
    }

    static final class Bin extends Node {
        final char op;
        final Node l, r;

        Bin(char op, Node l, Node r, int pos) {
            this.op = op;
            this.l = l;
            this.r = r;
            this.pos = pos;
            hasUnk = l.hasUnk || r.hasUnk;
            sigUnk = l.sigUnk || r.sigUnk;
        }

        Num eval(Env e) {
            Num a = l.eval(e), b = r.eval(e);
            Ctx c = e.ctx;
            try {
                switch (op) {
                    case '+': return c.add(a, b);
                    case '-': return c.sub(a, b);
                    case '*': return c.mul(a, b);
                    case '/': return c.div(a, b);
                    case '%': return c.mod(a, b);
                    default: return c.pow(a, b);
                }
            } catch (CalcException ex) {
                throw ex.at(pos);
            }
        }

        double evalD(Env e) {
            double a = l.evalD(e), b = r.evalD(e);
            switch (op) {
                case '+': return a + b;
                case '-': return a - b;
                case '*': return a * b;
                case '/': return a / b;
                case '%': return b == 0 ? Double.NaN : a - b * Math.floor(a / b);
                default: return powD(a, b);
            }
        }
    }

    static double powD(double a, double b) {
        if (a < 0 && b != Math.rint(b)) {
            double q = 1 / b;
            if (Math.abs(q - Math.rint(q)) < 1e-12 && ((long) Math.rint(q) & 1) == 1) return -Math.pow(-a, b);
            return Double.NaN;
        }
        return Math.pow(a, b);
    }

    static final class Fact extends Node {
        final Node a;

        Fact(Node a, int pos) {
            this.a = a;
            this.pos = pos;
            hasUnk = a.hasUnk;
            sigUnk = a.sigUnk;
        }

        Num eval(Env e) {
            Num v = a.eval(e);
            try {
                return e.ctx.factorial(v);
            } catch (CalcException ex) {
                throw ex.at(pos);
            }
        }

        double evalD(Env e) {
            double v = a.evalD(e);
            if (v < 0 || v != Math.rint(v) || v > 170) return v > 170 && v == Math.rint(v) ? Double.POSITIVE_INFINITY : Double.NaN;
            double r = 1;
            for (int i = 2; i <= (int) v; i++) r *= i;
            return r;
        }
    }

    static final class Call extends Node {
        final String fn;
        final Node[] args;

        Call(String fn, Node[] args, int pos) {
            this.fn = fn;
            this.args = args;
            this.pos = pos;
            for (Node n : args) {
                hasUnk |= n.hasUnk;
                sigUnk |= n.sigUnk;
            }
        }

        Num eval(Env e) {
            Num[] v = new Num[args.length];
            for (int i = 0; i < v.length; i++) v[i] = args[i].eval(e);
            try {
                return e.ctx.call(fn, v);
            } catch (CalcException ex) {
                throw ex.at(pos);
            }
        }

        double evalD(Env e) {
            double[] v = new double[args.length];
            for (int i = 0; i < v.length; i++) v[i] = args[i].evalD(e);
            boolean deg = e.ctx.deg;
            double x = v[0];
            switch (fn) {
                case "sqrt": return Math.sqrt(x);
                case "cbrt": return Math.cbrt(x);
                case "abs": return Math.abs(x);
                case "floor": return Math.floor(x);
                case "ceil": return Math.ceil(x);
                case "trunc": return x < 0 ? Math.ceil(x) : Math.floor(x);
                case "sign": return Math.signum(x);
                case "sin": return Math.sin(deg ? Math.toRadians(x) : x);
                case "cos": return Math.cos(deg ? Math.toRadians(x) : x);
                case "tan": return Math.tan(deg ? Math.toRadians(x) : x);
                case "asin": return deg ? Math.toDegrees(Math.asin(x)) : Math.asin(x);
                case "acos": return deg ? Math.toDegrees(Math.acos(x)) : Math.acos(x);
                case "atan": return deg ? Math.toDegrees(Math.atan(x)) : Math.atan(x);
                case "atan2": return deg ? Math.toDegrees(Math.atan2(x, v[1])) : Math.atan2(x, v[1]);
                case "sinh": return Math.sinh(x);
                case "cosh": return Math.cosh(x);
                case "tanh": return Math.tanh(x);
                case "exp": return Math.exp(x);
                case "ln": return Math.log(x);
                case "log10": return Math.log10(x);
                case "log2": return Math.log(x) / Math.log(2);
                case "log": return v.length == 1 ? Math.log10(x) : Math.log(x) / Math.log(v[1]);
                case "pow": return powD(x, v[1]);
                case "mod": return v[1] == 0 ? Double.NaN : x - v[1] * Math.floor(x / v[1]);
                case "div": return v[1] == 0 ? Double.NaN : Math.floor(x / v[1]);
                case "min": {
                    double m = x;
                    for (double y : v) m = Math.min(m, y);
                    return m;
                }
                case "max": {
                    double m = x;
                    for (double y : v) m = Math.max(m, y);
                    return m;
                }
                default: break;
            }
            Num[] nv = new Num[v.length];
            try {
                for (int i = 0; i < v.length; i++) nv[i] = Num.fromDouble(v[i]);
                return e.fast.call(fn, nv).toDouble();
            } catch (CalcException | ArithmeticException ex) {
                return Double.NaN;
            }
        }
    }

    /** sigma / prod. */
    static final class Sig extends Node {
        final boolean prod;
        final Node body, from, to;
        final int slot;

        Sig(boolean prod, Node body, int slot, Node from, Node to, int pos) {
            this.prod = prod;
            this.body = body;
            this.slot = slot;
            this.from = from;
            this.to = to;
            this.pos = pos;
            hasUnk = body.hasUnk || from.hasUnk || to.hasUnk;
            sigUnk = hasUnk || body.sigUnk;
        }

        Num eval(Env e) {
            Ctx c = e.ctx;
            Num lo = from.eval(e), hi = to.eval(e);
            try {
                BigInteger a = c.needInt(lo, prod ? "prod" : "sigma"), b = c.needInt(hi, prod ? "prod" : "sigma");
                BigInteger cnt = b.subtract(a).add(BigInteger.ONE);
                if (cnt.signum() <= 0) return prod ? Num.ONE : Num.ZERO;
                if (cnt.compareTo(BigInteger.valueOf(c.opt.maxSigmaTerms)) > 0) {
                    throw new CalcException((prod ? "prod" : "sigma") + " has " + cnt + " terms (limit " + c.opt.maxSigmaTerms + ")");
                }
                long n = cnt.longValueExact();
                Num acc = prod ? Num.ONE : Num.ZERO;
                boolean small = a.bitLength() < 62 && b.bitLength() < 62;
                long i0 = small ? a.longValueExact() : 0;
                BigInteger bi = a;
                Num saved = e.slot[slot];
                for (long k = 0; k < n; k++) {
                    if ((k & 127) == 0) c.check();
                    e.slot[slot] = small ? Num.of(i0 + k) : Num.of(bi);
                    if (!small) bi = bi.add(BigInteger.ONE);
                    Num t = body.eval(e);
                    acc = prod ? c.mul(acc, t) : c.add(acc, t);
                }
                e.slot[slot] = saved;
                return acc;
            } catch (CalcException ex) {
                throw ex.at(pos);
            }
        }

        double evalD(Env e) {
            double lo = from.evalD(e), hi = to.evalD(e);
            if (Double.isNaN(lo) || Double.isNaN(hi) || hi - lo > 20000) return Double.NaN;
            double acc = prod ? 1 : 0;
            double saved = e.slotD[slot];
            for (long i = (long) lo; i <= (long) hi; i++) {
                e.slotD[slot] = i;
                double t = body.evalD(e);
                acc = prod ? acc * t : acc + t;
            }
            e.slotD[slot] = saved;
            return acc;
        }
    }

    static BigDecimal unused() {
        return BigDecimal.ZERO;
    }
}
