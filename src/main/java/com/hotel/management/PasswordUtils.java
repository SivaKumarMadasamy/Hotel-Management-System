package com.hotel.management;

import org.mindrot.jbcrypt.BCrypt;
import org.bouncycastle.crypto.generators.SCrypt;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

public class PasswordUtils {
    public static String hashPassword(String password) {
        return BCrypt.hashpw(password, BCrypt.gensalt());
    }

    public static boolean checkPassword(String storedPassword, String password) {
        if (storedPassword == null || password == null) return false;

        if (isBcryptHash(storedPassword)) {
            String compatibleHash = storedPassword.startsWith("$2b$") || storedPassword.startsWith("$2y$")
                ? "$2a$" + storedPassword.substring(4)
                : storedPassword;
            try {
                return BCrypt.checkpw(password, compatibleHash);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        if (storedPassword.startsWith("pbkdf2:")) return checkWerkzeugPbkdf2(storedPassword, password);
        if (storedPassword.startsWith("scrypt:")) return checkWerkzeugScrypt(storedPassword, password);

        // Legacy plaintext rows are accepted once so a successful login can upgrade them to BCrypt.
        return MessageDigest.isEqual(
            storedPassword.getBytes(StandardCharsets.UTF_8),
            password.getBytes(StandardCharsets.UTF_8)
        );
    }

    public static boolean needsRehash(String storedPassword) {
        return !isBcryptHash(storedPassword);
    }

    private static boolean isBcryptHash(String storedPassword) {
        return storedPassword != null && (storedPassword.startsWith("$2a$")
            || storedPassword.startsWith("$2b$") || storedPassword.startsWith("$2y$"));
    }

    private static boolean checkWerkzeugPbkdf2(String storedPassword, String password) {
        try {
            String[] parts = storedPassword.split("\\$", -1);
            if (parts.length != 3) return false;
            String[] parameters = parts[0].split(":", -1);
            if (parameters.length != 3 || !"pbkdf2".equals(parameters[0])) return false;

            String algorithm = switch (parameters[1].toLowerCase()) {
                case "sha256" -> "PBKDF2WithHmacSHA256";
                case "sha512" -> "PBKDF2WithHmacSHA512";
                default -> null;
            };
            if (algorithm == null) return false;

            int iterations = Integer.parseInt(parameters[2]);
            byte[] expected = HexFormat.of().parseHex(parts[2]);
            if (iterations < 1 || iterations > 2_000_000 || expected.length == 0 || expected.length > 64) return false;

            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), parts[1].getBytes(StandardCharsets.UTF_8),
                iterations, expected.length * 8);
            try {
                byte[] actual = SecretKeyFactory.getInstance(algorithm).generateSecret(spec).getEncoded();
                return MessageDigest.isEqual(expected, actual);
            } finally {
                spec.clearPassword();
            }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean checkWerkzeugScrypt(String storedPassword, String password) {
        try {
            String[] parts = storedPassword.split("\\$", -1);
            if (parts.length != 3) return false;
            String[] parameters = parts[0].split(":", -1);
            if (parameters.length != 4 || !"scrypt".equals(parameters[0])) return false;

            int n = Integer.parseInt(parameters[1]);
            int r = Integer.parseInt(parameters[2]);
            int p = Integer.parseInt(parameters[3]);
            byte[] expected = HexFormat.of().parseHex(parts[2]);
            if (n < 2 || n > 131072 || (n & (n - 1)) != 0 || r < 1 || r > 32
                || p < 1 || p > 8 || expected.length == 0 || expected.length > 64) return false;
            long memoryBytes = 128L * n * r;
            if (memoryBytes > 128L * 1024 * 1024) {
                return false;
            }

            byte[] actual = SCrypt.generate(password.getBytes(StandardCharsets.UTF_8),
                parts[1].getBytes(StandardCharsets.UTF_8), n, r, p, expected.length);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
