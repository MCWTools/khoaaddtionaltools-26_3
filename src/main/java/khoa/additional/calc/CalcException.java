package khoa.additional.calc;

/** Internal checked-style error carrying a human message and an optional input position. */
final class CalcException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    int pos = -1;

    CalcException(String message) {
        super(message, null, false, false);
    }

    CalcException(String message, int pos) {
        super(message, null, false, false);
        this.pos = pos;
    }

    CalcException at(int p) {
        if (pos < 0) pos = p;
        return this;
    }

    String full() {
        return pos >= 0 ? getMessage() + " (at position " + (pos + 1) + ")" : getMessage();
    }
}
