package app.simplenotes.offline;

import android.text.TextDirectionHeuristic;

/**
 * Picks the writing direction of one paragraph of mixed Hebrew/English text: right-to-left when it
 * starts with a Hebrew word or when most of its words are Hebrew. So an English word that
 * happens to open a Hebrew sentence doesn't flip the whole line.
 */
final class Bidi implements TextDirectionHeuristic {
    static final int NEUTRAL = 0, LTR = 1, RTL = 2;

    /** Direction of lines without any letters yet (such as a fresh empty line). */
    boolean neutralIsRtl;

    static int direction(CharSequence s, int start, int end) {
        int rtl = 0, ltr = 0, first = NEUTRAL, previous = NEUTRAL;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (previous == NEUTRAL && c == 'h' && isUrl(s, i, end)) {
                while (i < end && !Character.isWhitespace(s.charAt(i))) i++;
                continue;
            }
            int kind = kind(c);
            // Digits, points and quote marks inside a word (such as צה"ל) don't split it.
            if (kind == NEUTRAL && !Character.isWhitespace(c)) continue;
            if (kind != previous) { // a new word, or a switch as in הboard
                if (kind == RTL) rtl++;
                else if (kind == LTR) ltr++;
                if (first == NEUTRAL) first = kind;
            }
            previous = kind;
        }
        if (first == NEUTRAL) return NEUTRAL;
        return first == RTL || rtl > ltr ? RTL : LTR;
    }

    static boolean isRtl(CharSequence s) {
        return direction(s, 0, s.length()) == RTL;
    }

    private static boolean isUrl(CharSequence s, int i, int end) {
        String head = s.subSequence(i, Math.min(end, i + 8)).toString();
        return head.startsWith("http://") || head.startsWith("https://");
    }

    private static int kind(char c) {
        switch (Character.getDirectionality(c)) {
            case Character.DIRECTIONALITY_LEFT_TO_RIGHT:
                return LTR;
            case Character.DIRECTIONALITY_RIGHT_TO_LEFT:
            case Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC:
                return RTL;
            default:
                return NEUTRAL;
        }
    }

    @Override
    public boolean isRtl(CharSequence s, int start, int count) {
        int d = direction(s, start, start + count);
        return d == NEUTRAL ? neutralIsRtl : d == RTL;
    }

    @Override
    public boolean isRtl(char[] array, int start, int count) {
        return isRtl(java.nio.CharBuffer.wrap(array), start, count);
    }
}
