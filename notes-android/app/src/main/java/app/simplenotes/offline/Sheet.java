package app.simplenotes.offline;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/** iOS-style choices at the bottom of the screen, with Cancel below them. */
final class Sheet {
    private final Dialog dialog;
    private final LinearLayout options;
    private final Context context;

    Sheet(Context context, String title) {
        this.context = context;
        dialog = new Dialog(context);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(10), 0, dp(10), dp(10));
        options = card();
        if (title != null) options.addView(line(title, 13, R.color.text2, null));
        column.addView(options);
        LinearLayout cancel = card();
        cancel.addView(line(context.getString(R.string.cancel), 18, R.color.accent, () -> { }));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        column.addView(cancel, p);

        dialog.setContentView(column);
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setWindowAnimations(android.R.style.Animation_InputMethod);
    }

    Sheet add(int label, boolean danger, Runnable action) {
        if (options.getChildCount() > 0) {
            View separator = new View(context);
            separator.setBackgroundColor(context.getColor(R.color.separator));
            options.addView(separator, new LinearLayout.LayoutParams(-1, 1));
        }
        options.addView(line(context.getString(label), 18, danger ? R.color.danger : R.color.accent, action));
        return this;
    }

    Dialog show() {
        dialog.show();
        return dialog;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.sheet_bg);
        card.setClipToOutline(true);
        return card;
    }

    private TextView line(String label, int sp, int color, Runnable action) {
        TextView t = new TextView(context);
        t.setText(label);
        t.setTextSize(sp);
        t.setTextColor(context.getColor(color));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(action == null ? 44 : 56));
        t.setPadding(dp(16), 0, dp(16), 0);
        if (action != null) {
            android.util.TypedValue ripple = new android.util.TypedValue();
            context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            t.setBackgroundResource(ripple.resourceId);
            t.setOnClickListener(v -> {
                dialog.dismiss();
                action.run();
            });
        }
        return t;
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
