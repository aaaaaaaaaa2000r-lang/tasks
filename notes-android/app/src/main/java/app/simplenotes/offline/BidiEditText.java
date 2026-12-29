package app.simplenotes.offline;

import android.content.Context;
import android.text.TextDirectionHeuristic;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.widget.EditText;

/** A text field in which every line gets its own direction, see {@link Bidi}. Pastes as plain text. */
public class BidiEditText extends EditText {
    private Bidi bidi;

    public BidiEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    // Called from the super constructor too, hence created on demand.
    private Bidi bidi() {
        if (bidi == null) {
            bidi = new Bidi();
            bidi.neutralIsRtl = localeIsRtl();
        }
        return bidi;
    }

    private static boolean localeIsRtl() {
        return TextUtils.getLayoutDirectionFromLocale(java.util.Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL;
    }

    /** Android 10+ lays text out with this. Older versions go by the first letter of each line. */
    @Override
    public TextDirectionHeuristic getTextDirectionHeuristic() {
        return bidi();
    }

    /** Replaces the whole text; lines without letters follow the first line that has some. */
    void load(String text) {
        int d = Bidi.NEUTRAL;
        for (int start = 0; start < text.length() && d == Bidi.NEUTRAL; ) {
            int end = lineEnd(text, start);
            d = Bidi.direction(text, start, end);
            start = end + 1;
        }
        bidi().neutralIsRtl = d == Bidi.NEUTRAL ? localeIsRtl() : d == Bidi.RTL;
        setText(text);
    }

    /** Remember the direction of the line being written, so that Enter continues on the same side. */
    @Override
    protected void onSelectionChanged(int selStart, int selEnd) {
        super.onSelectionChanged(selStart, selEnd);
        CharSequence s = getText();
        if (s == null || selEnd < 0) return;
        int end = lineEnd(s, selEnd);
        for (int start = Math.min(selEnd, end); end >= 0; end = start - 1, start = end) {
            while (start > 0 && s.charAt(start - 1) != '\n') start--;
            int d = Bidi.direction(s, start, end);
            if (d != Bidi.NEUTRAL) {
                bidi().neutralIsRtl = d == Bidi.RTL;
                return;
            }
        }
    }

    private static int lineEnd(CharSequence s, int from) {
        int end = TextUtils.indexOf(s, '\n', from);
        return end < 0 ? s.length() : end;
    }

    @Override
    public boolean onTextContextMenuItem(int id) {
        return super.onTextContextMenuItem(id == android.R.id.paste ? android.R.id.pasteAsPlainText : id);
    }
}
