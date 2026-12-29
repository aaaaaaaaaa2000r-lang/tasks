package app.simplenotes.offline;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encryption of locked notes (AES-256-GCM).
 *
 * Notes are encrypted with a random key. That key is stored encrypted twice: with a key derived
 * from the 4-digit code, and around that with a key that can't leave the phone's keystore chip.
 * The code itself is stored nowhere. Four digits alone could be guessed by a computer in no time;
 * the keystore layer means copied files are useless away from this phone, and on the phone the
 * app makes you wait after wrong guesses.
 */
final class Vault {
    /** Encrypts with a key that is bound to this phone. */
    interface DeviceKey {
        void renew() throws GeneralSecurityException, IOException;
        Cipher encryptor() throws GeneralSecurityException, IOException;
        Cipher decryptor(byte[] iv) throws GeneralSecurityException, IOException;
    }

    static final int FREE_TRIES = 5;
    private static final int ITERATIONS = 120_000, SALT = 16, IV = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Context context;
    private final AtomicFile file;
    private final DeviceKey device;
    private final SharedPreferences tries;
    private SecretKey key;

    Vault(Context context, DeviceKey device) {
        this.context = context;
        this.device = device;
        file = new AtomicFile(new File(context.getFilesDir(), "vault"));
        tries = context.getSharedPreferences("tries", Context.MODE_PRIVATE);
    }

    boolean exists() {
        return file.getBaseFile().exists();
    }

    boolean isOpen() {
        return key != null;
    }

    void open(SecretKey key) {
        this.key = key;
    }

    void close() {
        key = null;
    }

    /** Sets a new code. Anything locked with an earlier code becomes unreadable. Slow. */
    SecretKey create(String code) throws GeneralSecurityException, IOException {
        byte[] secret = random(32), salt = random(SALT);
        byte[] inner = seal(fromCode(code, salt, ITERATIONS), secret, "vault");
        device.renew();
        Cipher outer = device.encryptor();
        byte[] wrapped = outer.doFinal(inner), iv = outer.getIV();
        ByteBuffer out = ByteBuffer.allocate(4 + SALT + 1 + iv.length + wrapped.length);
        out.putInt(ITERATIONS).put(salt).put((byte) iv.length).put(iv).put(wrapped);
        write(file, out.array());
        resetTries();
        return new SecretKeySpec(secret, "AES");
    }

    /** Returns the notes key, or null if the code is wrong or it's too early to try again. Slow. */
    SecretKey unlock(String code) throws GeneralSecurityException, IOException {
        if (waitMillis() > 0) return null;
        // Counted before checking, so that killing the app mid-check doesn't give a free guess.
        int failed = tries.getInt("failed", 0) + 1;
        tries.edit().putInt("failed", failed).putInt("boot", bootCount())
                .putLong("at", SystemClock.elapsedRealtime()).commit();

        ByteBuffer in = ByteBuffer.wrap(file.readFully());
        int iterations = in.getInt();
        byte[] salt = new byte[SALT];
        in.get(salt);
        byte[] iv = new byte[in.get()];
        in.get(iv);
        byte[] wrapped = new byte[in.remaining()];
        in.get(wrapped);
        byte[] inner = device.decryptor(iv).doFinal(wrapped);
        try {
            byte[] secret = unseal(fromCode(code, salt, iterations), inner, "vault");
            resetTries();
            return new SecretKeySpec(secret, "AES");
        } catch (AEADBadTagException wrongCode) {
            return null;
        }
    }

    /**
     * How long until another code may be tried: 30 seconds after 5 wrong ones, then doubling up to
     * an hour. Measured by time since boot, so changing the clock doesn't help, and a restart
     * starts the wait over.
     */
    long waitMillis() {
        int failed = tries.getInt("failed", 0);
        if (failed < FREE_TRIES) return 0;
        long wait = Math.min(30_000L << Math.min(failed - FREE_TRIES, 10), 3_600_000L);
        long now = SystemClock.elapsedRealtime();
        if (tries.getInt("boot", 0) != bootCount()) {
            tries.edit().putInt("boot", bootCount()).putLong("at", now).commit();
        }
        return Math.max(0, tries.getLong("at", 0) + wait - now);
    }

    private void resetTries() {
        tries.edit().clear().commit();
    }

    private int bootCount() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    byte[] encrypt(Note note) throws GeneralSecurityException {
        return seal(key, note.text.getBytes(StandardCharsets.UTF_8), note.id);
    }

    String decrypt(Note note) throws GeneralSecurityException {
        return new String(unseal(key, note.sealed, note.id), StandardCharsets.UTF_8);
    }

    private static SecretKey fromCode(String code, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), salt, iterations, 256);
        return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
    }

    private static byte[] seal(SecretKey key, byte[] plain, String purpose) throws GeneralSecurityException {
        byte[] iv = random(IV);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        c.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
        byte[] sealed = c.doFinal(plain);
        return ByteBuffer.allocate(IV + sealed.length).put(iv).put(sealed).array();
    }

    private static byte[] unseal(SecretKey key, byte[] data, String purpose) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, IV));
        c.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(data, IV, data.length - IV);
    }

    private static byte[] random(int size) {
        byte[] b = new byte[size];
        RANDOM.nextBytes(b);
        return b;
    }

    static void write(AtomicFile file, byte[] data) throws IOException {
        FileOutputStream out = file.startWrite();
        try {
            out.write(data);
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
    }

    /** The real {@link DeviceKey}. Independent of the phone's own passcode. */
    static final class AndroidDeviceKey implements DeviceKey {
        private static final String STORE = "AndroidKeyStore", ALIAS = "notes";

        @Override
        public void renew() throws GeneralSecurityException {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            g.generateKey();
        }

        private SecretKey key() throws GeneralSecurityException, IOException {
            KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) throw new GeneralSecurityException("Device key is missing");
            return key;
        }

        @Override
        public Cipher encryptor() throws GeneralSecurityException, IOException {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            return c;
        }

        @Override
        public Cipher decryptor(byte[] iv) throws GeneralSecurityException, IOException {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return c;
        }
    }
}
