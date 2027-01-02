package app.simplenotes.offline;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.SecretKey;

/** The whole app: the list, the editor sliding over it, and the code keypad on top of both. */
public class MainActivity extends Activity {
    private static final int SAVE_DELAY = 600, SLIDE = 320, MAX_MATCHES = 999;

    // Shared by consecutive instances, so that switching light/dark keeps an open note open.
    static Vault vault;
    static NoteStore store;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable save = this::saveNow;
    private View listScreen, editorScreen;
    private PinView pin;
    private BidiEditText search, editor, findText;
    private View findBar;
    private ScrollView scroll;
    private ImageButton lock;
    private NotesAdapter adapter;
    private Dialog sheet;

    /** The note in the editor, or null when the list is showing. */
    private Note open;
    private boolean loading;
    /** Where the search inside the note found something, and which of those is the current one. */
    private final List<int[]> matches = new ArrayList<>();
    private int match;
    /** The note was opened from a search in the list, so Back goes straight back there. */
    private boolean findFromList;
    /** A locked note that was open when the app was left; asks for the code on return. */
    private String reopenId;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (store == null) {
            vault = new Vault(getApplicationContext(), new Vault.AndroidDeviceKey());
            store = new NoteStore(new File(getFilesDir(), "notes"), vault);
        }
        setContentView(R.layout.main);
        listScreen = findViewById(R.id.list_screen);
        editorScreen = findViewById(R.id.editor_screen);
        pin = findViewById(R.id.pin);
        search = findViewById(R.id.search);
        editor = findViewById(R.id.editor);
        scroll = findViewById(R.id.scroll);
        lock = findViewById(R.id.lock);
        findBar = findViewById(R.id.find_bar);
        findText = findViewById(R.id.find_text);
        fitSystemBars();
        setUpList();
        setUpEditor();
        setUpFind();
        refresh();

