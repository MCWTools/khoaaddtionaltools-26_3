package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/** Number formatting for display and copy text. */
final class Fmt {
    private Fmt() {}

    static final class F {
        String display, copy, fraction;
    }

    static int decimals(CalcOptions o) {
        return Math.max(0, Math.min(1000, o.decimals));
    }

    /** True when the exact rational has a terminating decimal expansion with at most `dec` digits. */
    static boolean terminating(Num x, int dec) {
        if (x.a != null || x.d.equals(BigInteger.ONE)) return true;
        return BigInteger.TEN.pow(dec).mod(x.d).signum() == 0;
    }

    /** Decimal text: exact terminating values are trimmed, everything else is rounded to dec digits. */
    static String decimal(Num x, int dec) {
        if (x.a == null) {
            if (x.d.equals(BigInteger.ONE)) return x.n.toString();
            BigDecimal b = new BigDecimal(x.n).divide(new BigDecimal(x.d), dec, RoundingMode.HALF_UP);
            if (terminating(x, dec)) {
                b = b.stripTrailingZeros();
                return b.scale() < 0 ? b.setScale(0).toPlainString() : b.toPlainString();
            }
            return b.toPlainString();
        }
        return x.a.setScale(dec, RoundingMode.HALF_UP).toPlainString();
    }

    static String shortenInt(String s, int limit) {
        boolean neg = s.startsWith("-");
        String dg = neg ? s.substring(1) : s;
        if (dg.length() <= limit) return s;
        return (neg ? "-" : "") + dg.substring(0, 20) + "..." + dg.substring(dg.length() - 20) + " (" + dg.length() + " digits)";
    }

    static String shortenDec(String s, int limit) {
        int dot = s.indexOf('.');
        if (dot < 0) return shortenInt(s, limit);
        String ip = s.substring(0, dot);
        String sh = shortenInt(ip, limit);
        return sh.equals(ip) ? s : sh + s.substring(dot);
    }

    static F num(Num x, CalcOptions o) {
        int dec = decimals(o), lim = Math.max(45, o.displayDigitsLimit);
        F f = new F();
        if (x.a == null && x.d.equals(BigInteger.ONE)) {
            f.copy = x.n.toString();
            f.display = shortenInt(f.copy, lim);
        } else if (x.a == null) {
            String dc = decimal(x, dec);
            f.copy = dc;
            if (terminating(x, dec)) {
                f.display = shortenDec(dc, lim);
            } else {
                f.display = shortenInt(x.n.toString(), lim) + "/" + shortenInt(x.d.toString(), lim) + " ≈ " + shortenDec(dc, lim);
                f.fraction = x.n + "/" + x.d;
            }
        } else {
            String dc = decimal(x, dec);
            f.copy = dc;
            f.display = "≈ " + shortenDec(dc, lim);
        }
        return f;
    }

    /** Text for an interval endpoint or complex component: exact fraction/decimal or approximate marker. */
    static String endpoint(Num x, CalcOptions o) {
        int dec = decimals(o);
        if (x.a != null) return "≈" + decimal(x, dec);
        if (x.d.equals(BigInteger.ONE) || terminating(x, dec)) return decimal(x, dec);
        return x.n + "/" + x.d;
    }

    /** "a + bi" style text of a complex number (parts exact or approximate). */
    static F complex(Num re, Num im, CalcOptions o) {
        int dec = decimals(o);
        boolean approx = re.a != null || im.a != null || !terminating(re, dec) || !terminating(im, dec);
        String rt = decimal(re, dec);
        Num aim = im.abs();
        String it = (aim.a == null && aim.eq(Num.ONE)) ? "" : decimal(aim, dec);
        String imag = it + "i";
        boolean reZero = re.signum() == 0 && re.a == null;
        String s;
        if (reZero) s = (im.signum() < 0 ? "-" : "") + imag;
        else s = rt + (im.signum() < 0 ? " - " : " + ") + imag;
        F f = new F();
        f.copy = s;
        f.display = approx ? "≈ " + s : s;
        return f;
    }
}
