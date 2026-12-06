package khoa.additional.calc;

/** User-tunable options for one {@link Calculator#evaluate} call. */
public final class CalcOptions {
    /** Digits after the decimal point shown for non-integers (0..1000). */
    public int decimals = 12;
    /** Refuse any integer or numerator/denominator with more digits than this. */
    public int maxDigits = 20000;
    /** Wall-clock budget for one evaluate() call in milliseconds. */
    public long maxMillis = 3000;
    /** Max iterations of one sigma()/prod(). */
    public long maxSigmaTerms = 1_000_000;
    /** Trigonometry in degrees instead of radians. */
    public boolean degrees = false;
    /** Optional numeric start value (as text) for numeric root finding; null = automatic. */
    public String startGuess = null;
    /** Numbers with more digits than this are shortened in the display text (copy stays full). */
    public int displayDigitsLimit = 400;
}
