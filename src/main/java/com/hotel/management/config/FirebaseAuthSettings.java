package com.hotel.management.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import io.github.cdimascio.dotenv.Dotenv;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Keeps Firebase configuration outside source control. Private credentials are never exposed to
 * templates; only the web application's public Firebase configuration is made available there.
 */
@Component
public class FirebaseAuthSettings {
    private final boolean enabled;
    private final String projectId;
    private final String webApiKey;
    private final String webAuthDomain;
    private final String webAppId;
    private final String serviceAccountJson;
    private final String applicationCredentialsPath;

    public FirebaseAuthSettings(Dotenv dotenv) {
        this.enabled = Boolean.parseBoolean(read(dotenv, "FIREBASE_AUTH_ENABLED"));
        this.projectId = read(dotenv, "FIREBASE_PROJECT_ID");
        this.webApiKey = read(dotenv, "FIREBASE_WEB_API_KEY");
        this.webAuthDomain = read(dotenv, "FIREBASE_WEB_AUTH_DOMAIN");
        this.webAppId = read(dotenv, "FIREBASE_WEB_APP_ID");
        this.serviceAccountJson = read(dotenv, "FIREBASE_SERVICE_ACCOUNT_JSON");
        this.applicationCredentialsPath = read(dotenv, "GOOGLE_APPLICATION_CREDENTIALS");

        if (enabled) {
            require("FIREBASE_PROJECT_ID", projectId);
            require("FIREBASE_WEB_API_KEY", webApiKey);
            require("FIREBASE_WEB_AUTH_DOMAIN", webAuthDomain);
            require("FIREBASE_WEB_APP_ID", webAppId);
            if (isBlank(serviceAccountJson) && isBlank(applicationCredentialsPath)) {
                throw new IllegalStateException(
                    "Firebase authentication is enabled, but no Firebase Admin credential is configured. "
                        + "Set FIREBASE_SERVICE_ACCOUNT_JSON or GOOGLE_APPLICATION_CREDENTIALS."
                );
            }
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getProjectId() {
        return projectId;
    }

    public FirebaseWebConfig getWebConfig() {
        if (!enabled) {
            throw new IllegalStateException("Firebase authentication is not enabled.");
        }
        return new FirebaseWebConfig(webApiKey, webAuthDomain, projectId, webAppId);
    }

    public GoogleCredentials loadAdminCredentials() throws IOException {
        if (!enabled) {
            throw new IllegalStateException("Firebase authentication is not enabled.");
        }
        GoogleCredentials credentials;
        if (!isBlank(serviceAccountJson)) {
            try (InputStream json = new ByteArrayInputStream(serviceAccountJson.getBytes(StandardCharsets.UTF_8))) {
                credentials = GoogleCredentials.fromStream(json);
            }
        } else {
            try (InputStream credentialFile = Files.newInputStream(Path.of(applicationCredentialsPath))) {
                credentials = GoogleCredentials.fromStream(credentialFile);
            }
        }
        if (!(credentials instanceof ServiceAccountCredentials)) {
            throw new IllegalStateException(
                "Firebase authentication requires a Firebase service-account JSON credential, not user credentials."
            );
        }
        return credentials;
    }

    private static String read(Dotenv dotenv, String key) {
        String environmentValue = System.getenv(key);
        if (!isBlank(environmentValue)) {
            return environmentValue.trim();
        }
        String dotenvValue = dotenv.get(key);
        return isBlank(dotenvValue) ? null : dotenvValue.trim();
    }

    private static void require(String key, String value) {
        if (isBlank(value)) {
            throw new IllegalStateException("Firebase authentication is enabled, but " + key + " is not set.");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static final class FirebaseWebConfig {
        private final String apiKey;
        private final String authDomain;
        private final String projectId;
        private final String appId;

        private FirebaseWebConfig(String apiKey, String authDomain, String projectId, String appId) {
            this.apiKey = apiKey;
            this.authDomain = authDomain;
            this.projectId = projectId;
            this.appId = appId;
        }

        public String getApiKey() {
            return apiKey;
        }

        public String getAuthDomain() {
            return authDomain;
        }

        public String getProjectId() {
            return projectId;
        }

        public String getAppId() {
            return appId;
        }
    }
}
