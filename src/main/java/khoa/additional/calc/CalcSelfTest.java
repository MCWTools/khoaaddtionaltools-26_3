package khoa.additional.calc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.DoubleUnaryOperator;

/** Self test for the calculator engine: run with {@code java khoa.additional.calc.CalcSelfTest}. */
public final class CalcSelfTest {
    private CalcSelfTest() {}

    static final String AP = "≈ ";
    static final String PI62 = "3.14159265358979323846264338327950288419716939937510582097494459";
    static final String E62 = "2.71828182845904523536028747135266249775724709369995957496696762";
    static final String SQ2_62 = "1.41421356237309504880168872420969807856967187537694807317667973";

    static int total = 0, pass = 0;
    static final List<String> fails = new ArrayList<>();

    // ---------------- helpers ----------------

    static CalcOptions opt() {
        return new CalcOptions();
    }

    static CalcOptions dec(int d) {
        CalcOptions o = new CalcOptions();
        o.decimals = d;
        return o;
    }

    static CalcOptions deg() {
        CalcOptions o = new CalcOptions();
        o.degrees = true;
        return o;
    }

    static CalcOptions guess(String g) {
        CalcOptions o = new CalcOptions();
        o.startGuess = g;
        return o;
    }

    static String vals(CalcResult r) {
        StringBuilder sb = new StringBuilder();
        for (CalcResult.Line l : r.lines) {
            String t;
            switch (l.kind) {
                case VALUE: if (l.label.equals("fraction")) continue; t = l.display; break;
                case SOLUTION: t = l.label.isEmpty() ? l.display : l.label + " = " + l.display; break;
                case ERROR: t = "ERR:" + l.display; break;
                default: continue;
            }
            if (sb.length() > 0) sb.append(" | ");
            sb.append(t);
        }
        return sb.toString();
    }

    static String sols(CalcResult r) {
        StringBuilder sb = new StringBuilder();
        for (CalcResult.Line l : r.lines) {
            if (l.kind != CalcResult.Kind.SOLUTION) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(l.label.isEmpty() ? l.display : l.label + " = " + l.display);
        }
        return sb.toString();
    }

    static String all(CalcResult r) {
        StringBuilder sb = new StringBuilder();
        for (CalcResult.Line l : r.lines) {
            String t;
            switch (l.kind) {
                case VALUE: t = l.label.isEmpty() ? l.display : l.label + ":" + l.display; break;
                case SOLUTION: t = l.label.isEmpty() ? l.display : l.label + " = " + l.display; break;
                case ERROR: t = "ERR:" + l.display; break;
                default: t = "i:" + l.display; break;
            }
            if (sb.length() > 0) sb.append(" | ");
            sb.append(t);
        }
        return sb.toString();
    }

    static void record(boolean ok, String in, String exp, String act) {
        total++;
        if (ok) pass++;
        else fails.add("FAIL input=[" + abbreviate(in) + "]\n   expected: " + abbreviate(exp) + "\n   actual:   " + abbreviate(act));
    }

    static String abbreviate(String s) {
        return s.length() > 300 ? s.substring(0, 300) + "...(" + s.length() + " chars)" : s;
    }

    static void vo(String in, CalcOptions o, String exp) {
        String act = vals(Calculator.evaluate(in, o));
        record(act.equals(exp), in, exp, act);
    }

    static void v(String in, String exp) {
        vo(in, opt(), exp);
    }

    static void so(String in, CalcOptions o, String exp) {
        String act = sols(Calculator.evaluate(in, o));
        record(act.equals(exp), in, exp, act);
    }

    static void s(String in, String exp) {
        so(in, opt(), exp);
    }

    static void ao(String in, CalcOptions o, String exp) {
        String act = all(Calculator.evaluate(in, o));
        record(act.equals(exp), in, exp, act);
    }

    static void a(String in, String exp) {
        ao(in, opt(), exp);
    }

    static void hasO(String in, CalcOptions o, String sub) {
        String act = all(Calculator.evaluate(in, o));
        record(act.contains(sub), in, "contains [" + sub + "]", act);
    }

    static void has(String in, String sub) {
        hasO(in, opt(), sub);
    }

    static void errO(String in, CalcOptions o, String sub) {
        CalcResult r = Calculator.evaluate(in, o);
        String act = all(r);
        boolean ok = r.hasError() && act.contains(sub);
        record(ok, in, "error containing [" + sub + "]", act);
    }

    static void err(String in, String sub) {
        errO(in, opt(), sub);
    }

    /** First VALUE copy text equals exp. */
    static void cpO(String in, CalcOptions o, String exp) {
        CalcResult r = Calculator.evaluate(in, o);
        String act = "";
        for (CalcResult.Line l : r.lines) {
            if (l.kind == CalcResult.Kind.VALUE || l.kind == CalcResult.Kind.SOLUTION) {
                act = l.copy;
                break;
            }
        }
        record(act.equals(exp), in, "copy " + exp, act);
    }

    static void cp(String in, String exp) {
        cpO(in, opt(), exp);
    }

    /** First VALUE copy parsed as double is near expected. */
    static void near(String in, double exp) {
        nearO(in, opt(), exp);
    }

    static void nearO(String in, CalcOptions o, double exp) {
        CalcResult r = Calculator.evaluate(in, o);
        String act = all(r);
        boolean ok = false;
        for (CalcResult.Line l : r.lines) {
            if (l.kind == CalcResult.Kind.VALUE) {
                try {
                    double d = Double.parseDouble(l.copy);
                    ok = Math.abs(d - exp) <= 1e-10 * Math.max(1, Math.abs(exp));
                } catch (NumberFormatException e) {
                    ok = false;
                }
                break;
            }
        }
        record(ok, in, "about " + exp, act);
    }

    /** Every SOLUTION value is a root of f and at least min solutions exist. */
    static void roots(String in, CalcOptions o, DoubleUnaryOperator f, int min) {
        CalcResult r = Calculator.evaluate(in, o);
        int n = 0;
        boolean ok = true;
        for (CalcResult.Line l : r.lines) {
            if (l.kind != CalcResult.Kind.SOLUTION) continue;
            n++;
            try {
                double x = Double.parseDouble(l.copy);
                double fx = f.applyAsDouble(x);
                if (!(Math.abs(fx) < 1e-8)) ok = false;
            } catch (NumberFormatException e) {
                ok = false;
            }
        }
        record(ok && n >= min, in, ">= " + min + " roots of f", all(r));
    }

    static void check(String name, boolean cond, String detail) {
        record(cond, name, "true", cond ? "true" : detail);
    }

    // ---------------- independent references ----------------

    static BigDecimal refPi(int digits) {
        MathContext m = new MathContext(digits + 30);
        BigDecimal two = BigDecimal.valueOf(2);
        BigDecimal a = BigDecimal.ONE, b = BigDecimal.ONE.divide(two.sqrt(m), m), t = new BigDecimal("0.25"), p = BigDecimal.ONE;
        for (int i = 0; i < 14; i++) {
            BigDecimal an = a.add(b).divide(two, m);
            b = a.multiply(b).sqrt(m);
            BigDecimal d = a.subtract(an);
            t = t.subtract(p.multiply(d.multiply(d, m), m), m);
            a = an;
            p = p.multiply(two);
        }
        BigDecimal s = a.add(b);
        return s.multiply(s, m).divide(t.multiply(BigDecimal.valueOf(4)), m);
    }

    static BigDecimal refE(int digits) {
        MathContext m = new MathContext(digits + 30);
        BigDecimal sum = BigDecimal.ONE, term = BigDecimal.ONE;
        for (int k = 1; k < 5000; k++) {
            term = term.divide(BigDecimal.valueOf(k), m);
            sum = sum.add(term, m);
            if (term.compareTo(BigDecimal.ONE.movePointLeft(digits + 25)) < 0) break;
        }
        return sum;
    }

    static BigDecimal refSqrt(int n, int digits) {
        return BigDecimal.valueOf(n).sqrt(new MathContext(digits + 30));
    }

    static String ap(BigDecimal x, int d) {
        return AP + x.setScale(d, RoundingMode.HALF_UP).toPlainString();
    }

    static String apStr(String known, int d) {
        return AP + new BigDecimal(known).setScale(d, RoundingMode.HALF_UP).toPlainString();
    }

    static BigInteger factorial(int n) {
        BigInteger r = BigInteger.ONE;
        for (int i = 2; i <= n; i++) r = r.multiply(BigInteger.valueOf(i));
        return r;
    }

    static BigInteger fibRef(int n) {
        BigInteger a = BigInteger.ZERO, b = BigInteger.ONE;
        for (int i = 0; i < n; i++) {
            BigInteger t = a.add(b);
            a = b;
            b = t;
        }
        return a;
    }

    static String shorten(String s, int limit) {
        boolean neg = s.startsWith("-");
        String d = neg ? s.substring(1) : s;
        if (d.length() <= limit) return s;
        return (neg ? "-" : "") + d.substring(0, 20) + "..." + d.substring(d.length() - 20) + " (" + d.length() + " digits)";
    }

    // ---------------- test groups ----------------

