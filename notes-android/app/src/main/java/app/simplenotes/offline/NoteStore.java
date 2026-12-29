package app.simplenotes.offline;

import android.util.AtomicFile;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** All notes, one private file each. Files are written in the background, in order. */
final class NoteStore {
    private static final int FORMAT = 1;

    final List<Note> notes = new ArrayList<>();
    private final File dir;
    private final Vault vault;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    /** Set when a write failed, for the screen to report. */
    volatile boolean writeFailed;

    NoteStore(File dir, Vault vault) {
        this.dir = dir;
        this.vault = vault;
        dir.mkdirs();
        String[] names = dir.list();
        if (names == null) return;
        java.util.Set<String> ids = new java.util.HashSet<>();
        // AtomicFile may leave "<name>.new" or "<name>.bak" behind after a crash and recovers by itself.
        for (String name : names) ids.add(name.replaceAll("\\.(new|bak)$", ""));
        for (String id : ids) {
            try {
                notes.add(read(id));
            } catch (IOException e) {
                Log.w("Notes", "Skipping unreadable note " + id, e);
            }
        }
    }

    private Note read(String id) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(new AtomicFile(new File(dir, id)).readFully()));
        if (in.readInt() != FORMAT) throw new IOException("Unknown format");
        Note note = new Note(id, in.readLong());
        note.modified = in.readLong();
        note.locked = in.readBoolean();
        byte[] content = new byte[in.readInt()];
        in.readFully(content);
        if (note.locked) note.sealed = content;
        else note.text = new String(content, StandardCharsets.UTF_8);
        return note;
    }

    /** A new note; it joins the list once it is saved. */
    Note create() {
        return new Note(UUID.randomUUID().toString(), System.currentTimeMillis());
    }

    /** Saves the note's text. For a locked note the vault must be open. */
    void save(Note note) throws GeneralSecurityException {
        byte[] content;
        if (note.locked) content = note.sealed = vault.encrypt(note);
        else {
            note.sealed = null;
            content = note.text.getBytes(StandardCharsets.UTF_8);
        }
        if (!notes.contains(note)) notes.add(note);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(content.length + 32);
        DataOutputStream out = new DataOutputStream(bytes);
        try {
            out.writeInt(FORMAT);
            out.writeLong(note.created);
            out.writeLong(note.modified);
            out.writeBoolean(note.locked);
            out.writeInt(content.length);
            out.write(content);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        File target = new File(dir, note.id);
        writer.execute(() -> {
            try {
                Vault.write(new AtomicFile(target), bytes.toByteArray());
            } catch (IOException e) {
                Log.e("Notes", "Saving failed", e);
                writeFailed = true;
            }
        });
    }

    void delete(Note note) {
        notes.remove(note);
        writer.execute(() -> new AtomicFile(new File(dir, note.id)).delete());
    }

    boolean hasLocked() {
        for (Note n : notes) if (n.locked) return true;
        return false;
    }

    /** Waits until everything is on disk. */
    void flush() {
        try {
            writer.submit(() -> { }).get();
        } catch (Exception e) {
            Log.e("Notes", "Flush failed", e);
        }
    }
}
