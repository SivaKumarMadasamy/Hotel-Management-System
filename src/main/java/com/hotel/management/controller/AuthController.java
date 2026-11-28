package com.hotel.management.controller;

import com.google.firebase.auth.FirebaseAuthException;
import com.hotel.management.PasswordUtils;
import com.hotel.management.service.FirebaseAuthenticationService;
import com.hotel.management.service.FirebaseAuthenticationService.FirebaseIdentity;
import com.hotel.management.service.SupabaseService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Controller
public class AuthController {
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final SupabaseService supabase;
    private final FirebaseAuthenticationService firebaseAuthentication;
    private final AuthAttemptRateLimiter authAttemptRateLimiter;

    public AuthController(SupabaseService supabase, FirebaseAuthenticationService firebaseAuthentication,
                          AuthAttemptRateLimiter authAttemptRateLimiter) {
        this.supabase = supabase;
        this.firebaseAuthentication = firebaseAuthentication;
        this.authAttemptRateLimiter = authAttemptRateLimiter;
    }

    @GetMapping("/login")
    public String loginPage(HttpSession session) {
        if (session.getAttribute("user_id") != null) {
            return "redirect:" + ("admin".equals(session.getAttribute("role")) ? "/dashboard" : "/bookings");
        }
        return "login";
    }

    /** Legacy login remains available only until FIREBASE_AUTH_ENABLED is switched on. */
    @PostMapping("/login")
    public String login(@RequestParam String email, @RequestParam String password,
                        HttpServletRequest request, RedirectAttributes redirect) {
        if (firebaseAuthentication.isEnabled()) {
            redirect.addFlashAttribute("danger", "Use the Firebase sign-in form to access your account.");
            return "redirect:/login";
        }
        try {
            String identifier = email == null ? "" : email.trim();
            String normalizedEmail = identifier.toLowerCase(Locale.ROOT);
            if ("sivakumar".equals(normalizedEmail) && "984231".equals(password)) {
                redirect.addFlashAttribute("danger", "The old default administrator sign-in is disabled. Set up a new administrator account.");
                return "redirect:/login";
            }

            Map<String, Object> user = findUserByIdentifier(identifier);
            String storedPassword = passwordFrom(user);
            if (user != null && storedPassword != null && PasswordUtils.checkPassword(storedPassword, password)) {
                if (PasswordUtils.needsRehash(storedPassword) && user.get("id") != null
                    && password.getBytes(StandardCharsets.UTF_8).length <= 72) {
                    try {
                        supabase.update("users", "id", user.get("id"),
                            Map.of("password", PasswordUtils.hashPassword(password)));
                    } catch (Exception migrationError) {
                        log.warn("Could not upgrade a legacy password hash for user id {}", user.get("id"), migrationError);
                    }
                }
                establishSession(request, user, null);
                redirect.addFlashAttribute("success", "Login successful!");
                return "redirect:" + destinationFor(user);
            }
            redirect.addFlashAttribute("danger", "Invalid email or password!");
        } catch (Exception error) {
            log.error("Legacy sign-in failed", error);
            redirect.addFlashAttribute("danger", "Unable to sign in right now. Please try again.");
        }
        return "redirect:/login";
    }

    @GetMapping("/register")
    public String registerPage(HttpSession session) {
        if (session.getAttribute("user_id") != null) {
            return "redirect:" + ("admin".equals(session.getAttribute("role")) ? "/dashboard" : "/bookings");
        }
        return "register";
    }

    /** Legacy registration remains available only until FIREBASE_AUTH_ENABLED is switched on. */
    @PostMapping("/register")
    public String register(@RequestParam String username, @RequestParam String email,
                           @RequestParam String password, RedirectAttributes redirect) {
        if (firebaseAuthentication.isEnabled()) {
            redirect.addFlashAttribute("danger", "Use the Firebase registration form to create your account.");
            return "redirect:/register";
        }
        try {
            username = normalizeUsername(username);
            email = normalizeEmail(email);
            String validationError = registrationValidation(username, email, password);
            if (validationError != null) {
                redirect.addFlashAttribute("danger", validationError);
                return "redirect:/register";
            }

            if (findUserByEmail(email) != null) {
                redirect.addFlashAttribute("danger", "Email already exists!");
                return "redirect:/register";
            }
            if (findUserByUsername(username) != null) {
                redirect.addFlashAttribute("danger", "Username already exists!");
                return "redirect:/register";
            }

            Map<String, Object> newUser = new HashMap<>();
            newUser.put("username", username);
            newUser.put("email", email);
            newUser.put("password", PasswordUtils.hashPassword(password));
            newUser.put("role", "customer");
            supabase.insert("users", newUser);

            redirect.addFlashAttribute("success", "Registration successful! Please log in.");
            return "redirect:/login";
        } catch (Exception error) {
            log.error("Legacy registration failed", error);
            redirect.addFlashAttribute("danger", "Unable to complete registration right now. Please try again.");
            return "redirect:/register";
        }
    }

