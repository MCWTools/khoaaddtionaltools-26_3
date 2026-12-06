package khoa.additional.calc;

import java.util.ArrayList;
import java.util.List;

/** Result of {@link Calculator#evaluate}: an ordered list of result lines. */
public final class CalcResult {
    public final List<Line> lines = new ArrayList<>();

    public boolean hasError() {
        for (Line l : lines) {
            if (l.kind == Kind.ERROR) return true;
        }
        return false;
    }

    public enum Kind { VALUE, SOLUTION, INFO, ERROR }

    public static final class Line {
        public final Kind kind;
        /** Name such as "x", or "" when the line has no label. */
        public final String label;
        /** Text shown after the label. */
        public final String display;
        /** Full exact text to copy. */
        public final String copy;

        public Line(Kind kind, String label, String display, String copy) {
            this.kind = kind;
            this.label = label;
            this.display = display;
            this.copy = copy;
        }

        @Override
        public String toString() {
            return kind + ":" + (label.isEmpty() ? "" : label + " = ") + display;
        }
    }
}