    static void arithmetic() {
        v("2+3*4^2", "50");
        v("(2+3)*4", "20");
        v("-2^2", "-4");
        v("(-2)^2", "4");
        v("2^3^2", "512");
        v("2**3**2", "512");
        v("(2^3)^2", "64");
        v("10*2^5", "320");
        v("10*2**5", "320");
        v("100/4", "25");
        v("7/2", "3.5");
        v("1/3", "1/3 ≈ 0.333333333333");
        v("2/3", "2/3 ≈ 0.666666666667");
        v("-1/3", "-1/3 ≈ -0.333333333333");
        v("1/7", "1/7 ≈ 0.142857142857");
        v("1/3+1/6", "0.5");
        v("0.1+0.2", "0.3");
        v("0.1*3", "0.3");
        v("1-0.9", "0.1");
        v("3-5", "-2");
        v("-3-5", "-8");
        v("--3", "3");
        v("+5", "5");
        v("2*-3", "-6");
        v("2^-1", "0.5");
        v("2^-2", "0.25");
        v("4^0.5", "2");
        v("0^0", "1");
        v("0^5", "0");
        v("5%3", "2");
        v("17 % 5", "2");
        v("17 // 5", "2");
        v("-17 % 5", "3");
        v("17 % -5", "-3");
        v("-17 // 5", "3");
        v("17 // -5", "-3");
        v("5.5 % 2", "1.5");
        v("17%5*2", "4");
        v("2*17%5", "4");
        v("1/2 % 1/3", "1/6 ≈ 0.166666666667");
        v("5.5 % 1.5", "1");
        v("3!", "6");
        v("5!", "120");
        v("0!", "1");
        v("1!", "1");
        v("2^3!", "64");
        v("(2^3)!", "40320");
        v("-3!", "-6");
        v("3!!", "720");
        v("2!+3!", "8");
        v("3!^2", "36");
        v("1e3", "1000");
        v("2.5E2", "250");
        v("1e-5", "0.00001");
        v(".5+.5", "1");
        v("1.5e1", "15");
        v("0.5", "0.5");
        v("123456789*987654321", "121932631112635269");
        v("2(3+4)", "14");
        v("(1+2)(3+4)", "21");
        v("3(4+5)", "27");
        v("2pi", AP + "6.283185307180");
        v("2e", AP + "5.436563656918");
        v("2sqrt(16)", "8");
        v("2sin(0)", "0");
        v("(2)(3)", "6");
        v("2 3", "6");
        v("4(2)^2", "16");
        v("2^2(3)", "12");
        v("[1+2]*{3+4}", "21");
        v("{[(1+2)*3]-4}/5", "1");
        v("((((1))))", "1");
        v("1/2/2", "0.25");
        v("2/4*2", "1");
        v("8/2/2", "2");
        v("2-3-4", "-5");
        v("2^2^0", "2");
        v("1/3*3", "1");
        v("(1/3)*3+0.5", "1.5");
        v("1000000*1000000", "1000000000000");
        v("0.000001", "0.000001");
        v("0.0000000000001", "1/10000000000000 ≈ 0.000000000000");
        v("12345678901234567890/10", "1234567890123456789");
        v("1/1000000000000000", "1/1000000000000000 ≈ 0.000000000000");
        v("π", AP + "3.141592653590");
        v("3×4", "12");
        v("8÷2", "4");
        v("5−2", "3");
        v("1+2;3*4;5-6", "3 | 12 | -1");
        v("1+2\n3*4", "3 | 12");
        v("  7  ", "7");
        v("1;;2", "1 | 2");
    }

    static void functions() {
        v("sqrt(16)", "4");
        v("sqrt(2)", AP + "1.414213562373");
        v("sqrt(1/4)", "0.5");
        v("sqrt(0)", "0");
        v("sqrt(2.25)", "1.5");
        v("sqrt(2)^2", AP + "2.000000000000");
        v("cbrt(27)", "3");
        v("cbrt(-8)", "-2");
        v("cbrt(2)", AP + "1.259921049895");
        v("root(32,5)", "2");
        v("root(-27,3)", "-3");
        v("root(16,4)", "2");
        v("root(2,1)", "2");
        v("8^(1/3)", "2");
        v("2^(1/2)", AP + "1.414213562373");
        v("4^(1/2)", "2");
        v("27^(2/3)", "9");
        v("(-8)^(1/3)", "-2");
        v("(-8)^(2/3)", "4");
        v("0.25^0.5", "0.5");
        v("(1/4)^(1/2)", "0.5");
        v("2^0.5", AP + "1.414213562373");
        v("abs(-5)", "5");
        v("abs(-1/2)", "0.5");
        v("abs(3)", "3");
        v("floor(2.7)", "2");
        v("floor(-2.1)", "-3");
        v("ceil(2.1)", "3");
        v("ceil(-2.9)", "-2");
        v("round(2.5)", "3");
        v("round(-2.5)", "-3");
        v("round(2.4)", "2");
        v("trunc(-2.7)", "-2");
        v("trunc(2.7)", "2");
        v("sign(-9)", "-1");
        v("sign(0)", "0");
        v("sign(5)", "1");
        v("min(3,1,2)", "1");
        v("max(3,1,2)", "3");
        v("max(1/3,0.3)", "1/3 ≈ 0.333333333333");
        v("gcd(12,18)", "6");
        v("gcd(12,18,8)", "2");
        v("lcm(4,6)", "12");
        v("lcm(4,6,10)", "60");
        v("mod(17,5)", "2");
        v("div(17,5)", "3");
        v("div(-17,5)", "-4");
        v("mod(-17,5)", "3");
        v("fact(10)", "3628800");
        v("fact(0)", "1");
        v("nCr(5,2)", "10");
        v("ncr(10,5)", "252");
        v("nCr(10,0)", "1");
        v("nCr(10,10)", "1");
        v("nPr(5,2)", "20");
        v("npr(10,3)", "720");
        v("fib(10)", "55");
        v("fib(0)", "0");
        v("fib(1)", "1");
        v("fib(-6)", "-8");
        v("fib(-5)", "5");
        v("fib(100)", "354224848179261915075");
        v("round(3.14159,2)", "3.14");
        v("round(2.675,2)", "2.68");
        v("round(1234,0)", "1234");
        v("pow(2,10)", "1024");
        v("pow(2,0.5)", AP + "1.414213562373");
        v("pow(2,-3)", "0.125");
        v("log10(1000)", "3");
        v("log(100)", "2");
        v("log2(8)", "3");
        v("log(8,2)", "3");
        v("log(81,3)", "4");
        v("log(1/8,2)", "-3");
        v("log(1)", "0");
        v("ln(1)", "0");
        v("log10(0.001)", "-3");
        v("exp(0)", "1");
        v("sin(0)", "0");
        v("cos(0)", "1");
        v("tan(0)", "0");
        v("asin(0)", "0");
        v("atan(0)", "0");
        v("acos(1)", "0");
        v("sinh(0)", "0");
        v("cosh(0)", "1");
        v("tanh(0)", "0");
        v("ln(e)", AP + "1.000000000000");
        v("ln(10)", AP + "2.302585092994");
        v("exp(1)", AP + "2.718281828459");
        v("ln(exp(5))", AP + "5.000000000000");
        v("exp(ln(10))", AP + "10.000000000000");
        v("log10(2)", AP + "0.301029995664");
        v("log2(10)", AP + "3.321928094887");
        v("sin(pi/2)", AP + "1.000000000000");
        v("cos(pi)", AP + "-1.000000000000");
        v("sin(pi)", AP + "0.000000000000");
        v("tan(pi/4)", AP + "1.000000000000");
        v("sin(pi/6)", AP + "0.500000000000");
        v("sin(30)", AP + "-0.988031624093");
        v("cos(1)", AP + "0.540302305868");
        v("sin(1)", AP + "0.841470984808");
        v("tan(1)", AP + "1.557407724655");
        v("atan(1)*4", AP + "3.141592653590");
        v("asin(1)", AP + "1.570796326795");
        v("acos(0)", AP + "1.570796326795");
        v("asin(0.5)", AP + "0.523598775598");
        v("acos(0.5)", AP + "1.047197551197");
        v("atan2(1,1)", AP + "0.785398163397");
        v("atan2(1,-1)", AP + "2.356194490192");
        v("atan2(-1,-1)", AP + "-2.356194490192");
        v("atan2(1,0)", AP + "1.570796326795");
        v("atan2(0,1)", "0");
        v("sinh(1)", AP + "1.175201193644");
        v("cosh(1)", AP + "1.543080634815");
        v("tanh(1)", AP + "0.761594155956");
        v("sin(-1)", AP + "-0.841470984808");
        v("e^2", AP + "7.389056098931");
        v("e^pi", AP + "23.140692632779");
        v("pi^2", AP + "9.869604401089");
        near("sin(1000000)", Math.sin(1000000));
        near("cos(123456.789)", Math.cos(123456.789));
        near("tan(2.5)", Math.tan(2.5));
        near("exp(10)", Math.exp(10));
        near("exp(-10)", Math.exp(-10));
        near("ln(0.5)", Math.log(0.5));
        near("ln(12345.678)", Math.log(12345.678));
        near("atan(0.3)", Math.atan(0.3));
        near("atan(1000)", Math.atan(1000));
        near("asin(0.9)", Math.asin(0.9));
        near("cosh(2)", Math.cosh(2));
        near("sin(3)^2+cos(3)^2", 1.0);
        near("2^1.5", Math.pow(2, 1.5));
        near("10^0.3", Math.pow(10, 0.3));
        near("7^(1/3)", Math.cbrt(7));
        near("log(5,7)", Math.log(5) / Math.log(7));
        vo("pi", dec(0), AP + "3");
        vo("pi", dec(5), AP + "3.14159");
        vo("pi", dec(50), apStr(PI62, 50));
        vo("pi", dec(60), apStr(PI62, 60));
        vo("e", dec(5), AP + "2.71828");
        vo("e", dec(50), apStr(E62, 50));
        vo("e", dec(60), apStr(E62, 60));
        vo("sqrt(2)", dec(0), AP + "1");
        vo("sqrt(2)", dec(5), AP + "1.41421");
        vo("sqrt(2)", dec(50), apStr(SQ2_62, 50));
        vo("sqrt(2)", dec(60), apStr(SQ2_62, 60));
        vo("pi", dec(200), ap(refPi(200), 200));
        vo("e", dec(200), ap(refE(200), 200));
        vo("sqrt(2)", dec(200), ap(refSqrt(2, 200), 200));
        vo("sqrt(3)", dec(200), ap(refSqrt(3, 200), 200));
        vo("pi", dec(1000), ap(refPi(1000), 1000));
        vo("e", dec(1000), ap(refE(1000), 1000));
        vo("sqrt(2)", dec(1000), ap(refSqrt(2, 1000), 1000));
        vo("4*atan(1)", dec(60), apStr(PI62, 60));
        vo("16*atan(1/5)-4*atan(1/239)", dec(60), apStr(PI62, 60));
        vo("4*atan(1)", dec(200), ap(refPi(200), 200));
        vo("exp(1)", dec(60), apStr(E62, 60));
        vo("exp(1)", dec(200), ap(refE(200), 200));
        vo("(1+sqrt(5))/2", dec(40), AP + "1.6180339887498948482045868343656381177203");
        vo("ln(2)", dec(50), apStr("0.69314718055994530941723212145817656807550013436025525412068000949339362196969471560586332699641868", 50));
        vo("ln(10)", dec(50), apStr("2.30258509299404568401799145468436420760110148862877297603332790096757260967735248023599720508959829", 50));
        vo("e^pi", dec(20), AP + "23.14069263277926900573");
        vo("sin(2)^2+cos(2)^2", dec(100), AP + "1." + "0".repeat(100));
        vo("exp(ln(7))", dec(50), AP + "7." + "0".repeat(50));
        vo("ln(exp(3))", dec(50), AP + "3." + "0".repeat(50));
        vo("sqrt(2)*sqrt(2)", dec(80), AP + "2." + "0".repeat(80));
        vo("1/3", dec(0), "1/3 ≈ 0");
        vo("1/3", dec(5), "1/3 ≈ 0.33333");
        vo("2/3", dec(5), "2/3 ≈ 0.66667");
        vo("1/3", dec(50), "1/3 ≈ 0." + "3".repeat(50));
        vo("1/8", dec(2), "1/8 ≈ 0.13");
        vo("1/8", dec(3), "0.125");
        vo("0.5", dec(0), "1/2 ≈ 1");
        vo("7/4", dec(1), "7/4 ≈ 1.8");
        vo("-7/4", dec(1), "-7/4 ≈ -1.8");
        vo("100", dec(0), "100");
        vo("1/3", dec(200), "1/3 ≈ 0." + "3".repeat(200));
        cp("1/3", "0.333333333333");
        cp("0.1+0.2", "0.3");
        cp("2/3", "0.666666666667");
        cp("pi", "3.141592653590");
        cp("100!", factorial(100).toString());
        // trig in degrees
        vo("sin(30)", deg(), "0.5");
        vo("cos(60)", deg(), "0.5");
        vo("sin(90)", deg(), "1");
        vo("cos(90)", deg(), "0");
        vo("cos(180)", deg(), "-1");
        vo("tan(45)", deg(), "1");
        vo("tan(135)", deg(), "-1");
        vo("sin(390)", deg(), "0.5");
        vo("sin(-30)", deg(), "-0.5");
        vo("sin(45)", deg(), AP + "0.707106781187");
        vo("cos(45)", deg(), AP + "0.707106781187");
        vo("sin(60)", deg(), AP + "0.866025403784");
        vo("asin(0.5)", deg(), AP + "30.000000000000");
        vo("acos(0.5)", deg(), AP + "60.000000000000");
        vo("atan(1)", deg(), AP + "45.000000000000");
        vo("atan2(1,1)", deg(), AP + "45.000000000000");
        vo("sin(0)", deg(), "0");
        vo("cos(0)", deg(), "1");
        vo("sin(180)", deg(), "0");
        vo("sin(270)", deg(), "-1");
        errO("tan(90)", deg(), "undefined");
        so("sin(x)=0.5", deg(), "x = 30");
    }