    /**
     * Accepts an ID token produced by the Firebase Web SDK. The Firebase Admin SDK verifies the
     * signature, issuer, expiry and revocation status before this application creates a session.
     */
    @PostMapping(value = "/auth/firebase/session", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> createFirebaseSession(@RequestParam String idToken,
                                                                      HttpServletRequest request) {
        if (!firebaseAuthentication.isEnabled()) {
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "firebase_disabled",
                "Firebase sign-in has not been configured yet.");
        }
        try {
            FirebaseIdentity identity = firebaseAuthentication.verifyIdToken(idToken);
            if (!identity.emailVerified()) {
                return firebaseResponse(HttpStatus.FORBIDDEN, "email_verification_required",
                    "Verify your email address, then sign in again.");
            }

            Integer hotelUserId = firebaseAuthentication.hotelUserId(identity);
            if (hotelUserId == null) {
                if (findUserByEmail(identity.email()) == null) {
                    return firebaseResponse(HttpStatus.OK, "registration_required",
                        "Complete your hotel profile to finish signing in.");
                }
                return firebaseResponse(HttpStatus.FORBIDDEN, "account_link_required",
                    "This Firebase account is not linked to a hotel account.");
            }

            Map<String, Object> user = findUserById(hotelUserId);
            if (user == null || !identity.email().equals(normalizeEmail(stringValue(user.get("email"))))) {
                return firebaseResponse(HttpStatus.FORBIDDEN, "account_link_required",
                    "This Firebase account is not linked to a hotel account.");
            }

            establishSession(request, user, identity.uid());
            Map<String, Object> response = new HashMap<>();
            response.put("status", "authenticated");
            response.put("redirect", destinationFor(user));
            return ResponseEntity.ok(response);
        } catch (FirebaseAuthException | IllegalArgumentException error) {
            log.info("Rejected Firebase sign-in: {}", error.getClass().getSimpleName());
            return firebaseResponse(HttpStatus.UNAUTHORIZED, "invalid_token",
                "Your Firebase sign-in could not be verified. Please sign in again.");
        } catch (Exception error) {
            log.error("Firebase session creation failed", error);
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "sign_in_unavailable",
                "Unable to sign in right now. Please try again.");
        }
    }

    @PostMapping(value = "/auth/firebase/check-username", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> checkFirebaseUsername(@RequestParam String username,
                                                                     @RequestParam String email) {
        if (!firebaseAuthentication.isEnabled()) {
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "firebase_disabled",
                "Firebase registration has not been configured yet.");
        }
        try {
            String normalizedUsername = normalizeUsername(username);
            String normalizedEmail = normalizeEmail(email);
            String validationError = registrationValidation(normalizedUsername, normalizedEmail, null);
            if (validationError != null) {
                return firebaseResponse(HttpStatus.BAD_REQUEST, "invalid_registration", validationError);
            }
            if (findUserByUsername(normalizedUsername) != null) {
                return firebaseResponse(HttpStatus.CONFLICT, "username_unavailable",
                    "That username is already in use. Please choose another username.");
            }
            if (findUserByEmail(normalizedEmail) != null) {
                return firebaseResponse(HttpStatus.CONFLICT, "migration_required",
                    "This email already has a hotel account. Sign in on the Login page to access it.");
            }
            return firebaseResponse(HttpStatus.OK, "available", "Username and email are available.");
        } catch (Exception error) {
            log.error("Username availability check failed", error);
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "check_unavailable",
                "Unable to verify account details right now. Please try again.");
        }
    }

    /**
     * Creates a hotel customer profile only after the Firebase email is verified, then binds the
     * Supabase user ID into a Firebase Admin-only custom claim. It never links an existing profile
     * by email alone, which prevents an unrelated Firebase account from taking over bookings.
     */
    @PostMapping(value = "/auth/firebase/register", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> registerWithFirebase(@RequestParam String idToken,
                                                                      @RequestParam String username) {
        if (!firebaseAuthentication.isEnabled()) {
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "firebase_disabled",
                "Firebase registration has not been configured yet.");
        }
        try {
            FirebaseIdentity identity = firebaseAuthentication.verifyIdToken(idToken);
            if (!identity.emailVerified()) {
                return firebaseResponse(HttpStatus.FORBIDDEN, "email_verification_required",
                    "Verify your email address before creating a hotel account.");
            }
            String normalizedUsername = normalizeUsername(username);
            String validationError = registrationValidation(normalizedUsername, identity.email(), null);
            if (validationError != null) {
                return firebaseResponse(HttpStatus.BAD_REQUEST, "invalid_registration", validationError);
            }

            Map<String, Object> userWithEmail = findUserByEmail(identity.email());
            if (userWithEmail != null) {
                Integer existingId = userId(userWithEmail);
                Integer claimedId = firebaseAuthentication.hotelUserId(identity);
                if (existingId != null && existingId.equals(claimedId)) {
                    return registrationState(identity);
                }
                return firebaseResponse(HttpStatus.CONFLICT, "migration_required",
                    "This email already has a hotel account. Sign in using that account to migrate it to Firebase.");
            }
            if (findUserByUsername(normalizedUsername) != null) {
                return firebaseResponse(HttpStatus.CONFLICT, "username_unavailable",
                    "That username is already in use.");
            }

            Map<String, Object> newUser = new HashMap<>();
            newUser.put("username", normalizedUsername);
            newUser.put("email", identity.email());
            // Supabase keeps the existing password column for compatibility. Firebase owns this
            // account's real password, so this random BCrypt value is never used for sign-in.
            newUser.put("password", PasswordUtils.hashPassword(UUID.randomUUID() + UUID.randomUUID().toString()));
            newUser.put("role", "customer");
            supabase.insert("users", newUser);

            Map<String, Object> createdUser = findUserByEmail(identity.email());
            Integer createdUserId = userId(createdUser);
            if (createdUser == null || createdUserId == null) {
                throw new IllegalStateException("The new hotel user could not be read after creation.");
            }
            try {
                firebaseAuthentication.bindHotelUser(identity.uid(), createdUserId);
            } catch (Exception bindingError) {
                try {
                    supabase.delete("users", "id", createdUserId);
                } catch (Exception cleanupError) {
                    log.error("Could not remove an unbound hotel user after Firebase binding failed", cleanupError);
                }
                throw bindingError;
            }
            return registrationState(identity);
        } catch (FirebaseAuthException | IllegalArgumentException error) {
            log.info("Rejected Firebase registration: {}", error.getClass().getSimpleName());
            return firebaseResponse(HttpStatus.UNAUTHORIZED, "invalid_token",
                "Your Firebase registration could not be verified. Please try again.");
        } catch (Exception error) {
            log.error("Firebase registration failed", error);
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "registration_unavailable",
                "Unable to create your account right now. Please try again.");
        }
    }

    /**
     * Migrates a pre-Firebase hotel account only after its existing password has been verified.
     * This endpoint never binds a pre-existing Firebase account by email because that would make
     * email-only account takeover possible.
     */
    @PostMapping(value = "/auth/firebase/migrate", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> migrateLegacyAccount(@RequestParam String email,
                                                                      @RequestParam String password,
                                                                      HttpServletRequest request) {
        if (!firebaseAuthentication.isEnabled()) {
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "firebase_disabled",
                "Firebase sign-in has not been configured yet.");
        }
        try {
            String normalizedEmail = normalizeEmail(email);
            if (!isValidEmail(normalizedEmail)) {
                return firebaseResponse(HttpStatus.BAD_REQUEST, "invalid_credentials",
                    "Enter the email address used for your hotel account.");
            }

            String attemptKey = migrationAttemptKey(request, normalizedEmail);
            if (!authAttemptRateLimiter.isAllowed(attemptKey)) {
                return firebaseResponse(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
                    "Too many sign-in attempts. Please wait 15 minutes and try again.");
            }

            Map<String, Object> user = findUserByEmail(normalizedEmail);
            String storedPassword = passwordFrom(user);
            if (user == null || storedPassword == null || !PasswordUtils.checkPassword(storedPassword, password)
                || isRetiredDefaultAccount(user, password)) {
                authAttemptRateLimiter.recordFailure(attemptKey);
                return firebaseResponse(HttpStatus.UNAUTHORIZED, "invalid_credentials",
                    "Invalid email or password.");
            }

            Integer id = userId(user);
            if (id == null) {
                throw new IllegalStateException("The hotel account is missing its identifier.");
            }
            String customToken = firebaseAuthentication.migrateLegacyUser(
                normalizedEmail, password, stringValue(user.get("username")), id);
            authAttemptRateLimiter.recordSuccess(attemptKey);
            Map<String, Object> response = new HashMap<>();
            response.put("status", "migration_complete");
            response.put("customToken", customToken);
            return ResponseEntity.ok(response);
        } catch (FirebaseAuthException | IllegalArgumentException error) {
            log.info("Firebase migration failed: {}", error.getClass().getSimpleName());
            return firebaseResponse(HttpStatus.UNAUTHORIZED, "migration_failed",
                "Unable to migrate this account. Check your email and password, then try again.");
        } catch (IllegalStateException error) {
            log.info("Firebase migration was not completed: {}", error.getMessage());
            return firebaseResponse(HttpStatus.UNAUTHORIZED, "invalid_credentials",
                "Invalid email or password. Use Forgot password if you need to reset it.");
        } catch (Exception error) {
            log.error("Firebase migration failed", error);
            return firebaseResponse(HttpStatus.SERVICE_UNAVAILABLE, "migration_unavailable",
                "Unable to migrate this account right now. Please try again.");
        }
    }

    @PostMapping("/logout")
    public String logout(HttpSession session, RedirectAttributes redirect) {
        session.invalidate();
        redirect.addFlashAttribute("success", "You have been logged out.");
        return "redirect:/login";
    }

    private ResponseEntity<Map<String, Object>> registrationState(FirebaseIdentity identity) {
        if (!identity.emailVerified()) {
            return firebaseResponse(HttpStatus.OK, "verification_required",
                "Check your inbox and verify your email before signing in.");
        }
        return firebaseResponse(HttpStatus.OK, "claim_refresh_required",
            "Your account is ready. Refreshing your secure sign-in.");
    }

    private ResponseEntity<Map<String, Object>> firebaseResponse(HttpStatus status, String state, String message) {
        Map<String, Object> response = new HashMap<>();
        response.put("status", state);
        response.put("message", message);
        return ResponseEntity.status(status).body(response);
    }

    private Map<String, Object> findUserByIdentifier(String identifier) {
        String normalizedEmail = normalizeEmail(identifier);
        if (isValidEmail(normalizedEmail)) {
            Map<String, Object> byEmail = findUserByEmail(normalizedEmail);
            if (byEmail != null) {
                return byEmail;
            }
        }
        Map<String, Object> byExactUsername = findUserByUsername(identifier);
        if (byExactUsername != null) {
            return byExactUsername;
        }
        return findUserByUsername(normalizeUsername(identifier));
    }

    private Map<String, Object> findUserByEmail(String email) {
        if (email == null) {
            return null;
        }
        List<Map<String, Object>> users = supabase.select("users", Map.of("email", email), null, false);
        return users.isEmpty() ? null : users.get(0);
    }

    private Map<String, Object> findUserByUsername(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        List<Map<String, Object>> users = supabase.select("users", Map.of("username", username), null, false);
        return users.isEmpty() ? null : users.get(0);
    }

    private Map<String, Object> findUserById(int id) {
        List<Map<String, Object>> users = supabase.select("users", Map.of("id", String.valueOf(id)), null, false);
        return users.isEmpty() ? null : users.get(0);
    }

    private void establishSession(HttpServletRequest request, Map<String, Object> user, String firebaseUid) {
        request.changeSessionId();
        HttpSession session = request.getSession();
        session.setAttribute("user_id", user.get("id"));
        session.setAttribute("username", stringValue(user.get("username")));
        session.setAttribute("email", normalizeEmail(stringValue(user.get("email"))));
        session.setAttribute("role", "admin".equals(user.get("role")) ? "admin" : "customer");
        if (firebaseUid == null) {
            session.removeAttribute("firebase_uid");
            session.removeAttribute("auth_provider");
        } else {
            session.setAttribute("firebase_uid", firebaseUid);
            session.setAttribute("auth_provider", "firebase");
        }
    }

    private String destinationFor(Map<String, Object> user) {
        return "admin".equals(user.get("role")) ? "/dashboard" : "/bookings";
    }

    private String registrationValidation(String username, String email, String password) {
        if (username == null || username.length() < 2 || username.length() > 64) {
            return "Username must be between 2 and 64 characters.";
        }
        if (!isValidEmail(email)) {
            return "Enter a valid email address.";
        }
        if (password != null) {
            int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
            if (password.length() < 8 || passwordBytes > 72) {
                return "Password must contain at least 8 characters and no more than 72 UTF-8 bytes.";
            }
        }
        return null;
    }

    private static boolean isValidEmail(String email) {
        return email != null && email.length() <= 254 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private static String passwordFrom(Map<String, Object> user) {
        if (user == null) {
            return null;
        }
        Object password = user.get("password");
        return password instanceof String value ? value : null;
    }

    private static Integer userId(Map<String, Object> user) {
        if (user == null || user.get("id") == null) {
            return null;
        }
        Object rawId = user.get("id");
        if (rawId instanceof Number number) {
            int id = number.intValue();
            return id > 0 ? id : null;
        }
        try {
            int id = Integer.parseInt(String.valueOf(rawId));
            return id > 0 ? id : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean isRetiredDefaultAccount(Map<String, Object> user, String password) {
        return "sivakumar".equals(normalizeUsername(stringValue(user.get("username")))) && "984231".equals(password);
    }

    private static String migrationAttemptKey(HttpServletRequest request, String email) {
        String remoteAddress = request.getRemoteAddr();
        return (remoteAddress == null ? "unknown" : remoteAddress) + "|" + email;
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
