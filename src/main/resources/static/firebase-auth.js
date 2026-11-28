import { initializeApp } from "https://www.gstatic.com/firebasejs/13.3.0/firebase-app.js";
import {
    browserLocalPersistence,
    createUserWithEmailAndPassword,
    deleteUser,
    getAuth,
    sendEmailVerification,
    sendPasswordResetEmail,
    setPersistence,
    signInWithCustomToken,
    signInWithEmailAndPassword,
    signOut,
    updateProfile
} from "https://www.gstatic.com/firebasejs/13.3.0/firebase-auth.js";

const configElement = document.getElementById("firebase-auth-config");

if (configElement) {
    const firebaseApp = initializeApp({
        apiKey: configElement.dataset.apiKey,
        authDomain: configElement.dataset.authDomain,
        projectId: configElement.dataset.projectId,
        appId: configElement.dataset.appId
    });
    const auth = getAuth(firebaseApp);
    const csrfName = configElement.dataset.csrfName;
    const csrfToken = configElement.dataset.csrfToken;

    setPersistence(auth, browserLocalPersistence).catch(() => {
        // The Firebase SDK falls back to its default persistence when storage is unavailable.
    });

    const loginForm = document.getElementById("loginForm");
    const registerForm = document.getElementById("registerForm");
    const forgotPasswordBtn = document.getElementById("forgotPasswordBtn");
    const logoutForm = document.querySelector(".nav-logout-form");

    if (loginForm) {
        loginForm.addEventListener("submit", async (event) => {
            event.preventDefault();
            const email = valueOf(loginForm, "email").toLowerCase();
            const password = valueOf(loginForm, "password");
            if (!email || !password) {
                showFeedback(loginForm, "Enter your email address and password.");
                return;
            }

            setBusy(loginForm, true, "Signing in…");
            try {
                const credential = await signInWithEmailAndPassword(auth, email, password);
                const result = await establishServerSession(credential.user, loginForm);
                if (result?.status === "registration_required") {
                    await completePendingRegistration(credential.user, loginForm);
                } else if (result?.status === "account_link_required") {
                    await migrateLegacyAccount(loginForm, email, password);
                }
            } catch (error) {
                if (shouldTryLegacyMigration(error)) {
                    await migrateLegacyAccount(loginForm, email, password);
                } else {
                    showFeedback(loginForm, friendlyError(error));
                }
            } finally {
                setBusy(loginForm, false);
            }
        });
    }

    if (forgotPasswordBtn && loginForm) {
        forgotPasswordBtn.addEventListener("click", async () => {
            const email = valueOf(loginForm, "email").toLowerCase();
            if (!email) {
                showFeedback(loginForm, "Enter your email address above, then click Forgot password.");
                const emailInput = loginForm.elements.namedItem("email");
                if (emailInput) emailInput.focus();
                return;
            }
            forgotPasswordBtn.disabled = true;
            try {
                await sendPasswordResetEmail(auth, email);
                showFeedback(loginForm, "Password reset email sent. Check your inbox to reset your password.", true);
            } catch (error) {
                showFeedback(loginForm, friendlyError(error));
            } finally {
                forgotPasswordBtn.disabled = false;
            }
        });
    }

    if (registerForm) {
        registerForm.addEventListener("submit", async (event) => {
            event.preventDefault();
            const username = valueOf(registerForm, "username");
            const email = valueOf(registerForm, "email").toLowerCase();
            const password = valueOf(registerForm, "password");
            if (!username || !email || !password) {
                showFeedback(registerForm, "Complete every field to create your account.");
                return;
            }

            setBusy(registerForm, true, "Creating account…");
            let user;
            let createdFirebaseAccount = false;
            try {
                const check = await postForm("/auth/firebase/check-username", { username, email });
                if (check.status !== "available") {
                    showFeedback(registerForm, check.message || "Unable to register with those details.");
                    return;
                }

                try {
                    const credential = await createUserWithEmailAndPassword(auth, email, password);
                    user = credential.user;
                    createdFirebaseAccount = true;
                    await updateProfile(user, { displayName: username });
                } catch (error) {
                    if (error?.code !== "auth/email-already-in-use") {
                        throw error;
                    }
                    const credential = await signInWithEmailAndPassword(auth, email, password);
                    user = credential.user;
                    if (!user.displayName) {
                        await updateProfile(user, { displayName: username });
                    }
                }

                if (!user.emailVerified) {
                    await sendVerificationEmail(user);
                    await signOut(auth);
                    registerForm.reset();
                    showFeedback(registerForm, "Check your inbox and verify your email before signing in.", true);
                    return;
                }

                const result = await registerHotelProfile(user, username);
                if (result.status === "claim_refresh_required") {
                    await establishServerSession(user, registerForm);
                    return;
                }
                if (result.status === "migration_required") {
                    if (createdFirebaseAccount) {
                        try {
                            await deleteUser(user);
                        } catch (_) {
                            // If Firebase cannot remove it, the user can still recover it from their inbox.
                        }
                    }
                    await signOut(auth);
                }
                showFeedback(registerForm, result.message || "Unable to create this account.");
            } catch (error) {
                showFeedback(registerForm, friendlyError(error));
            } finally {
                setBusy(registerForm, false);
            }
        });
    }

    if (logoutForm) {
        logoutForm.addEventListener("submit", async (event) => {
            event.preventDefault();
            try {
                await signOut(auth);
            } finally {
                HTMLFormElement.prototype.submit.call(logoutForm);
            }
        });
    }

    async function establishServerSession(user, form) {
        const idToken = await user.getIdToken(true);
        const result = await postForm("/auth/firebase/session", { idToken });
        if (result.status === "authenticated" && result.redirect) {
            window.location.assign(result.redirect);
            return result;
        }
        if (result.status === "email_verification_required") {
            try {
                await sendVerificationEmail(user);
            } catch (_) {
                // Firebase can throttle duplicate verification messages; the existing message remains useful.
            }
            await signOut(auth);
        }
        if (result.status !== "account_link_required" && result.status !== "registration_required") {
            showFeedback(form, result.message || "Unable to complete sign-in.");
        }
        return result;
    }

    async function registerHotelProfile(user, username) {
        const idToken = await user.getIdToken(true);
        return postForm("/auth/firebase/register", { idToken, username });
    }

    async function completePendingRegistration(user, form) {
        const username = typeof user.displayName === "string" ? user.displayName.trim() : "";
        if (!username) {
            await signOut(auth);
            showFeedback(form, "Your Firebase account needs a hotel username. Use Register to complete your profile.");
            return;
        }

        const result = await registerHotelProfile(user, username);
        if (result.status === "claim_refresh_required") {
            await establishServerSession(user, form);
            return;
        }
        await signOut(auth);
        showFeedback(form, result.message || "Unable to complete your hotel profile.");
    }

    async function migrateLegacyAccount(form, email, password) {
        const result = await postForm("/auth/firebase/migrate", { email, password });
        if (result.status !== "migration_complete" || !result.customToken) {
            await signOut(auth);
            showFeedback(form, result.message || "Invalid email or password.");
            return;
        }
        const credential = await signInWithCustomToken(auth, result.customToken);
        await establishServerSession(credential.user, form);
    }

    async function postForm(path, values) {
        const payload = new URLSearchParams();
        payload.set(csrfName, csrfToken);
        Object.entries(values).forEach(([key, value]) => payload.set(key, value));

        const response = await fetch(path, {
            method: "POST",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8"
            },
            body: payload.toString()
        });

        try {
            return await response.json();
        } catch (_) {
            return { status: "request_failed", message: "The server could not process this request." };
        }
    }

    async function sendVerificationEmail(user) {
        const actionCodeSettings = {
            url: `${window.location.origin}/login`,
            handleCodeInApp: false
        };
        try {
            await sendEmailVerification(user, actionCodeSettings);
        } catch (error) {
            if (error?.code === "auth/unauthorized-continue-uri") {
                await sendEmailVerification(user);
                return;
            }
            throw error;
        }
    }

    function valueOf(form, name) {
        const input = form.elements.namedItem(name);
        return input && typeof input.value === "string" ? input.value.trim() : "";
    }

    function setBusy(form, busy, label) {
        const button = form.querySelector("button[type='submit']");
        if (!button) return;
        if (busy) {
            button.dataset.originalLabel = button.innerHTML;
            button.disabled = true;
            button.setAttribute("aria-busy", "true");
            button.innerHTML = `<i class="fas fa-circle-notch fa-spin"></i> ${label}`;
        } else {
            button.disabled = false;
            button.removeAttribute("aria-busy");
            if (button.dataset.originalLabel) {
                button.innerHTML = button.dataset.originalLabel;
                delete button.dataset.originalLabel;
            }
        }
    }

    function showFeedback(form, message, success = false) {
        const feedback = form.parentElement.querySelector(".firebase-auth-feedback");
        if (!feedback) return;
        feedback.textContent = message;
        feedback.hidden = false;
        feedback.classList.toggle("is-success", success);
    }

    function shouldTryLegacyMigration(error) {
        return error?.code === "auth/user-not-found" || error?.code === "auth/invalid-credential";
    }

    function friendlyError(error) {
        switch (error?.code) {
            case "auth/invalid-email":
            case "auth/missing-email":
                return "Enter a valid email address.";
            case "auth/weak-password":
                return "Choose a stronger password with at least 8 characters.";
            case "auth/email-already-in-use":
                return "That email already has a Firebase account. Try signing in instead.";
            case "auth/user-disabled":
                return "This account has been disabled. Please contact support.";
            case "auth/operation-not-allowed":
            case "auth/configuration-not-found":
                return "Email/Password sign-in is not enabled in the Firebase Console yet.";
            case "auth/unauthorized-domain":
                return "This domain is not authorized in the Firebase Console yet.";
            case "auth/too-many-requests":
                return "Too many attempts. Please wait a moment before trying again.";
            case "auth/network-request-failed":
                return "Check your connection and try again.";
            default:
                return "Unable to complete Firebase authentication. Please try again.";
        }
    }
}
