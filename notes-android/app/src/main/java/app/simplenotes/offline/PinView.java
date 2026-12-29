package app.simplenotes.offline;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.security.GeneralSecurityException;

import javax.crypto.SecretKey;

/** Full-screen keypad for entering the 4-digit code, or for choosing one. */
public class PinView extends LinearLayout {
    interface Listener {
        /** The code was right (or a new one was set), here is the notes key. */
        void onKey(SecretKey key);
        void onCancel();
    }

    private static final int DIGITS = 4;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView title, message, forgot;
    private final LinearLayout dots;
    private Vault vault;
    private Listener listener;
    private boolean creating, busy;
    private String entered = "", chosen;
    /** Changes whenever the screen opens or closes, so that late results are dropped. */
    private int session;

    public PinView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);

        title = text(22, R.color.text);
        addView(title);
        message = text(15, R.color.text2);
        message.setPadding(dp(32), dp(8), dp(32), 0);
        message.setMinLines(3);
        addView(message);

        dots = new LinearLayout(context);
        dots.setPadding(0, dp(8), 0, dp(32));
        for (int i = 0; i < DIGITS; i++) {
            View dot = new View(context);
            dot.setBackgroundResource(R.drawable.dot);
            LayoutParams p = new LayoutParams(dp(14), dp(14));
            p.setMargins(dp(12), 0, dp(12), 0);
            dots.addView(dot, p);
        }
        addView(dots, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        GridLayout keys = new GridLayout(context);
        keys.setColumnCount(3);
        for (int i = 1; i <= 9; i++) keys.addView(digit(i), key());
        TextView cancel = text(17, R.color.text);
        cancel.setText(R.string.cancel);
        cancel.setOnClickListener(v -> cancel());
        keys.addView(cancel, key());
        keys.addView(digit(0), key());
        ImageButton erase = new ImageButton(context);
        erase.setImageResource(R.drawable.ic_backspace);
        erase.setBackground(null);
        erase.setContentDescription("Erase");
        erase.setOnClickListener(v -> {
            if (!busy && !entered.isEmpty()) show(entered.substring(0, entered.length() - 1));
        });
        keys.addView(erase, key());
        addView(keys, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        forgot = text(15, R.color.accent);
        forgot.setText("Set a new code");
        forgot.setPadding(dp(16), dp(16), dp(16), dp(16));
        forgot.setOnClickListener(v -> {
            if (!busy) startCreating();
        });
        addView(forgot, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    /** @param canReset whether nothing is locked at the moment, so a new code can do no harm */
    void open(Vault vault, boolean canReset, Listener listener) {
        this.vault = vault;
        this.listener = listener;
        session++;
        busy = false;
        forgot.setVisibility(canReset && vault.exists() ? VISIBLE : INVISIBLE);
        if (vault.exists()) {
            creating = false;
            title.setText("Enter code");
            message.setText("");
            show("");
            countDown();
        } else {
            startCreating();
        }
        setVisibility(VISIBLE);
        setAlpha(0);
        animate().alpha(1).setDuration(180).start();
        requestFocus();
    }

    void close() {
        session++;
        entered = "";
        chosen = null;
        main.removeCallbacksAndMessages(null);
        animate().cancel();
        setVisibility(GONE);
    }

    void cancel() {
        close();
        listener.onCancel();
    }

    private void startCreating() {
        main.removeCallbacksAndMessages(null);
        creating = true;
        busy = false;
        chosen = null;
        forgot.setVisibility(INVISIBLE);
        title.setText("Create a code");
        message.setText("One 4-digit code for all your locked notes.\nIf you forget it, they can’t be recovered.");
        show("");
    }

    private void press(int digit) {
        if (busy || entered.length() == DIGITS) return;
        show(entered + digit);
        if (entered.length() < DIGITS) return;
        busy = true;
        // Let the last dot fill before moving on.
        main.postDelayed(this::submit, 120);
    }

    private void submit() {
        String code = entered;
        if (creating && chosen == null) {
            chosen = code;
            busy = false;
            title.setText("Repeat the code");
            show("");
            return;
        }
        if (creating && !chosen.equals(code)) {
            startCreating();
            message.setText("The codes didn’t match. Try again.");
            shake();
            return;
        }
        boolean create = creating;
        int started = session;
        new Thread(() -> {
            SecretKey key = null;
            boolean broken = false;
            try {
                key = create ? vault.create(code) : vault.unlock(code);
            } catch (GeneralSecurityException | java.io.IOException | RuntimeException e) {
                android.util.Log.e("Notes", "Code check failed", e);
                broken = true;
            }
            SecretKey result = key;
            boolean failed = broken;
            main.post(() -> {
                if (started != session) return;
                if (result != null) {
                    close();
                    listener.onKey(result);
                    return;
                }
                busy = false;
                message.setText(failed ? "Something went wrong with this phone’s secure storage." : "Wrong code");
                show("");
                shake();
                countDown();
            });
        }).start();
    }

    /** Blocks the keypad while the vault demands a pause after too many wrong codes. */
    private void countDown() {
        long wait = vault.waitMillis();
        if (wait == 0) {
            if (busy) message.setText("");
            busy = false;
            return;
        }
        busy = true;
        long s = (wait + 999) / 1000;
        message.setText("Too many wrong codes.\nTry again in " + (s >= 60 ? s / 60 + " min " : "") + s % 60 + " s");
        main.postDelayed(this::countDown, 500);
    }

    private void show(String digits) {
        entered = digits;
        for (int i = 0; i < DIGITS; i++) dots.getChildAt(i).setActivated(i < digits.length());
        dots.setContentDescription(digits.length() + " of " + DIGITS + " digits entered");
        dots.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    private void shake() {
        dots.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        float d = dp(12);
        ObjectAnimator.ofFloat(dots, "translationX", 0, -d, d, -d, d, -d / 2, d / 2, 0).setDuration(400).start();
    }

    private View digit(int n) {
        TextView key = text(30, R.color.text);
        key.setText(String.valueOf(n));
        key.setBackgroundResource(R.drawable.key_bg);
        key.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            press(n);
        });
        return key;
    }

    private GridLayout.LayoutParams key() {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = p.height = dp(74);
        p.setGravity(Gravity.CENTER); // rather than lined up by text baseline
        p.setMargins(dp(12), dp(7), dp(12), dp(7));
        return p;
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(sp);
        t.setTextColor(getContext().getColor(color));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