    static void bigNumbers() {
        cp("2^1000", BigInteger.TWO.pow(1000).toString());
        v("2^1000", BigInteger.TWO.pow(1000).toString());
        cp("100!", factorial(100).toString());
        v("1000!", shorten(factorial(1000).toString(), 400));
        cp("1000!", factorial(1000).toString());
        cp("fib(1000)", fibRef(1000).toString());
        v("fib(1000)", shorten(fibRef(1000).toString(), 400));
        cp("fact(500)", factorial(500).toString());
        cp("2000!", factorial(2000).toString());
        cp("5000!", factorial(5000).toString());
        cp("10^100", BigInteger.TEN.pow(100).toString());
        cp("10^19999", BigInteger.TEN.pow(19999).toString());
        cp("7^5000", BigInteger.valueOf(7).pow(5000).toString());
        cp("(-3)^1001", BigInteger.valueOf(-3).pow(1001).toString());
        cp("3^9000*3^9000", BigInteger.valueOf(3).pow(18000).toString());
        cp("nCr(1000,500)", factorial(1000).divide(factorial(500).pow(2)).toString());
        cp("nPr(30,10)", factorial(30).divide(factorial(20)).toString());
        cp("lcm(123456789012345678901234567890,987654321098765432109876543210)",
            new BigInteger("123456789012345678901234567890").multiply(new BigInteger("987654321098765432109876543210"))
                .divide(new BigInteger("123456789012345678901234567890").gcd(new BigInteger("987654321098765432109876543210"))).toString());
        cp("gcd(123456789012345678901234567890,987654321098765432109876543210)",
            new BigInteger("123456789012345678901234567890").gcd(new BigInteger("987654321098765432109876543210")).toString());
        cp("12345678901234567890123456789012345678901234567890*98765432109876543210", new BigInteger("12345678901234567890123456789012345678901234567890")
            .multiply(new BigInteger("98765432109876543210")).toString());
        v("2^2000", shorten(BigInteger.TWO.pow(2000).toString(), 400));
        v("-2^2000", "-" + shorten(BigInteger.TWO.pow(2000).toString(), 400));
        CalcOptions big = new CalcOptions();
        big.maxDigits = 100000;
        cpO("3^100000", big, BigInteger.valueOf(3).pow(100000).toString());
        vo("3^100000", big, shorten(BigInteger.valueOf(3).pow(100000).toString(), 400));
        String s3 = BigInteger.valueOf(3).pow(100000).toString();
        check("3^100000 digit count", s3.length() == 47713, "digits " + s3.length());
        CalcOptions big2 = new CalcOptions();
        big2.maxDigits = 50000;
        cpO("2^100000", big2, BigInteger.TWO.pow(100000).toString());
        cpO("5000!", big2, factorial(5000).toString());
        CalcOptions lim = new CalcOptions();
        lim.displayDigitsLimit = 50;
        vo("2^200", lim, shorten(BigInteger.TWO.pow(200).toString(), 50));
        vo("2^100", lim, BigInteger.TWO.pow(100).toString());
        // refusals
        long t0 = System.nanoTime();
        err("10^10^10", "digits (limit 20000)");
        err("2^100000", "digits (limit 20000)");
        err("3^100000", "digits");
        err("100000!", "digits");
        err("fact(100000)", "digits");
        err("10000!", "digits");
        err("9^9^9", "digits");
        err("2^2^2^2^2^2", "xponent too large");
        cp("2^2^2^2^2", BigInteger.TWO.pow(65536).toString());
        err("10^20000000000000", "xponent too large");
        err("(10^5000)^5", "digits");
        err("10^30000", "digits");
        err("1e30000", "out of range");
        err("fib(1000000)", "digits");
        err("nCr(100000,50000)", "digits");
        err("nPr(100000,50000)", "digits");
        err("2^(2^40)", "xponent too large");
        err("(1/2)^100000", "digits");
        err("1/10^30000", "digits");
        err("lcm(10^9000,10^9000+1)*10^9000", "digits");
        err("exp(100000)", "digits");
        err("exp(1000000000000)", "digits");
        err("10^10^10^10", "digits");
        check("refusals fast", (System.nanoTime() - t0) / 1_000_000 < 2000, "took " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        CalcOptions small = new CalcOptions();
        small.maxDigits = 100;
        errO("2^1000", small, "digits (limit 100)");
        errO("100!", small, "digits (limit 100)");
        vo("2^300", small, BigInteger.TWO.pow(300).toString());
        vo("50!", small, factorial(50).toString());
        errO("10^101", small, "digits");
    }

    static void sigmaTests() {
        v("sigma(i,i,1,100)", "5050");
        v("sigma(i^2,i,1,1000)", "333833500");
        v("sigma(1/(i*(i+1)),i,1,99)", "0.99");
        v("sum(i,i,1,10)", "55");
        v("SUM(i,i,1,10)", "55");
        v("prod(i,i,1,10)", "3628800");
        v("prod(i,i,1,25)", factorial(25).toString());
        v("prod(1+1/i,i,1,9)", "10");
        v("sigma(sigma(j,j,1,i),i,1,10)", "220");
        v("sigma(i*j,i,1,3)", "ERR:Unknown name 'j' (at position 9)");
        v("sigma(i,i,5,1)", "0");
        v("prod(i,i,5,1)", "1");
        v("sigma(2^i,i,0,10)", "2047");
        v("sigma(i,i,1,1000000)", "500000500000");
        v("sigma(x,x,1,3)", "6");
        v("sigma(i^3,i,1,10)", "3025");
        v("sigma(1/2^i,i,1,10)", "0.9990234375");
        v("sigma(i,i,-3,3)", "0");
        v("sigma(i,i,1,2*5)", "55");
        v("sigma(i,i,1,100)+sigma(i,i,1,10)", "5105");
        v("2*sigma(i,i,1,10)", "110");
        v("sigma(i!,i,1,5)", "153");
        v("sigma(fib(i),i,1,10)", "143");
        v("sigma((-1)^i,i,1,101)", "-1");
        v("sigma(i,j,1,3)", "ERR:Unknown name 'i' (at position 7)");
        v("sigma(i,i,1,2.5)", "ERR:sigma needs an integer argument (at position 1)");
        err("sigma(i,i,1)", "Wrong arguments");
        err("sigma(i,i,1,2,3)", "Expected");
        err("sigma(i+1,2,1,3)", "Wrong arguments");
        err("sigma(i,i,1,", "Unclosed");
        err("sigma(i,i,1,1000001)", "terms (limit 1000000)");
        err("prod(i,i,1,2000000)", "terms");
        err("sigma(k,k,1,3)+k", "Unknown name 'k'");
        v("sigma(i,i,1,3)=6", "true");
        v("sigma(i^2,i,1,10)=385", "true");
        v("sigma(i,i,1,3)=7", "false");
        s("x+sigma(i,i,1,3)=10", "x = 4");
        err("sigma(i,i,1,x)=15", "not supported");
        CalcOptions few = new CalcOptions();
        few.maxSigmaTerms = 100;
        vo("sigma(i,i,1,100)", few, "5050");
        errO("sigma(i,i,1,101)", few, "101 terms (limit 100)");
        // large terms stay exact
        cp("sigma(i^20,i,1,100)", sigmaBig(100, 20).toString());
        cp("prod(i,i,1,300)", factorial(300).toString());
        cp("sigma(10^i,i,0,50)", "1" + "1".repeat(50));
        // size growth inside sigma
        err("sigma(1/i,i,1,100000)", "");
        err("prod(i,i,1,100000)", "digits");
    }

    static BigInteger sigmaBig(int n, int p) {
        BigInteger s = BigInteger.ZERO;
        for (int i = 1; i <= n; i++) s = s.add(BigInteger.valueOf(i).pow(p));
        return s;
    }

    static void errors() {
        err("1/0", "Division by zero");
        err("5%0", "Division by zero");
        err("5//0", "Division by zero");
        err("mod(5,0)", "Division by zero");
        err("div(5,0)", "Division by zero");
        err("0^-1", "Division by zero");
        err("1/(2-2)", "Division by zero");
        err("foo(3)", "Unknown function 'foo'");
        err("xyz+1", "Unknown name 'xyz'");
        err("foo+1", "Unknown name 'foo'");
        err("2+z", "Unknown name 'z'");
        err("sin()", "expects 1");
        err("sin(1,2)", "expects 1");
        err("sqrt(1,2)", "expects 1");
        err("root(4)", "expects 2");
        err("min()", "expects 1..99");
        err("1+", "end of expression");
        err("(", "Unclosed");
        err(")", "Unexpected closing");
        err("(1+2]", "Mismatched bracket");
        err("(1+2", "Unclosed bracket '('");
        err("1+2)", "Unexpected closing bracket ')'");
        err("[(1+2])", "Mismatched bracket");
        err("{1+2", "Unclosed bracket '{'");
        err("{1+2)", "Mismatched bracket");
        err("()", "Empty brackets");
        err("*3", "Unexpected '*'");
        err("2**", "end of expression");
        err("2 $ 3", "Unexpected character '$'");
        err("2 @ 3", "Unexpected character");
        err("", "Empty input");
        err("   ", "Empty input");
        err(";;", "Empty input");
        err("1=", "end of expression");
        err("1<2<3", "Chained");
        err("1 2 )", "Unexpected closing");
        err("sqrt(-4)", "sqrt of a negative number (real numbers only)");
        err("sqrt(-1)", "real numbers only");
        err("ln(0)", "non-positive");
        err("ln(-1)", "non-positive");
        err("log(0)", "non-positive");
        err("log(5,1)", "base");
        err("log(5,-2)", "base");
        err("asin(2)", "asin");
        err("acos(-1.5)", "acos");
        err("fact(-1)", "negative");
        err("(-1)!", "negative");
        err("2.5!", "integer");
        err("nCr(3,5)", "0 <= k <= n");
        err("nCr(2.5,1)", "integer");
        err("fib(1.5)", "integer");
        err("gcd(1.5,2)", "integer");
        err("(-8)^0.5", "real numbers only");
        err("(-2)^(1/2)", "real numbers only");
        err("root(-4,2)", "real numbers only");
        err("root(4,0)", "positive integer");
        err("root(4,1.5)", "positive integer");
        err("tan(pi/2)", "undefined");
        err("atan2(0,0)", "undefined");
        err("round(2.5,2000)", "between 0 and 1000");
        err("1e5000000", "out of range");
        err("5 5 +", "end of expression");
        err("x+", "end of expression");
        err("1;2;(3", "Statement 3");
        err("1;foo;3", "Statement 2");
        err("(" + "(".repeat(300) + "1" + ")".repeat(300) + ")", "nested too deeply");
        err("-".repeat(500) + "1", "nested too deeply");
        err("1+".repeat(3000) + "1", "too long");
        err("1".repeat(5001), "too long");
        err("a+b+c+d+f+g+h+j+k=0", "Too many unknowns");
        v("(".repeat(150) + "1" + ")".repeat(150), "1");
        v("1" + "+1".repeat(1000), "1001");
        v("2^2^2^2", "65536");
        v("1/2+1/3+1/6", "1");
        v("2^0.5*2^0.5", AP + "2.000000000000");
    }

    static void comparisons() {
        v("3<5", "true");
        v("5<3", "false");
        v("3=3", "true");
        v("3==3", "true");
        v("3!=4", "true");
        v("3<>3", "false");
        v("3>=3", "true");
        v("3<=2", "false");
        v("3>2", "true");
        v("1/3=0.3333", "false");
        v("0.1+0.2=0.3", "true");
        v("2^10=1024", "true");
        v("sqrt(2)^2=2", "true");
        v("pi>3", "true");
        v("pi<3.14", "false");
        v("1/3+1/3+1/3=1", "true");
        v("sin(pi)=0", "true");
        v("2+2=5", "false");
        v("-1<0", "true");
        v("3 ≤ 3", "true");
        v("4 ≥ 5", "false");
        v("4 ≠ 5", "true");
        v("1+1=2;2+2=5", "true | false");
        v("2<3;x+1=5", "true | x = 4");
        v("10 // 3 = 3", "false");
        v("10 // 3 = 1", "true");
        v("fib(10)=55", "true");
        v("100!>10^100", "true");
    }

    static void singleEquations() {
        s("125-x=50", "x = 75");
        s("2x+3=3x-4", "x = 7");
        s("x/3=5/7", "x = 15/7 ≈ 2.142857142857");
        cp("x/3=5/7", "2.142857142857");
        s("x=5", "x = 5");
        s("5=x", "x = 5");
        s("3x=0", "x = 0");
        s("2(x+1)=10", "x = 4");
        s("x/2+x/3=5", "x = 6");
        s("0.5x=2", "x = 4");
        s("x+0.1=0.3", "x = 0.2");
        s("10-x=-5", "x = 15");
        s("(x+1)/2=3", "x = 5");
        s("3*(x-2)=2*(x+1)", "x = 8");
        s("{x+1}=2", "x = 1");
        s("[x]=2", "x = 2");
        s("x*1000000007=2000000014", "x = 2");
        s("7x=1", "x = 1/7 ≈ 0.142857142857");
        s("y+2=5", "y = 3");
        s("t*3=9", "t = 3");
        s("x1+1=3", "x1 = 2");
        s("x+x=10", "x = 5");
        s("x-x=0", "");
        a("x+1=1+x", "i:infinitely many solutions (every x)");
        a("x+1=x+2", "i:no solution");
        a("2x=2x+1", "i:no solution");
        a("0=0*x", "i:infinitely many solutions (every x)");
        a("x*0=5", "i:no solution");
        a("x^2-x^2=0", "i:infinitely many solutions (every x)");
        a("(x+1)^2=x^2+2x+1", "i:infinitely many solutions (every x)");
        a("2y+2=2(y+1)", "i:infinitely many solutions (every y)");
        a("x^2=9", "i:2 real solutions | x = -3 | x = 3");
        a("x*x=9", "i:2 real solutions | x = -3 | x = 3");
        a("x^2-5x+6=0", "i:2 real solutions | x = 2 | x = 3");
        a("x^2+2x+1=0", "i:1 real solution | x = -1 (double root)");
        a("x^2-4x+4=0", "i:1 real solution | x = 2 (double root)");
        a("2x^2-3x-2=0", "i:2 real solutions | x = -0.5 | x = 2");
        a("3x^2+2x-1=0", "i:2 real solutions | x = -1 | x = 1/3 ≈ 0.333333333333");
        a("x^2-2=0", "i:2 real solutions | x = " + AP + "-1.414213562373 | x = " + AP + "1.414213562373 | i:exact: x = ±sqrt(2)");
        a("x^2-x-1=0", "i:2 real solutions | x = " + AP + "-0.618033988750 | x = " + AP + "1.618033988750 | i:exact: x = (1 ± sqrt(5))/2");
        a("x^2+x-1=0", "i:2 real solutions | x = " + AP + "-1.618033988750 | x = " + AP + "0.618033988750 | i:exact: x = (-1 ± sqrt(5))/2");
        a("x^2+1=0", "i:0 real solutions, 2 complex | x = -i | x = i");
        a("x^2=-4", "i:0 real solutions, 2 complex | x = -2i | x = 2i");
        a("x^2+x+1=0", "i:0 real solutions, 2 complex | x = " + AP + "-0.5 - 0.866025403784i | x = " + AP + "-0.5 + 0.866025403784i | i:exact: x = (-1 ± i*sqrt(3))/2");
        a("x^2-2x+5=0", "i:0 real solutions, 2 complex | x = 1 - 2i | x = 1 + 2i");
        a("x^2=0", "i:1 real solution | x = 0 (double root)");
        a("x^2=1000000000000", "i:2 real solutions | x = -1000000 | x = 1000000");
        a("x^3-6x^2+11x-6=0", "i:3 real solutions | x = 1 | x = 2 | x = 3");
        a("x^3-2x^2-x+2=0", "i:3 real solutions | x = -1 | x = 1 | x = 2");
        a("x^3-1=0", "i:1 real solution, 2 complex | x = 1 | x = " + AP + "-0.5 - 0.866025403784i | x = " + AP + "-0.5 + 0.866025403784i | i:exact: x = (-1 ± i*sqrt(3))/2");
        a("x^3=8", "i:1 real solution, 2 complex | x = 2 | x = " + AP + "-1 - 1.732050807569i | x = " + AP + "-1 + 1.732050807569i | i:exact: x = -1 ± i*sqrt(3)");
        a("(x-1)^3=0", "i:1 real solution | x = 1 (triple root)");
        a("x^3=0", "i:1 real solution | x = 0 (triple root)");
        a("x(x-2)=0", "i:2 real solutions | x = 0 | x = 2");
        a("(x+1)(x+2)(x+3)=0", "i:3 real solutions | x = -3 | x = -2 | x = -1");
        a("x^4-1=0", "i:2 real solutions, 2 complex | x = -1 | x = 1 | x = -i | x = i");
        a("x^4-5x^2+4=0", "i:4 real solutions | x = -2 | x = -1 | x = 1 | x = 2");
        a("x^5-x=0", "i:3 real solutions, 2 complex | x = -1 | x = 0 | x = 1 | x = -i | x = i");
        a("6x^3-7x^2-x+2=0", "i:3 real solutions | x = -0.5 | x = 2/3 ≈ 0.666666666667 | x = 1");
        a("x^3-x^2-2x+2=0", "i:3 real solutions | x = " + AP + "-1.414213562373 | x = 1 | x = " + AP + "1.414213562373 | i:exact: x = ±sqrt(2)");
        a("x^3-3x+1=0", "i:3 real solutions | x = " + AP + "-1.879385241572 | x = " + AP + "0.347296355334 | x = " + AP + "1.532088886238");
        a("x^3+x+1=0", "i:1 real solution, 2 complex | x = " + AP + "-0.682327803828 | x = " + AP + "0.341163901914 - 1.161541399997i | x = " + AP + "0.341163901914 + 1.161541399997i");
        a("x^3-x-1=0", "i:1 real solution, 2 complex | x = " + AP + "1.324717957245 | x = " + AP + "-0.662358978622 - 0.562279512062i | x = " + AP + "-0.662358978622 + 0.562279512062i");
        a("x^4+4=0", "i:0 real solutions, 4 complex | x = " + AP + "-1.000000000000 - 1.000000000000i | x = " + AP + "-1.000000000000 + 1.000000000000i | x = "
            + AP + "1.000000000000 - 1.000000000000i | x = " + AP + "1.000000000000 + 1.000000000000i");
        a("x^4-10x^2+1=0", "i:4 real solutions | x = " + AP + "-3.146264369942 | x = " + AP + "-0.317837245196 | x = " + AP + "0.317837245196 | x = " + AP + "3.146264369942");
        a("x^3-x^2=0", "i:2 real solutions | x = 0 (double root) | x = 1");
        a("x^4=0", "i:1 real solution | x = 0 (root of multiplicity 4)");
        a("(x-1)^2(x+2)=0", "i:2 real solutions | x = -2 | x = 1 (double root)");
        a("x^4-2x^2+1=0", "i:2 real solutions | x = -1 (double root) | x = 1 (double root)");
        a("x^2+2x=3", "i:2 real solutions | x = -3 | x = 1");
        a("x^2/2=8", "i:2 real solutions | x = -4 | x = 4");
        a("x^2=x", "i:2 real solutions | x = 0 | x = 1");
        a("(x^2-1)/(3)=0", "i:2 real solutions | x = -1 | x = 1");
        a("0.5x^2=2", "i:2 real solutions | x = -2 | x = 2");
        a("x^2=2^2", "i:2 real solutions | x = -2 | x = 2");
        a("x^2=3", "i:2 real solutions | x = " + AP + "-1.732050807569 | x = " + AP + "1.732050807569 | i:exact: x = ±sqrt(3)");
        a("x^2=8", "i:2 real solutions | x = " + AP + "-2.828427124746 | x = " + AP + "2.828427124746 | i:exact: x = ±2*sqrt(2)");
        a("4x^2=2", "i:2 real solutions | x = " + AP + "-0.707106781187 | x = " + AP + "0.707106781187 | i:exact: x = ±sqrt(2)/2");
        a("x^2-x-1=0;x>0", "i:1 real solution | x = " + AP + "1.618033988750");
        has("x^10=1024", "i:2 real solutions, 8 complex | x = -2 | x = 2");
        so("x^2=2", dec(30), "x = " + AP + "-1.414213562373095048801688724210 | x = " + AP + "1.414213562373095048801688724210");
        so("x^2=2", dec(0), "x = " + AP + "-1 | x = " + AP + "1");
        so("x^2=2", dec(100), "x = " + ap(refSqrt(2, 100).negate(), 100) + " | x = " + ap(refSqrt(2, 100), 100));
        hasO("x^3-x-1=0", dec(60), "x = " + AP + "1.324717957244746025960908854478097340734404056901733364534015 | x = ");
        // random integer-root polynomials
        Random rnd = new Random(7);
        for (int t = 0; t < 30; t++) {
            int k = 2 + rnd.nextInt(5);
            int[] rt = new int[k];
            for (int i = 0; i < k; i++) rt[i] = rnd.nextInt(13) - 6;
            long[] co = {1};
            for (int r : rt) {
                long[] nc = new long[co.length + 1];
                for (int i = 0; i < co.length; i++) {
                    nc[i + 1] += co[i];
                    nc[i] -= r * co[i];
                }
                co = nc;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = co.length - 1; i >= 0; i--) {
                if (co[i] == 0) continue;
                sb.append(co[i] < 0 ? "-" : "+").append(Math.abs(co[i])).append("*x^").append(i);
            }
            sb.append("=0");
            java.util.TreeMap<Integer, Integer> mult = new java.util.TreeMap<>();
            for (int r : rt) mult.merge(r, 1, Integer::sum);
            StringBuilder ex = new StringBuilder();
            for (java.util.Map.Entry<Integer, Integer> en : mult.entrySet()) {
                if (ex.length() > 0) ex.append(" | ");
                int m = en.getValue();
                ex.append("x = ").append(en.getKey()).append(m == 1 ? "" : m == 2 ? " (double root)" : m == 3 ? " (triple root)" : " (root of multiplicity " + m + ")");
            }
            s(sb.toString(), ex.toString());
        }
    }

    static void systems() {
        s("x+y = 15 ; {x-y = 5}", "x = 10 | y = 5");
        s("x+y=15;x-y=5", "x = 10 | y = 5");
        s("x+y=15\nx-y=5", "x = 10 | y = 5");
        s("(x+y=15);[x-y=5]", "x = 10 | y = 5");
        s("a+b=10;a-b=2", "a = 6 | b = 4");
        s("x1+x2=3;x1-x2=1", "x1 = 2 | x2 = 1");
        s("x-y=0;x+y=2", "x = 1 | y = 1");
        s("2x+3y=7;4x-y=5", "x = 11/7 ≈ 1.571428571429 | y = 9/7 ≈ 1.285714285714");
        s("x+y+z=6;x-y+z=2;2x+y-z=1", "x = 1 | y = 2 | z = 3");
        s("x+y+z=6;x-y+z=2;2x+y-z=1;x+y=3", "x = 1 | y = 2 | z = 3");
        s("x+y=3;x-y=1;2x+y=5", "x = 2 | y = 1");
        s("3x+2y-z=1;2x-2y+4z=-2;-x+0.5y-z=0", "x = 1 | y = -2 | z = -2");
        s("x=2;y=3", "x = 2 | y = 3");
        s("x+1=2;y*2=6", "x = 1 | y = 3");
        a("x+y=3;x+y=4", "i:no solution");
        a("x+y=1;x+y=2;x-y=0", "i:no solution");
        a("x=1;x=2", "i:no solution");
        a("x+y=5", "i:infinitely many solutions (1 independent equation, 1 free parameter: t1) | x = 5 - t1 | y = t1");
        a("x+y=3; 2x+2y=6", "i:infinitely many solutions (1 independent equation, 1 free parameter: t1) | x = 3 - t1 | y = t1");
        a("x+y+z=6;x-y=0", "i:infinitely many solutions (2 independent equations, 1 free parameter: t1) | x = 3 - (1/2)*t1 | y = 3 - (1/2)*t1 | z = t1");
        a("x+y+z=1", "i:infinitely many solutions (1 independent equation, 2 free parameters: t1, t2) | x = 1 - t1 - t2 | y = t1 | z = t2");
        a("2x-4y=6", "i:infinitely many solutions (1 independent equation, 1 free parameter: t1) | x = 3 + 2*t1 | y = t1");
        a("x+t1=3", "i:infinitely many solutions (1 independent equation, 1 free parameter: s1) | x = 3 - s1 | t1 = s1");
        a("x^2+y^2=25;x+y=7", "i:2 solutions | i:solution 1 of 2 | x = 3 | y = 4 | i:solution 2 of 2 | x = 4 | y = 3");
        a("x*y=6;x+y=5", "i:2 solutions | i:solution 1 of 2 | x = 2 | y = 3 | i:solution 2 of 2 | x = 3 | y = 2");
        a("x^2=y;y=x+2", "i:2 solutions | i:solution 1 of 2 | x = -1 | y = 1 | i:solution 2 of 2 | x = 2 | y = 4");
        a("x^2+y^2=25;x-y=1", "i:2 solutions | i:solution 1 of 2 | x = -3 | y = -4 | i:solution 2 of 2 | x = 4 | y = 3");
        a("x^2+y^2=1;x=y", "i:2 solutions | i:solution 1 of 2 | x = " + AP + "-0.707106781187 | y = " + AP + "-0.707106781187 | i:solution 2 of 2 | x = "
            + AP + "0.707106781187 | y = " + AP + "0.707106781187");
        a("x+y=1;x*y=-1", "i:2 solutions | i:solution 1 of 2 | x = " + AP + "-0.618033988750 | y = " + AP + "1.618033988750 | i:solution 2 of 2 | x = "
            + AP + "1.618033988750 | y = " + AP + "-0.618033988750");
        a("x^2+y^2=2;x=y", "i:2 solutions | i:solution 1 of 2 | x = -1 | y = -1 | i:solution 2 of 2 | x = 1 | y = 1");
        a("x*y=1;x=y", "i:2 solutions | i:solution 1 of 2 | x = -1 | y = -1 | i:solution 2 of 2 | x = 1 | y = 1");
        a("x^2+y^2=-1;x=y", "i:no real solution (2 complex solutions not shown)");
        a("y=x^2;y=-1", "i:no real solution (2 complex solutions not shown)");
        a("x+y=10;x-y=2;x>5", "x = 6 | y = 4");
        a("x+y=10;x-y=2;x>7", "i:no solution");
        a("x^2+y^2=25;x+y=7;x<3.5", "x = 3 | y = 4");
        a("x^2=4;x>0", "i:1 real solution | x = 2");
        a("x^2=4;x<0", "i:1 real solution | x = -2");
        a("x^2=4;x>5", "i:no solution");
        a("x^2=4;x=2", "x = 2");
        a("x^2=4;x^2=9", "i:no solution");
        a("x^2=4;x^3=8", "x = 2");
        s("x>1;x<5", "1 < x < 5");
        s("x>1;x>3", "x > 3");
        s("x^2>4;x<0", "x < -2");
        s("x>=2;x<=2", "x = 2");
        s("x>0;x<10;x!=5", "0 < x < 5 or 5 < x < 10");
        a("x>5;x<2", "i:no solution");
        a("x>1;x>0", "x > 1");
        hasO("x^2+y^2=1;x*y=0.25", opt(), "i:4 solutions");
        has("x^2+y^2=1;x*y=0.25", "numerical solution");
        has("sin(x)=y;x=1", "x = 1 | y = " + AP + "0.841470984808");
        has("x^2+y=3;x+y^2=5", "i:4 solutions");
        has("x^2+y=3;x+y^2=5", "x = 1 | y = 2");
        has("e^x=y;x=0", "y = 1");
        has("x+y=1;x-y=1;x*y=0", "x = 1 | y = 0");
        // random linear systems with integer solutions
        Random rnd = new Random(99);
        for (int n = 2; n <= 6; n++) {
            for (int rep = 0; rep < 4; rep++) {
                int[] sol = new int[n];
                for (int i = 0; i < n; i++) sol[i] = rnd.nextInt(19) - 9;
                StringBuilder in = new StringBuilder(), ex = new StringBuilder();
                for (int i = 0; i < n; i++) {
                    long b = 0;
                    StringBuilder eq = new StringBuilder();
                    for (int j = 0; j < n; j++) {
                        int co = rnd.nextInt(11) - 5;
                        if (i == j) co += 30;
                        b += (long) co * sol[j];
                        if (j > 0) eq.append("+");
                        eq.append("(").append(co).append(")*x").append(j + 1);
                    }
                    in.append(eq).append("=").append(b).append(i < n - 1 ? ";" : "");
                    if (i > 0) ex.append(" | ");
                    ex.append("x").append(i + 1).append(" = ").append(sol[i]);
                }
                s(in.toString(), ex.toString());
            }
        }
    }

    static void inequalities() {
        s("x^2-4<0", "-2 < x < 2");
        s("x^2>=4", "x <= -2 or x >= 2");
        s("x^2>4", "x < -2 or x > 2");
        s("x^2<=4", "-2 <= x <= 2");
        a("x^2<0", "i:no solution");
        a("x^2>=0", "i:all real x");
        s("x^2>0", "x != 0");
        s("(x-1)^2>0", "x != 1");
        s("x^2-5x+6<0", "2 < x < 3");
        s("x^2-5x+6>0", "x < 2 or x > 3");
        s("x^2-5x+6<=0", "2 <= x <= 3");
        s("x^2-5x+6>=0", "x <= 2 or x >= 3");
        s("2x+1>0", "x > -0.5");
        s("x/3<5/7", "x < 15/7");
        s("3x<=9", "x <= 3");
        s("x!=3", "x != 3");
        s("x<>3", "x != 3");
        s("-x>2", "x < -2");
        s("x^3-x>0", "-1 < x < 0 or x > 1");
        s("x^3>=8", "x >= 2");
        s("x^2-2>0", "x < ≈-1.414213562373 or x > ≈" + "1.414213562373");
        s("x^2-2<0", "≈-1.414213562373 < x < ≈" + "1.414213562373");
        s("(x-1)(x-2)(x-3)<0", "x < 1 or 2 < x < 3");
        s("(x-1)(x-2)(x-3)>0", "1 < x < 2 or x > 3");
        a("x+1>x", "i:all real x");
        a("x+1<x", "i:no solution");
        a("x^2+1>0", "i:all real x");
        a("x^2+1<0", "i:no solution");
        s("x^2<=0", "x = 0");
        s("x^2-2x+1<=0", "x = 1");
        s("x^2-2x+1>=0", "");
        s("x>3", "x > 3");
        s("3<x", "x > 3");
        s("x>=3", "x >= 3");
        s("5>x", "x < 5");
        s("2<x", "x > 2");
        s("x^2>=1", "x <= -1 or x >= 1");
        s("x^4-5x^2+4<0", "-2 < x < -1 or 1 < x < 2");
        s("x(x-1)>=0", "x <= 0 or x >= 1");
        s("x^2<9", "-3 < x < 3");
        s("x^2<=9", "-3 <= x <= 3");
        s("x^2!=9", "x != -3 and x != 3");
        s("1<x^2", "x < -1 or x > 1");
        s("x<=x", "");
        a("x<=x", "i:all real x");
        a("2x<2x+1", "i:all real x");
        s("x^2-x-1>0", "x < ≈-0.618033988750 or x > ≈" + "1.618033988750");
        s("x^2+x-6<0", "-3 < x < 2");
        has("sin(x)>0", "numerical sign scan");
        has("ln(x)<1", "< ≈2.7182818");
        has("x^2>2^x", "numerical");
        has("cos(x)>=0", "numerical");
    }

    static void nonPolynomial() {
        roots("sin(x)=0.5", opt(), x -> Math.sin(x) - 0.5, 10);
        cpO("sin(x)=0.5", guess("0"), "0.523598775598");
        cpO("sin(x)=0.5", guess("3"), "2.617993877991");
        cpO("sin(x)=0.5", guess("10"), "8.901179185171");
        cpO("sin(x)=0.5", guess("-1"), "0.523598775598");
        cpO("sin(x)=0.5", guess("-3"), "-3.665191429188");
        has("sin(x)=0.5", "periodic");
        so("2^x=10", dec(15), "x = " + AP + "3.321928094887362");
        cp("2^x=10", "3.321928094887");
        roots("e^x=x+5", opt(), x -> Math.exp(x) - x - 5, 2);
        so("e^x=x+5", opt(), "x = " + AP + "-4.993216188648 | x = " + AP + "1.936847407220");
        so("ln(x)=1", opt(), "x = " + AP + "2.718281828459");
        so("x^x=27", opt(), "x = 3");
        so("x=cos(x)", opt(), "x = " + AP + "0.739085133215");
        so("sqrt(x)=3", opt(), "x = 9");
        so("1/x=2", opt(), "x = 0.5");
        so("1/x=3", opt(), "x = 1/3 ≈ 0.333333333333");
        so("abs(x)=3", opt(), "x = -3 | x = 3");
        so("abs(x)=0", opt(), "x = 0");
        so("x^2=pi", opt(), "x = " + AP + "-1.772453850906 | x = " + AP + "1.772453850906");
        so("x*pi=3", opt(), "x = " + AP + "0.954929658551");
        so("2^x=8", opt(), "x = 3");
        so("2^x=1/4", opt(), "x = -2");
        so("10^x=1000", opt(), "x = 3");
        so("e^x=1", opt(), "x = 0");
        so("ln(x)=0", opt(), "x = 1");
        so("log10(x)=2", opt(), "x = 100");
        so("sqrt(x+1)=2", opt(), "x = 3");
        so("x^(1/3)=2", opt(), "x = 8");
        so("cbrt(x)=-2", opt(), "x = -8");
        v("(-8)^(1/3)", "-2");
        so("exp(x)=-1", opt(), "");
        so("sqrt(x)=-1", opt(), "");
        so("1/x=0", opt(), "");
        so("sin(x)=2", opt(), "");
        a("exp(x)=-1", "i:no real solution found (numerical search in [-1000000, 1000000])");
        a("x=x+0*sin(x)", "i:the equation holds for every x in the search window (identity?)");
        a("sin(x)^2+cos(x)^2=1", "i:the equation holds for every x in the search window (identity?)");
        roots("tan(x)=1", opt(), x -> Math.tan(x) - 1, 5);
        roots("cos(x)+1=0", opt(), x -> Math.cos(x) + 1, 4);
        roots("x*sin(x)=0", opt(), x -> x * Math.sin(x), 5);
        roots("sin(x)=x/10", opt(), x -> Math.sin(x) - x / 10, 3);
        roots("x^3=e^x", opt(), x -> x * x * x - Math.exp(x), 2);
        roots("x^2=2^x", opt(), x -> x * x - Math.pow(2, x), 3);
        roots("atan(x)=1", opt(), x -> Math.atan(x) - 1, 1);
        roots("sinh(x)=2", opt(), x -> Math.sinh(x) - 2, 1);
        roots("x^5+sin(x)=1", opt(), x -> Math.pow(x, 5) + Math.sin(x) - 1, 1);
        roots("x+ln(x)=2", opt(), x -> x + Math.log(x) - 2, 1);
        roots("cos(x)=x^2", opt(), x -> Math.cos(x) - x * x, 2);
        roots("e^x+e^-x=4", opt(), x -> Math.exp(x) + Math.exp(-x) - 4, 2);
        roots("sigma(1/i^2,i,1,10)=x", opt(), x -> x - 1.5497677311665408, 1);
        roots("x^2=sqrt(2)", opt(), x -> x * x - Math.sqrt(2), 2);
        roots("log(x,2)=x-3", opt(), x -> Math.log(x) / Math.log(2) - x + 3, 2);
        roots("sin(x)=0.5", dec(40), x -> Math.sin(x) - 0.5, 5);
    }

    static void misc() {
        CalcOptions bad = guess("abc");
        has("x+1=2", "x = 1");
        hasO("x+1=2", bad, "Invalid start value");
        hasO("sin(x)=0.5", guess("2+1"), "periodic");
        so("x^2=4", guess("1"), "x = 2 | x = -2");
        so("x^2=4", guess("-1"), "x = -2 | x = 2");
        so("x^2+y^2=25;x-y=1", guess("4"), "x = 4 | y = 3 | x = -3 | y = -4");
        so("x^2+y^2=25;x-y=1", guess("-3"), "x = -3 | y = -4 | x = 4 | y = 3");
        // statements mixed with expressions
        v("2+3 ; x+1=5", "5 | x = 4");
        v("x+1=5 ; 2+3", "x = 4 | 5");
        v("1/3 ; y*2=3", "1/3 ≈ 0.333333333333 | y = 1.5");
        v("2+2;x+y=3;x-y=1;3*3", "4 | x = 2 | y = 1 | 9");
        v("x=1;y=2", "x = 1 | y = 2");
        a("x+y=1;2+2", "i:infinitely many solutions (1 independent equation, 1 free parameter: t1) | x = 1 - t1 | y = t1 | 4");
        v("1+1=2;x+1=2", "true | x = 1");
        // label / kind sanity
        CalcResult r = Calculator.evaluate("x+y=15;x-y=5", opt());
        check("kinds", r.lines.size() == 2 && r.lines.get(0).kind == CalcResult.Kind.SOLUTION && r.lines.get(0).label.equals("x") && r.lines.get(0).copy.equals("10"),
            r.lines.toString());
        r = Calculator.evaluate("1/3", opt());
        check("fraction line", r.lines.size() == 2 && r.lines.get(1).label.equals("fraction") && r.lines.get(1).copy.equals("1/3"), r.lines.toString());
        check("hasError false", !r.hasError(), "");
        r = Calculator.evaluate("1/0", opt());
        check("hasError true", r.hasError() && r.lines.get(0).kind == CalcResult.Kind.ERROR, "");
        r = Calculator.evaluate(null, opt());
        check("null input", r.hasError(), "");
        r = Calculator.evaluate("1+1", null);
        check("null options", !r.hasError() && r.lines.get(0).display.equals("2"), "");
        r = Calculator.evaluate("2^2000", opt());
        check("long number copy full", r.lines.get(0).copy.length() == 603 && r.lines.get(0).display.contains("(603 digits)"), r.lines.get(0).display);
        r = Calculator.evaluate("-0.0000000000001", opt());
        check("negative zero prints 0", !r.lines.get(0).display.contains("-0.0"), r.lines.get(0).display);
        v("-0.0000000000001", "-1/10000000000000 ≈ 0.000000000000");
        vo("0-0", opt(), "0");
        v("0*-1", "0");
        v("-0", "0");
        v("sin(0)*-1", "0");
        a("x*0=0", "i:infinitely many solutions (every x)");
        v("2 + 2", "4");
        v("2+\t2", "4");
        v("SQRT(16)", "4");
        v("Sin(0)", "0");
        v("PI", AP + "3.141592653590");
        s("X+1=3", "X = 2");
        s("x+1=3;X+1=5", "x = 2 | X = 4");
        // sigma var does not clash with an unknown of the same name
        s("x+sigma(x,x,1,3)=10", "x = 4");
        s("sigma(x,x,1,3)+x=10", "x = 4");
    }

    // ---------------- random / structural ----------------

    static void randomArithmetic() {
        Random rnd = new Random(2024);
        for (int t = 0; t < 40; t++) {
            String[] out = new String[1];
            BigInteger val = randomExpr(rnd, 4, out);
            cp(out[0], val.toString());
        }
        for (int t = 0; t < 30; t++) {
            int a = rnd.nextInt(2001) - 1000, b = rnd.nextInt(60) - 30;
            if (b == 0) b = 7;
            String as = a < 0 ? "(" + a + ")" : String.valueOf(a);
            String bs = b < 0 ? "(" + b + ")" : String.valueOf(b);
            v(as + " % " + bs, String.valueOf(Math.floorMod(a, b)));
            v(as + " // " + bs, String.valueOf(Math.floorMod(a, b)));
            v("mod(" + a + "," + b + ")", String.valueOf(Math.floorMod(a, b)));
            v("div(" + a + "," + b + ")", String.valueOf(Math.floorDiv(a, b)));
        }
        for (int t = 0; t < 20; t++) {
            long a = rnd.nextInt(100000), b = rnd.nextInt(99999) + 1;
            v("gcd(" + a + "," + b + ")", BigInteger.valueOf(a).gcd(BigInteger.valueOf(b)).toString());
        }
        for (int n = 0; n <= 25; n++) {
            cp("fib(" + n + ")", fibRef(n).toString());
            cp(n + "!", factorial(n).toString());
        }
    }

    static BigInteger randomExpr(Random rnd, int depth, String[] out) {
        if (depth == 0 || rnd.nextInt(5) == 0) {
            int v = rnd.nextInt(41) - 20;
            out[0] = v < 0 ? "(" + v + ")" : String.valueOf(v);
            return BigInteger.valueOf(v);
        }
        String[] l = new String[1], r = new String[1];
        BigInteger a = randomExpr(rnd, depth - 1, l), b = randomExpr(rnd, depth - 1, r);
        switch (rnd.nextInt(3)) {
            case 0:
                out[0] = "(" + l[0] + "+" + r[0] + ")";
                return a.add(b);
            case 1:
                out[0] = "(" + l[0] + "-" + r[0] + ")";
                return a.subtract(b);
            default:
                out[0] = "(" + l[0] + "*" + r[0] + ")";
                return a.multiply(b);
        }
    }

    static void timeouts() {
        CalcOptions o = new CalcOptions();
        o.maxMillis = 300;
        o.maxSigmaTerms = 100_000_000L;
        String[] heavy = {"sigma(sqrt(i)*ln(i+1),i,1,100000000)", "sigma(i!,i,1,3000)", "prod(i+0.5,i,1,100000000)", "sigma(sin(i)*cos(i),i,1,100000000)",
            "sigma(1,i,1,100000000)"};
        for (String h : heavy) {
            long t = System.nanoTime();
            CalcResult r = Calculator.evaluate(h, o);
            long ms = (System.nanoTime() - t) / 1_000_000;
            check("timeout returns in time: " + h, ms < 600 && r.hasError() && all(r).contains("Time limit"), ms + " ms: " + all(r));
        }
        CalcOptions o2 = new CalcOptions();
        o2.maxMillis = 200;
        o2.decimals = 1000;
        o2.maxDigits = 1_000_000;
        String[] heavy2 = {"sigma(ln(i),i,1,100000)", "sigma(exp(i/1000),i,1,100000)"};
        for (String h : heavy2) {
            long t = System.nanoTime();
            CalcResult r = Calculator.evaluate(h, o2);
            long ms = (System.nanoTime() - t) / 1_000_000;
            check("timeout (1000 decimals) returns in time: " + h, ms < 400 && r.hasError(), ms + " ms: " + all(r));
        }
        CalcOptions o3 = new CalcOptions();
        o3.maxMillis = 100;
        long t = System.nanoTime();
        CalcResult r = Calculator.evaluate("x^100+x+1=0", o3);
        long ms = (System.nanoTime() - t) / 1_000_000;
        check("high degree polynomial bounded", ms < 1000, ms + " ms: " + abbreviate(all(r)));
        t = System.nanoTime();
        o3.decimals = 1000;
        r = Calculator.evaluate("x^40-3x+1=0", o3);
        ms = (System.nanoTime() - t) / 1_000_000;
        check("1000-decimal polynomial bounded", ms < 1000, ms + " ms");
        t = System.nanoTime();
        r = Calculator.evaluate("sin(x)=0.5", o3);
        ms = (System.nanoTime() - t) / 1_000_000;
        check("1000-decimal sin(x)=0.5 bounded", ms < 1000, ms + " ms");
    }

    static String[] TOKENS = {"1", "2", "3.5", "0", "x", "y", "z", "(", ")", "[", "]", "{", "}", "+", "-", "*", "/", "^", "%", "//", "!", "=", "<", ">", "<=", ";", ",",
        "sin", "sqrt(", "pi", "e", "sigma(", "i", "1e5", "..", "abc", "@", " ", "\n", "10000", "2**", "fact(", "nCr(", "x^2", "=0", "prod(", "ln(", "99999999999",
        "!=", "<>", "log(", "1e-9", ".5", "root(", "atan2(", "round(", "gcd(", "fib(", "ans", "±", "√", "$"};

    static void fuzz() {
        Random rnd = new Random(31337);
        CalcOptions o = new CalcOptions();
        o.maxMillis = 400;
        o.maxDigits = 2000;
        ExecutorService ex = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        int bad = 0;
        for (int t = 0; t < 400; t++) {
            StringBuilder sb = new StringBuilder();
            int n = 1 + rnd.nextInt(25);
            for (int i = 0; i < n; i++) {
                if (rnd.nextInt(12) == 0) sb.append((char) (32 + rnd.nextInt(95)));
                else sb.append(TOKENS[rnd.nextInt(TOKENS.length)]);
            }
            final String in = sb.toString();
            Future<CalcResult> f = ex.submit(() -> Calculator.evaluate(in, o));
            String msg = null;
            try {
                CalcResult r = f.get(5, TimeUnit.SECONDS);
                if (r == null || r.lines.isEmpty()) msg = "no result lines";
            } catch (TimeoutException e) {
                msg = "HANG";
                f.cancel(true);
            } catch (Exception e) {
                msg = "THREW " + e;
            }
            record(msg == null, "fuzz[" + in.replace("\n", "\\n") + "]", "no throw / no hang", String.valueOf(msg));
            if (msg != null) bad++;
        }
        // targeted nasty inputs
        String[] nasty = {"x^x^x=2", "sigma(sigma(sigma(i,i,1,100),i,1,100),i,1,100)", "((((((((((x))))))))))=1", "x^2+y^2+z^2=1;x*y*z=1;x+y+z=1", "sin(x)*cos(y)=1;x+y=1",
            "x^100=1", "100^100^100", "2^(1/3)^(1/3)^(1/3)", "(2^0.5)^100000", "x^(1/2)=y;y^2=x", "sigma(x,x,1,10)=sigma(y,y,1,10)", "1/0;1/0;1/0", "x=x", "x/x=1", "0/x=0",
            "x^2=y^2;x=y", "a*b*c*d*f*g*h*j=1", "tan(x)=tan(x)", "e^e^e^e", "9^9^9^9", "fact(fact(fact(5)))", "nCr(1000000000,500000000)", "sqrt(10^19999)", "ln(10^19999)",
            "exp(exp(5))", "exp(exp(exp(2)))", "x^3+y^3=1;x+y=1;x*y=1", "sin(1e20)", "sin(10^1000)", "atan(10^1000)", "round(10^1000,5)", "fib(10^9)", "-(-(-(-1)))",
            "2!!!!!", "(1/3)^(1/3)", "x=y;y=z;z=x", "x+y=1;x+y=1", "x^2+x^2=2x^2", "1e-1000", "1e1000/1e999", "10^-10000"};
        for (String in : nasty) {
            Future<CalcResult> f = ex.submit(() -> Calculator.evaluate(in, o));
            String msg = null;
            try {
                CalcResult r = f.get(5, TimeUnit.SECONDS);
                if (r == null || r.lines.isEmpty()) msg = "no result lines";
            } catch (TimeoutException e) {
                msg = "HANG";
                f.cancel(true);
            } catch (Exception e) {
                msg = "THREW " + e;
            }
            record(msg == null, "nasty[" + in + "]", "no throw / no hang", String.valueOf(msg));
        }
        ex.shutdownNow();
    }

    static void threads() throws Exception {
        final String[] inputs = {"2+3*4", "x^2-5x+6=0", "x+y=15;x-y=5", "sin(1)", "1/3", "sigma(i,i,1,1000)", "2^200", "e^x=x+5", "x^2>=4", "100!", "pi", "x^2+y^2=25;x+y=7"};
        final CalcOptions o = new CalcOptions();
        final String[] base = new String[inputs.length];
        for (int i = 0; i < inputs.length; i++) base[i] = all(Calculator.evaluate(inputs[i], o));
        final int T = 8;
        final String[] problem = new String[1];
        Thread[] th = new Thread[T];
        for (int k = 0; k < T; k++) {
            final int kk = k;
            th[k] = new Thread(() -> {
                for (int it = 0; it < 60; it++) {
                    int i = (it + kk) % inputs.length;
                    String act = all(Calculator.evaluate(inputs[i], o));
                    if (!act.equals(base[i])) {
                        synchronized (problem) {
                            problem[0] = inputs[i] + " -> " + act;
                        }
                    }
                }
            });
            th[k].start();
        }
        for (Thread t : th) t.join();
        check("thread safety (8 threads x 60 calls)", problem[0] == null, String.valueOf(problem[0]));
    }

    // ---------------- benchmark ----------------

    static void time(String label, String in, CalcOptions o) {
        Calculator.evaluate(in, o);
        long t = System.nanoTime();
        CalcResult r = Calculator.evaluate(in, o);
        double ms = (System.nanoTime() - t) / 1e6;
        System.out.printf("  %-40s %9.1f ms   %s%n", label, ms, r.hasError() ? "ERROR " + all(r) : abbreviate(all(r)).substring(0, Math.min(60, abbreviate(all(r)).length())));
    }

    static void bench() {
        System.out.println("Benchmark (second run, JIT warm):");
        CalcOptions big = new CalcOptions();
        big.maxDigits = 100000;
        big.maxMillis = 60000;
        big.maxSigmaTerms = 10_000_000;
        time("2^100000", "2^100000", big);
        time("5000!", "5000!", big);
        time("sigma(i,i,1,1000000)", "sigma(i,i,1,1000000)", big);
        time("sigma(i^2+3i,i,1,1000000)", "sigma(i^2+3*i,i,1,1000000)", big);
        time("x^10-1=0 (10 roots)", "x^10-1=0", big);
        time("x^30-1=0 (30 roots)", "x^30-1=0", big);
        time("6x6 linear system", "10*x1+x2+2*x3-x4+3*x5+x6=21;x1+11*x2-x3+2*x4+x5-x6=12;2*x1+x2+12*x3+x4-x5+2*x6=33;-x1+2*x2+x3+13*x4+x5+x6=45;"
            + "3*x1-x2+x3+x4+14*x5-2*x6=11;x1+x2-x3+2*x4-2*x5+15*x6=64", big);
        time("sin(x)=0.5 (numeric)", "sin(x)=0.5", big);
        time("pi at 1000 decimals", "pi", dec(1000));
        CalcOptions one = new CalcOptions();
        one.decimals = 12;
        time("1000!", "1000!", one);
    }

    // ---------------- main ----------------

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("bench")) {
            bench();
            return;
        }
        String[] names = {"arithmetic", "functions", "bigNumbers", "sigma", "errors", "comparisons", "singleEquations", "systems", "inequalities", "nonPolynomial", "misc",
            "randomArithmetic", "timeouts", "fuzz"};
        Runnable[] groups = {CalcSelfTest::arithmetic, CalcSelfTest::functions, CalcSelfTest::bigNumbers, CalcSelfTest::sigmaTests, CalcSelfTest::errors, CalcSelfTest::comparisons,
            CalcSelfTest::singleEquations, CalcSelfTest::systems, CalcSelfTest::inequalities, CalcSelfTest::nonPolynomial, CalcSelfTest::misc, CalcSelfTest::randomArithmetic,
            CalcSelfTest::timeouts, CalcSelfTest::fuzz};
        for (int i = 0; i < groups.length; i++) {
            int before = total, bp = pass;
            long t = System.nanoTime();
            groups[i].run();
            System.out.printf("  group %-18s %4d cases, %4d failed (%d ms)%n", names[i], total - before, (total - before) - (pass - bp), (System.nanoTime() - t) / 1_000_000);
        }
        threads();
        for (String f : fails) System.out.println(f);
        System.out.println("PASS " + pass + "/" + total);
        if (args.length > 0 && args[0].equals("withbench")) bench();
        if (pass != total) System.exit(1);
    }
}
