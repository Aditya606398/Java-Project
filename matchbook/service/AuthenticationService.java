package matchbook.service;

import matchbook.db.DatabaseManager;
import matchbook.exceptions.AuthenticationException;
import matchbook.model.User;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;

/** Handles registration, login and recovery using salted PBKDF2 password hashes. */
public class AuthenticationService {
    private static final int SALT_LENGTH_BYTES = 16;
    private static final int PBKDF2_ITERATIONS = 120_000;
    private static final int HASH_BITS = 256;
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final DatabaseManager database;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthenticationService(DatabaseManager database) {
        this.database = database;
    }

    public void register(String username, String email, String password,
                         String recoveryAnswer) throws Exception {
        if (username == null || username.trim().length() < 3 || username.trim().length() > 100) {
            throw new AuthenticationException("Username must contain 3–100 characters.");
        }
        if (email == null || email.length() > 255 || !EMAIL_PATTERN.matcher(email.trim()).matches()) {
            throw new AuthenticationException("Enter a valid email address.");
        }
        if (password == null || password.length() < 8) {
            throw new AuthenticationException("Password must have at least 8 characters.");
        }
        if (recoveryAnswer == null || recoveryAnswer.trim().length() < 2) {
            throw new AuthenticationException("Recovery answer must have at least 2 characters.");
        }

        byte[] passwordSalt = makeSalt();
        byte[] recoverySalt = makeSalt();
        database.createUser(username.trim(), email.trim(),
                hash(password.toCharArray(), passwordSalt), encode(passwordSalt),
                hash(recoveryAnswer.trim().toLowerCase().toCharArray(), recoverySalt),
                encode(recoverySalt));
    }

    public User login(String username, String password) throws Exception {
        if (username == null || password == null) {
            throw new AuthenticationException("Enter both username and password.");
        }
        String saltText = database.getPasswordSalt(username.trim());
        if (saltText == null) {
            throw new AuthenticationException("Invalid username or password.");
        }

        String passwordHash = hash(password.toCharArray(), Base64.getDecoder().decode(saltText));
        User user = database.authenticate(username.trim(), passwordHash);
        if (user == null) {
            throw new AuthenticationException("Invalid username or password.");
        }
        return user;
    }

    public void resetPassword(String username, String email, String recoveryAnswer,
                              String newPassword) throws Exception {
        if (newPassword == null || newPassword.length() < 8) {
            throw new AuthenticationException("New password must have at least 8 characters.");
        }
        if (username == null || email == null || recoveryAnswer == null) {
            throw new AuthenticationException("Enter all recovery details.");
        }

        String[] values = database.getRecoveryDetails(username.trim());
        if (values == null || !values[0].equalsIgnoreCase(email.trim())) {
            throw new AuthenticationException("Recovery details did not match.");
        }

        byte[] recoverySalt = Base64.getDecoder().decode(values[2]);
        String recoveryHash = hash(
                recoveryAnswer.trim().toLowerCase().toCharArray(), recoverySalt);
        byte[] newSalt = makeSalt();
        String newHash = hash(newPassword.toCharArray(), newSalt);

        boolean updated = database.resetPassword(username.trim(), email.trim(), recoveryHash,
                newHash, encode(newSalt));
        if (!updated) {
            throw new AuthenticationException("Recovery details did not match.");
        }
    }

    private byte[] makeSalt() {
        byte[] salt = new byte[SALT_LENGTH_BYTES];
        secureRandom.nextBytes(salt);
        return salt;
    }

    private String encode(byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }

    private String hash(char[] value, byte[] salt) throws Exception {
        PBEKeySpec specification = new PBEKeySpec(value, salt, PBKDF2_ITERATIONS, HASH_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return Base64.getEncoder().encodeToString(factory.generateSecret(specification).getEncoded());
        } finally {
            specification.clearPassword();
            Arrays.fill(value, '\0');
        }
    }
}
