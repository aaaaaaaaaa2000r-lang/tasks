package app.simplenotes.offline;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.LocalDate;
import java.util.function.BooleanSupplier;

import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-420dpi")
public class NotesTest {
    /** Stands in for the phone's keystore, which doesn't exist on a computer. */
    static class FakeDeviceKey implements Vault.DeviceKey {
        SecretKey key;
        public void renew() throws java.security.GeneralSecurityException {
            KeyGenerator g = KeyGenerator.getInstance("AES"); g.init(256); key = g.generateKey();
        }
        public Cipher encryptor() throws java.security.GeneralSecurityException {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key); return c;
        }
        public Cipher decryptor(byte[] iv) throws java.security.GeneralSecurityException {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv)); return c;
        }
    }

    static final String HEBREW = "לעשות את הboard נקי", ENGLISH = "make שחיינים cry";
    Context context;
    FakeDeviceKey device = new FakeDeviceKey();
    File dir;
    ActivityController<MainActivity> controller;
    MainActivity app;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        dir = new File(context.getFilesDir(), "notes");
        restartProcess();
    }

    void restartProcess() {
        MainActivity.vault = new Vault(context, device);
        MainActivity.store = new NoteStore(dir, MainActivity.vault);
    }

    void launch() {
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        app = controller.get();
        idle();
    }

    void idle() { Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900)); }

    void await(BooleanSupplier done) throws Exception {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) { Thread.sleep(50); idle(); }
        assertTrue(done.getAsBoolean());
    }

    <T extends View> T view(int id) { return app.findViewById(id); }
    BidiEditText editor() { return view(R.id.editor); }
    boolean shown(int id) { return view(id).getVisibility() == View.VISIBLE; }

    Note add(String text, long daysAgo) throws Exception {
        Note n = MainActivity.store.create();
        n.text = text;
        n.modified = System.currentTimeMillis() - daysAgo * 86_400_000L;
        MainActivity.store.save(n);
        return n;
    }

    void code(String digits) {
        for (char c : digits.toCharArray()) {
            java.util.ArrayList<View> found = new java.util.ArrayList<>();
            view(R.id.pin).findViewsWithText(found, String.valueOf(c), View.FIND_VIEWS_WITH_TEXT);
            for (View v : found) if (((TextView) v).getText().length() == 1) v.performClick();
        }
        idle();
    }

    void tapNote(int position) {
        ListView list = view(R.id.list);
        list.performItemClick(null, position, position);
        idle();
    }

    boolean onDisk(String text) throws Exception {
        MainActivity.store.flush();
        try (java.util.stream.Stream<Path> files = Files.walk(context.getDataDir().toPath())) {
            for (Path p : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator)
                if (new String(Files.readAllBytes(p), StandardCharsets.UTF_8).contains(text)) return true;
        }
        return false;
    }

    void shot(String name) throws Exception {
        idle();
        View root = view(R.id.root);
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        new File("build/shots").mkdirs();
        try (OutputStream out = new FileOutputStream("build/shots/" + name + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    @Test public void directions() {
        assertEquals(Bidi.RTL, Bidi.direction(HEBREW, 0, HEBREW.length()));
        assertEquals(Bidi.LTR, Bidi.direction(ENGLISH, 0, ENGLISH.length()));
        assertTrue(Bidi.isRtl("iPhone שלי נשבר אתמול"));
        assertTrue(Bidi.isRtl("https://example.com/a קישור"));
        assertTrue(Bidi.isRtl("123. צה\"ל"));
        assertFalse(Bidi.isRtl("don't stop, צה\"ל now"));
        assertFalse(Bidi.isRtl("milk, eggs, לחם שחור"));
        assertFalse(Bidi.isRtl("make שחיינים"));
        assertEquals(Bidi.NEUTRAL, Bidi.direction("12:30 !", 0, 7));
    }

    @Test public void editorLaysOutEveryLineInItsOwnDirection() throws Exception {
        launch();
        view(R.id.compose).performClick();
        idle();
        BidiEditText e = editor();
        String text = HEBREW + "\n" + ENGLISH + "\niPhone שלי נשבר אתמול\n";
        for (int i = 0; i < text.length(); i++) e.getText().insert(e.getSelectionEnd(), text.substring(i, i + 1));
        idle();
        int[] expected = {-1, 1, -1, -1}; // the last, still empty line stays on the Hebrew side
        assertEquals(4, e.getLineCount());
        for (int i = 0; i < 4; i++) assertEquals("line " + i, expected[i], e.getLayout().getParagraphDirection(i));
        shot("editor");
        app.onBackPressed();
        idle();
        assertTrue(onDisk(HEBREW));
        restartProcess();
        assertEquals(text, MainActivity.store.notes.get(0).text);
    }

    @Test public void lockedNotesAreEncryptedAndNeedTheCode() throws Exception {
        add("my secret plan\nsteal the סוד", 0);
        launch();
        assertTrue(onDisk("secret plan"));
        tapNote(1);
        view(R.id.lock).performClick();
        idle();
        assertTrue(shown(R.id.pin));
        shot("pin");
        code("1234"); code("9999"); // mismatch
        code("1234"); code("1234");
        await(() -> !shown(R.id.pin));
        assertFalse(onDisk("secret plan"));
        assertFalse(onDisk("1234"));
        assertTrue((app.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0);

        editor().append(" more");
        app.onBackPressed();
        idle();
        assertFalse(MainActivity.vault.isOpen());
        assertNull(MainActivity.store.notes.get(0).text);
        this.<TextView>view(R.id.search).setText("secret");
        assertEquals(0, this.<ListView>view(R.id.list).getCount());
        this.<TextView>view(R.id.search).setText("");

        controller.pause().stop().destroy();
        restartProcess();
        launch();
        tapNote(1);
        code("0000");
        await(() -> !((TextView) ((android.view.ViewGroup) view(R.id.pin)).getChildAt(1)).getText().toString().isEmpty());
        assertTrue(shown(R.id.pin));
        assertFalse(shown(R.id.editor_screen));
        code("1234");
        await(() -> shown(R.id.editor_screen));
        assertEquals("my secret plan\nsteal the סוד more", editor().getText().toString());

        // Leaving the app locks it and wipes the text; coming back asks for the code.
        controller.pause().stop();
        assertFalse(MainActivity.vault.isOpen());
        assertEquals("", editor().getText().toString());
        controller.start().resume();
        idle();
        assertTrue(shown(R.id.pin));
        code("1234");
        await(() -> !shown(R.id.pin));
        assertEquals("my secret plan\nsteal the סוד more", editor().getText().toString());
    }

    @Test public void wrongCodesMakeYouWait() throws Exception {
        Vault v = MainActivity.vault;
        v.create("1234");
        for (int i = 0; i < 5; i++) assertNull(v.unlock("0000"));
        assertTrue(v.waitMillis() > 29_000);
        assertNull(v.unlock("1234"));
        assertTrue(new Vault(context, device).waitMillis() > 29_000);
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 31_000);
        assertNull(v.unlock("0000"));
        assertTrue(v.waitMillis() > 59_000);
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 61_000);
        assertNotNull(v.unlock("1234"));
        assertEquals(0, v.waitMillis());
        FakeDeviceKey otherPhone = new FakeDeviceKey();
        otherPhone.renew();
        assertThrows(AEADBadTagException.class, () -> new Vault(context, otherPhone).unlock("1234"));
    }

    @Test public void searchFindsAndShowsText() throws Exception {
        sample();
        launch();
        shot("list");
        this.<TextView>view(R.id.search).setText("BOARD");
        shot("search");
        ListView list = view(R.id.list);
        assertEquals(4, list.getCount()); // two headings, two notes
        tapNote(3);
        shot("found");
        assertTrue(view(R.id.scroll).getScrollY() > 0);
        app.onBackPressed();
        idle();
        assertEquals(View.GONE, view(R.id.editor_screen).getVisibility());
    }

    @Test @Config(qualifiers = "+night") public void dark() throws Exception {
        sample();
        launch();
        shot("list-dark");
        tapNote(1);
        shot("editor-dark");
    }

    String count() { return this.<TextView>view(R.id.find_count).getText().toString(); }

    void tapSheet(String label) {
        java.util.ArrayList<View> found = new java.util.ArrayList<>();
        org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView()
                .findViewsWithText(found, label, View.FIND_VIEWS_WITH_TEXT);
        found.get(0).performClick();
        idle();
    }

    @Test public void searchInsideANote() throws Exception {
        add("Plan\nan apple and חלב\nbanana", 0);
        launch();
        tapNote(1);
        view(R.id.find).performClick();
        idle();
        this.<TextView>view(R.id.find_text).setText("AN");
        assertEquals("1/5", count()); // Pl-an, an, an-d, b-an-an-a
        view(R.id.find_next).performClick();
        assertEquals("2/5", count());
        shot("find");
        view(R.id.find_previous).performClick();
        view(R.id.find_previous).performClick();
        assertEquals("5/5", count());
        this.<TextView>view(R.id.find_text).setText("חלב");
        assertEquals("1/1", count());
        editor().append(" חלב");
        assertEquals("1/2", count());
        this.<TextView>view(R.id.find_text).setText("zzz");
        assertEquals("0", count());
        app.onBackPressed();
        idle();
        assertFalse(shown(R.id.find_bar));
        assertTrue(shown(R.id.editor_screen));
        assertEquals("Plan\nan apple and חלב\nbanana חלב", editor().getText().toString());
    }

    @Test public void deletingALockedNoteNeedsTheCode() throws Exception {
        MainActivity.vault.open(MainActivity.vault.create("1234"));
        Note n = MainActivity.store.create();
        n.text = "secret";
        n.locked = true;
        MainActivity.store.save(n);
        n.text = null;
        MainActivity.vault.close();
        launch();
        ListView list = view(R.id.list);
        for (String attempt : new String[]{"", "0000", "1234"}) {
            list.getOnItemLongClickListener().onItemLongClick(list, null, 1, 1);
            idle();
            tapSheet("Delete note");
            tapSheet("Delete note");
            assertTrue(shown(R.id.pin));
            assertEquals(1, MainActivity.store.notes.size());
            code(attempt);
            if (attempt.equals("1234")) break;
            if (!attempt.isEmpty()) await(() -> ((TextView) ((android.view.ViewGroup) view(R.id.pin)).getChildAt(1)).getText().toString().startsWith("Wrong"));
            assertEquals(1, MainActivity.store.notes.size());
            app.onBackPressed();
            idle();
        }
        await(() -> MainActivity.store.notes.isEmpty());
        MainActivity.store.flush();
        assertEquals(0, dir.list().length);
        assertFalse(MainActivity.vault.isOpen());
    }

    @Test public void deleteAndEmptyNotes() throws Exception {
        add("one", 0);
        launch();
        view(R.id.compose).performClick(); idle();
        app.onBackPressed(); idle();
        assertEquals(1, MainActivity.store.notes.size());
        tapNote(1);
        editor().setText(" ");
        app.onBackPressed(); idle();
        MainActivity.store.flush();
        assertEquals(0, dir.list().length);
    }

    @Test public void themeSwitchKeepsNoteOpen() throws Exception {
        add("one\ntwo", 0);
        launch();
        tapNote(1);
        editor().append(" three");
        controller.recreate();
        app = controller.get();
        idle();
        assertTrue(shown(R.id.editor_screen));
        assertEquals("one\ntwo three", editor().getText().toString());
    }

    @Test public void headings() {
        LocalDate t = LocalDate.of(2026, 12, 29);
        assertEquals("Today", NotesAdapter.heading(t, t));
        assertEquals("Yesterday", NotesAdapter.heading(t.minusDays(1), t));
        assertEquals("Previous 7 days", NotesAdapter.heading(t.minusDays(7), t));
        assertEquals("Previous 30 days", NotesAdapter.heading(t.minusDays(8), t));
        assertEquals("October", NotesAdapter.heading(LocalDate.of(2026, 10, 3), t));
        assertEquals("2025", NotesAdapter.heading(LocalDate.of(2025, 10, 3), t));
    }

    void sample() throws Exception {
        add(HEBREW + "\n" + ENGLISH + "\n\nקניות:\n1. חלב\n2. peanut butter\n\nThis is an ordinary English paragraph that is long enough to wrap onto a second line.\nוזאת פסקה בעברית עם כמה words באנגלית בפנים, מספיק ארוכה כדי לרדת שורה.", 0);
        add("Groceries\nmilk, eggs, לחם שחור", 0);
        Note secret = add("x", 1);
        secret.sealed = new byte[]{1}; secret.locked = true; secret.text = null;
        add("רעיונות לטיול\nלטוס ל-Lisbon במרץ, 3 לילות", 3);
        StringBuilder s = new StringBuilder("Meeting");
        for (int i = 0; i < 80; i++) s.append("\nline ").append(i);
        add(s + "\nclean the board please", 20);
        add("iPhone שלי נשבר אתמול", 400);
    }
}
