package com.hotel.management.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.UserRecord;
import com.hotel.management.config.FirebaseAuthSettings;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Verifies Firebase JWTs and owns the server-only custom claim that binds a Firebase user to a
 * hotel user. Roles and booking ownership remain in Supabase and are never accepted from a JWT.
 */
@Service
public class FirebaseAuthenticationService {
    public static final String HOTEL_USER_ID_CLAIM = "hotel_user_id";
    private static final Object INITIALIZATION_LOCK = new Object();

    private final FirebaseAuthSettings settings;
    private final FirebaseAuth firebaseAuth;

    public FirebaseAuthenticationService(FirebaseAuthSettings settings) {
        this.settings = settings;
        this.firebaseAuth = settings.isEnabled() ? initialize() : null;
    }

    public boolean isEnabled() {
        return settings.isEnabled();
    }

    public FirebaseIdentity verifyIdToken(String idToken) throws FirebaseAuthException {
        requireEnabled();
        if (idToken == null || idToken.isBlank()) {
            throw new IllegalArgumentException("A Firebase ID token is required.");
        }
        FirebaseToken decoded = firebaseAuth.verifyIdToken(idToken.trim(), true);
        String email = normalizeEmail(decoded.getEmail());
        if (email == null) {
            throw new IllegalArgumentException("The Firebase account does not have an email address.");
        }
        return new FirebaseIdentity(decoded.getUid(), email, decoded.isEmailVerified(), decoded.getClaims());
    }

    public Integer hotelUserId(FirebaseIdentity identity) {
        Object rawId = identity.claims().get(HOTEL_USER_ID_CLAIM);
        if (rawId instanceof Number number) {
            int id = number.intValue();
            return id > 0 ? id : null;
        }
        if (rawId instanceof String text) {
            try {
                int id = Integer.parseInt(text);
                return id > 0 ? id : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public void bindHotelUser(String uid, int hotelUserId) throws FirebaseAuthException {
        requireEnabled();
        if (uid == null || uid.isBlank() || hotelUserId <= 0) {
            throw new IllegalArgumentException("Invalid Firebase account binding.");
        }

        UserRecord user = firebaseAuth.getUser(uid);
        Map<String, Object> currentClaims = user.getCustomClaims();
        Map<String, Object> claims = currentClaims == null ? new HashMap<>() : new HashMap<>(currentClaims);
        Integer existingId = claimAsPositiveInt(claims.get(HOTEL_USER_ID_CLAIM));
        if (existingId != null && existingId != hotelUserId) {
            throw new IllegalStateException("This Firebase account is already linked to another hotel account.");
        }
        claims.put(HOTEL_USER_ID_CLAIM, hotelUserId);
        firebaseAuth.setCustomUserClaims(uid, claims);
    }

    public String migrateLegacyUser(String email, String password, String username, int hotelUserId)
        throws FirebaseAuthException {
        requireEnabled();
        if (firebaseUserExists(email)) {
            throw new IllegalStateException("A Firebase account already exists for this email.");
        }

        UserRecord created = firebaseAuth.createUser(new UserRecord.CreateRequest()
            .setEmail(email)
            .setPassword(password)
            .setDisplayName(username)
            .setEmailVerified(true));
        try {
            bindHotelUser(created.getUid(), hotelUserId);
            return firebaseAuth.createCustomToken(created.getUid());
        } catch (FirebaseAuthException | RuntimeException error) {
            try {
                firebaseAuth.deleteUser(created.getUid());
            } catch (FirebaseAuthException ignored) {
                // The next support action can remove the unbound Firebase account if cleanup fails.
            }
            throw error;
        }
    }

    private FirebaseAuth initialize() {
        try {
            synchronized (INITIALIZATION_LOCK) {
                FirebaseApp app;
                try {
                    app = FirebaseApp.getInstance();
                } catch (IllegalStateException noDefaultApp) {
                    FirebaseOptions options = FirebaseOptions.builder()
                        .setCredentials(settings.loadAdminCredentials())
                        .setProjectId(settings.getProjectId())
                        .build();
                    app = FirebaseApp.initializeApp(options);
                }
                return FirebaseAuth.getInstance(app);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Unable to load the Firebase Admin credential.", error);
        }
    }

    private boolean firebaseUserExists(String email) throws FirebaseAuthException {
        try {
            firebaseAuth.getUserByEmail(email);
            return true;
        } catch (FirebaseAuthException error) {
            if (error.getAuthErrorCode() == AuthErrorCode.USER_NOT_FOUND) {
                return false;
            }
            throw error;
        }
    }

    private void requireEnabled() {
        if (!isEnabled()) {
            throw new IllegalStateException("Firebase authentication is not enabled.");
        }
    }

    private static Integer claimAsPositiveInt(Object value) {
        if (value instanceof Number number) {
            int id = number.intValue();
            return id > 0 ? id : null;
        }
        if (value instanceof String text) {
            try {
                int id = Integer.parseInt(text);
                return id > 0 ? id : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public record FirebaseIdentity(String uid, String email, boolean emailVerified, Map<String, Object> claims) {
    }
}
