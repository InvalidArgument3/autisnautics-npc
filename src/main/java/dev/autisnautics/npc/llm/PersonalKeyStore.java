package dev.autisnautics.npc.llm;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * At-rest encrypted store for client-side personal provider API keys.
 *
 * <p>Uses AES-256-GCM with a locally generated device key stored beside the client config
 * ({@code autisnautics_npc-client.key}, best-effort owner-only permissions).
 * This is at-rest obfuscation/encryption to keep plaintext keys out of TOML and casual file reads;
 * it is NOT a hardware vault or OS keychain. Keys are never logged and never sent to any server.
 */
public final class PersonalKeyStore {
    public static final String KEY_FILE = "autisnautics_npc-client.key";
    public static final String SECRETS_FILE = "autisnautics_npc-client.secrets.json";

    private static final int KEY_BITS = 256;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();

    private PersonalKeyStore() {}

    public static String get(Path configDir, String profileName) {
        try {
            Map<String, String> map = readMap(configDir.resolve(SECRETS_FILE));
            String encoded = map.get(profileName);
            if (encoded == null || encoded.isBlank()) return "";
            SecretKey key = loadKey(configDir.resolve(KEY_FILE), false);
            if (key == null) return "";
            return decrypt(key, encoded);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            LoggerFactory.getLogger(PersonalKeyStore.class)
                .warn("[autisnautics_npc] could not read stored key for profile {}", profileName);
            return "";
        }
    }

    public static void put(Path configDir, String profileName, String secret) throws IOException {
        Path secretsFile = configDir.resolve(SECRETS_FILE);
        Map<String, String> map = readMap(secretsFile);
        if (secret == null || secret.isBlank()) {
            if (map.remove(profileName) != null) writeMap(secretsFile, map);
            return;
        }
        try {
            SecretKey key = loadKey(configDir.resolve(KEY_FILE), true);
            map.put(profileName, encrypt(key, secret));
            writeMap(secretsFile, map);
        } catch (GeneralSecurityException e) {
            throw new IOException("failed to encrypt API key", e);
        }
    }

    public static void remove(Path configDir, String profileName) throws IOException {
        Path secretsFile = configDir.resolve(SECRETS_FILE);
        Map<String, String> map = readMap(secretsFile);
        if (map.remove(profileName) != null) writeMap(secretsFile, map);
    }

    public static void rename(Path configDir, String oldName, String newName) throws IOException {
        if (oldName.equals(newName)) return;
        Path secretsFile = configDir.resolve(SECRETS_FILE);
        Map<String, String> map = readMap(secretsFile);
        String val = map.remove(oldName);
        if (val != null) {
            map.put(newName, val);
            writeMap(secretsFile, map);
        }
    }

    public static void copy(Path configDir, String fromName, String toName) throws IOException {
        Path secretsFile = configDir.resolve(SECRETS_FILE);
        Map<String, String> map = readMap(secretsFile);
        String val = map.get(fromName);
        if (val != null) {
            map.put(toName, val);
            writeMap(secretsFile, map);
        }
    }

    static String encrypt(SecretKey key, String plaintext) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return Base64.getEncoder().encodeToString(out);
    }

    static String decrypt(SecretKey key, String encoded) throws GeneralSecurityException {
        byte[] raw = Base64.getDecoder().decode(encoded);
        if (raw.length <= IV_BYTES) throw new GeneralSecurityException("truncated ciphertext");
        byte[] iv = new byte[IV_BYTES];
        byte[] ct = new byte[raw.length - IV_BYTES];
        System.arraycopy(raw, 0, iv, 0, IV_BYTES);
        System.arraycopy(raw, IV_BYTES, ct, 0, ct.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }

    private static SecretKey loadKey(Path keyFile, boolean create) throws IOException, GeneralSecurityException {
        try {
            byte[] decoded = Base64.getDecoder().decode(Files.readString(keyFile).strip());
            if (decoded.length != KEY_BITS / 8) throw new GeneralSecurityException("invalid key length");
            return new SecretKeySpec(decoded, "AES");
        } catch (NoSuchFileException e) {
            if (!create) return null;
            KeyGenerator gen = KeyGenerator.getInstance("AES");
            gen.init(KEY_BITS, RANDOM);
            SecretKey key = gen.generateKey();
            Files.createDirectories(keyFile.getParent());
            Files.writeString(keyFile, Base64.getEncoder().encodeToString(key.getEncoded()));
            restrictOwnerOnly(keyFile);
            return key;
        }
    }

    private static Map<String, String> readMap(Path file) {
        try {
            String text = Files.readString(file);
            Map<String, String> parsed = GSON.fromJson(text, new TypeToken<LinkedHashMap<String, String>>() {}.getType());
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (NoSuchFileException e) {
            return new LinkedHashMap<>();
        } catch (IOException | RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }

    private static void writeMap(Path file, Map<String, String> map) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(map));
        restrictOwnerOnly(file);
    }

    private static void restrictOwnerOnly(Path file) {
        try {
            Files.setPosixFilePermissions(file, EnumSet.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystem (e.g. Windows): best-effort only.
        }
    }
}