        if (state != null) {
            Note note = find(state.getString("open"));
            if (note != null && (!note.locked || vault.isOpen())) {
                showEditor(note, false);
                int cursor = Math.min(state.getInt("cursor"), editor.length());
                editor.setSelection(cursor);
                if (state.getBoolean("typing")) editor.requestFocus();
                scroll.post(() -> scroll.scrollTo(0, state.getInt("scroll")));
            } else {
                reopenId = note != null ? note.id : state.getString("reopen");
            }
        }
    }

    private void fitSystemBars() {
        if (Build.VERSION.SDK_INT < 30) return; // older versions keep the content clear of the bars themselves
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        findViewById(R.id.root).setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            for (View screen : new View[]{listScreen, editorScreen, pin}) screen.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    // ---- List ----

    private void setUpList() {
        adapter = new NotesAdapter(this);
        ListView list = findViewById(R.id.list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> openNote((Note) adapter.getItem(position)));
        list.setOnItemLongClickListener((p, v, position, id) -> {
            Note note = (Note) adapter.getItem(position);
            show(new Sheet(this, null)
                    .add(note.locked ? R.string.unlock : R.string.lock, false, () -> toggleLock(note))
                    .add(R.string.delete, true, () -> confirmDelete(note)));
            return true;
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard();
            }

            @Override
            public void onScroll(android.widget.AbsListView view, int first, int visible, int total) { }
        });
        findViewById(R.id.compose).setOnClickListener(v -> openNote(store.create()));
        View clear = findViewById(R.id.clear);
        clear.setOnClickListener(v -> search.setText(""));
        search.addTextChangedListener(new After(() -> {
            clear.setVisibility(search.length() > 0 ? View.VISIBLE : View.GONE);
            refresh();
            list.setSelection(0);
        }));
        search.setOnEditorActionListener((v, action, event) -> {
            hideKeyboard();
            return true;
        });
    }

    private void refresh() {
        String query = search.getText().toString();
        adapter.show(store.notes, query);
        int n = adapter.noteCount;
        TextView empty = findViewById(R.id.empty);
        empty.setVisibility(n == 0 ? View.VISIBLE : View.GONE);
        empty.setText(NotesAdapter.pattern(query) == null ? R.string.no_notes : R.string.no_results);
        this.<TextView>findViewById(R.id.count).setText(n == 0 ? "" : n == 1 ? "1 note" : n + " notes");
    }

    private Note find(String id) {
        for (Note n : store.notes) if (n.id.equals(id)) return n;
        return null;
    }

    // ---- Editor ----

    private void setUpEditor() {
        findViewById(R.id.back).setOnClickListener(v -> closeEditor());
        findViewById(R.id.trash).setOnClickListener(v -> confirmDelete(open));
        lock.setOnClickListener(v -> {
            if (open.locked) show(new Sheet(this, null).add(R.string.unlock, true, () -> toggleLock(open)));
            else toggleLock(open);
        });
        editor.addTextChangedListener(new After(() -> {
            styleTitle();
            if (loading) return;
            if (finding()) find(false);
            handler.removeCallbacks(save);
            handler.postDelayed(save, SAVE_DELAY);
        }));
        // Keep the cursor in sight when the keyboard comes up.
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t >= ob - ot) return;
            if (editor.isFocused()) scroll.post(() -> reveal(editor.getSelectionEnd()));
            else if (finding()) scroll.post(this::revealMatch);
        });
    }

    private void openNote(Note note) {
        if (open != null || pin.getVisibility() == View.VISIBLE) return;
        if (note.locked) withCode(() -> {
            try {
                note.text = vault.decrypt(note);
            } catch (GeneralSecurityException e) {
                Log.e("Notes", "Can't decrypt", e);
                closeVault();
                toast("This note can’t be opened");
                return;
            }
            showEditor(note, true);
        });
        else showEditor(note, true);
    }

    private void showEditor(Note note, boolean animate) {
        open = note;
        boolean isNew = note.text == null;
        if (isNew) note.text = "";
        loading = true;
        editor.load(note.text);
        loading = false;
        scroll.scrollTo(0, 0);
        showLockState();
        Pattern query = NotesAdapter.pattern(search.getText().toString());
        if (query != null && !isNew) openFind(search.getText().toString().trim(), true);

        editorScreen.setVisibility(View.VISIBLE);
        if (isNew) {
            editor.requestFocus();
            // Once the window has settled, or the keyboard may not come.
            editor.post(() -> keyboard().showSoftInput(editor, 0));
        } else {
            hideKeyboard();
            editorScreen.requestFocus();
        }
        if (animate) slide(true);
        else listScreen.setVisibility(View.INVISIBLE);
    }

    private void closeEditor() {
        if (open == null) return;
        Note note = open;
        saveNow();
        open = null;
        closeFind();
        // Emptied notes disappear, like ones that never got any text.
        if (note.text != null && note.text.trim().isEmpty()) store.delete(note);
        if (note.locked) {
            note.text = null;
            closeVault();
        }
        hideKeyboard();
        listScreen.requestFocus();
        refresh();
        slide(false);
    }

    /** Lets the editor slide in from the right over the list, or out again. */
    private void slide(boolean in) {
        float width = getResources().getDisplayMetrics().widthPixels;
        PathInterpolator curve = new PathInterpolator(0.25f, 0.9f, 0.3f, 1f);
        listScreen.animate().cancel();
        editorScreen.animate().cancel();
        listScreen.setVisibility(View.VISIBLE);
        if (in) {
            editorScreen.setTranslationX(width);
            listScreen.setTranslationX(0);
        }
        listScreen.animate().translationX(in ? -width / 4 : 0).setDuration(SLIDE).setInterpolator(curve).withLayer();
        editorScreen.animate().translationX(in ? 0 : width).setDuration(SLIDE).setInterpolator(curve).withLayer()
                .withEndAction(() -> {
                    if (open != null) {
                        listScreen.setVisibility(View.INVISIBLE);
                    } else {
                        editorScreen.setVisibility(View.GONE);
                        clearEditor();
                    }
                });
    }

    private void clearEditor() {
        loading = true;
        editor.setText("");
        loading = false;
    }

    /** Saves the open note if its text changed. */
    private void saveNow() {
        handler.removeCallbacks(save);
        if (open == null) return;
        String text = editor.getText().toString();
        if (text.equals(open.text)) return;
        open.text = text;
        open.modified = System.currentTimeMillis();
        write(open);
    }

    private boolean write(Note note) {
        if (store.writeFailed) {
            store.writeFailed = false;
            toast("Saving failed. Is the phone’s storage full?");
        }
        try {
            store.save(note);
            return true;
        } catch (GeneralSecurityException e) {
            Log.e("Notes", "Can't encrypt", e);
            toast("Saving failed");
            return false;
        }
    }

    /** The first line is the title: bigger and bold. */
    private void styleTitle() {
        Editable s = editor.getText();
        int end = TextUtils.indexOf(s, '\n');
        if (end < 0) end = s.length();
        Object[] styles = s.getSpans(0, s.length(), TitleStyle.class);
        if (styles.length == 2 && s.getSpanStart(styles[0]) == 0 && s.getSpanEnd(styles[0]) == end
                && s.getSpanStart(styles[1]) == 0 && s.getSpanEnd(styles[1]) == end) return;
        for (Object o : styles) s.removeSpan(o);
        s.setSpan(new TitleSize(), 0, end, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        s.setSpan(new TitleBold(), 0, end, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
    }

    private interface TitleStyle { }

    private static final class TitleSize extends RelativeSizeSpan implements TitleStyle {
        TitleSize() {
            super(1.5f);
        }
    }

    private static final class TitleBold extends StyleSpan implements TitleStyle {
        TitleBold() {
            super(Typeface.BOLD);
        }
    }

    // ---- Searching inside the open note ----

    private void setUpFind() {
        findViewById(R.id.find).setOnClickListener(v -> {
            if (finding()) {
                closeFind();
                return;
            }
            openFind("", false);
            findText.requestFocus();
            findText.post(() -> keyboard().showSoftInput(findText, 0));
        });
        findViewById(R.id.find_previous).setOnClickListener(v -> step(-1));
        findViewById(R.id.find_next).setOnClickListener(v -> step(1));
        findViewById(R.id.find_close).setOnClickListener(v -> closeFind());
        findText.addTextChangedListener(new After(() -> {
            if (finding()) find(true);
        }));
        findText.setOnEditorActionListener((v, action, event) -> {
            step(1);
            return true;
        });
    }

    private boolean finding() {
        return findBar.getVisibility() == View.VISIBLE;
    }

    private void openFind(String query, boolean fromList) {
        findFromList = fromList;
        findBar.setVisibility(View.VISIBLE);
        findText.setText(query);
        findText.setSelection(findText.length());
    }

    private void closeFind() {
        if (!finding()) return;
        if (findText.isFocused()) {
            hideKeyboard();
            editorScreen.requestFocus();
        }
        findBar.setVisibility(View.GONE);
        findText.setText("");
        matches.clear();
        showMatches();
    }

    /** @param restart go to the first match; otherwise stay put, as the note itself was edited */
    private void find(boolean restart) {
        matches.clear();
        Pattern query = NotesAdapter.pattern(findText.getText().toString());
        if (query != null) {
            Matcher m = query.matcher(editor.getText().toString());
            while (matches.size() < MAX_MATCHES && m.find()) matches.add(new int[]{m.start(), m.end()});
        }
        match = restart ? 0 : Math.max(0, Math.min(match, matches.size() - 1));
        showMatches();
        if (restart) editor.post(this::revealMatch);
    }

    private void step(int by) {
        if (matches.isEmpty()) return;
        match = Math.floorMod(match + by, matches.size());
        showMatches();
        revealMatch();
    }

    private void revealMatch() {
        if (match < matches.size()) reveal(matches.get(match)[0]);
    }

    private void showMatches() {
        Editable s = editor.getText();
        for (MatchSpan span : s.getSpans(0, s.length(), MatchSpan.class)) s.removeSpan(span);
        for (int i = 0; i < matches.size(); i++) {
            int color = getColor(i == match ? R.color.highlight_current : R.color.highlight);
            s.setSpan(new MatchSpan(color), matches.get(i)[0], matches.get(i)[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        boolean any = !matches.isEmpty();
        this.<TextView>findViewById(R.id.find_count).setText(
                any ? (match + 1) + "/" + matches.size() : findText.getText().toString().trim().isEmpty() ? "" : "0");
        for (int id : new int[]{R.id.find_previous, R.id.find_next}) {
            findViewById(id).setEnabled(any);
            findViewById(id).setAlpha(any ? 1 : 0.35f);
        }
    }

    private static final class MatchSpan extends BackgroundColorSpan {
        MatchSpan(int color) {
            super(color);
        }
    }

    private void reveal(int offset) {
        Layout layout = editor.getLayout();
        if (layout == null || offset < 0 || offset > editor.length()) return;
        int line = layout.getLineForOffset(offset), pad = editor.getTotalPaddingTop();
        int margin = editor.getLineHeight();
        editor.requestRectangleOnScreen(new Rect(0, Math.max(0, layout.getLineTop(line) + pad - margin),
                1, layout.getLineBottom(line) + pad + margin), true);
    }

    // ---- Locking and deleting ----

    /** Runs the action with the vault open, asking for the code (or for choosing one) first. */
    private void withCode(Runnable action) {
        if (vault.isOpen()) {
            action.run();
            return;
        }
        hideKeyboard();
        pin.open(vault, !store.hasLocked(), new PinView.Listener() {
            @Override
            public void onKey(SecretKey key) {
                vault.open(key);
                updateSecure();
                action.run();
            }

            @Override
            public void onCancel() {
                updateSecure();
            }
        });
        updateSecure();
    }

    private void toggleLock(Note note) {
        withCode(() -> {
            boolean wasLocked = note.locked;
            if (note == open) saveNow();
            try {
                if (wasLocked && note != open) note.text = vault.decrypt(note);
                note.locked = !wasLocked;
                if (!write(note)) note.locked = wasLocked;
            } catch (GeneralSecurityException e) {
                Log.e("Notes", "Can't decrypt", e);
                toast("This note can’t be opened");
            }
            if (note != open && note.locked) note.text = null;
            if (note != open || !note.locked) closeVault();
            if (note.locked != wasLocked) toast(note.locked ? "Note locked" : "Lock removed");
            if (note == open) showLockState();
            refresh();
        });
    }

    private void showLockState() {
        lock.setImageResource(open.locked ? R.drawable.ic_locked : R.drawable.ic_unlocked);
        lock.setContentDescription(getString(open.locked ? R.string.unlock : R.string.lock));
        // Ask the keyboard not to learn from what's typed in a locked note.
        int options = EditorInfo.IME_FLAG_NO_EXTRACT_UI | (open.locked ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0);
        if (editor.getImeOptions() != options) {
            editor.setImeOptions(options);
            keyboard().restartInput(editor);
            findText.setImeOptions(options | EditorInfo.IME_ACTION_SEARCH);
        }
        updateSecure();
    }

    private void closeVault() {
        vault.close();
        updateSecure();
    }

    /** Hides locked content from screenshots and from the recent apps screen. */
    private void updateSecure() {
        boolean secure = vault.isOpen() || pin.getVisibility() == View.VISIBLE;
        getWindow().setFlags(secure ? WindowManager.LayoutParams.FLAG_SECURE : 0, WindowManager.LayoutParams.FLAG_SECURE);
    }

    /** A locked note can only be deleted with the code; when it is open, that was entered already. */
    private void confirmDelete(Note note) {
        show(new Sheet(this, "This can’t be undone.").add(R.string.delete, true, () -> {
            if (note == open) {
                // Emptying it first makes closing the editor delete it.
                handler.removeCallbacks(save);
                loading = true;
                editor.setText("");
                loading = false;
                note.text = "";
                closeEditor();
            } else if (note.locked) {
                withCode(() -> {
                    closeVault();
                    store.delete(note);
                    refresh();
                    toast("Note deleted");
                });
            } else {
                store.delete(note);
                refresh();
            }
        }));
    }

    // ---- Coming and going ----

    @Override
    protected void onStart() {
        super.onStart();
        refresh(); // the date headings may have moved on
        Note note = reopenId == null ? null : find(reopenId);
        reopenId = null;
        if (note != null) openNote(note);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveNow();
        store.flush();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("reopen", reopenId);
        if (open == null) return;
        state.putString("open", open.id);
        state.putInt("cursor", Math.max(0, editor.getSelectionEnd()));
        state.putInt("scroll", scroll.getScrollY());
        state.putBoolean("typing", editor.isFocused());
    }

    /** Leaving the app locks everything again. */
    @Override
    protected void onStop() {
        super.onStop();
        if (isChangingConfigurations()) return;
        if (sheet != null) sheet.dismiss();
        if (pin.getVisibility() == View.VISIBLE) pin.cancel();
        if (open != null && open.locked) {
            reopenId = open.id;
            open.text = null;
            open = null;
            closeFind();
            editorScreen.animate().cancel();
            listScreen.animate().cancel();
            clearEditor();
            editorScreen.setVisibility(View.GONE);
            listScreen.setTranslationX(0);
            listScreen.setVisibility(View.VISIBLE);
        }
        closeVault();
    }

    @Override
    protected void onDestroy() {
        if (sheet != null) sheet.dismiss();
        pin.close();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (pin.getVisibility() == View.VISIBLE) pin.cancel();
        else if (finding() && !findFromList) closeFind();
        else if (open != null) closeEditor();
        else if (search.length() > 0) search.setText("");
        else super.onBackPressed();
    }

    // ---- Small helpers ----

    private void show(Sheet s) {
        hideKeyboard();
        sheet = s.show();
    }

    private InputMethodManager keyboard() {
        return getSystemService(InputMethodManager.class);
    }

    private void hideKeyboard() {
        keyboard().hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static final class After implements TextWatcher {
        private final Runnable action;

        After(Runnable action) {
            this.action = action;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) { }

        @Override
        public void afterTextChanged(Editable s) {
            action.run();
        }
    }
}
