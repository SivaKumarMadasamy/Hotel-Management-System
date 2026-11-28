# Hotel Management System - Java Version

This is the fully converted Java version of your Python Flask application. It maintains all of your existing UI, design, features, and connects seamlessly to your existing Supabase database!

## Technology Stack
- **Framework:** Spring Boot (Java 17+)
- **Templating:** Thymeleaf (converted precisely from Jinja2)
- **Database:** Supabase via REST API (mirrors your Python connection approach)
- **CSS/JS:** Preserved identically from your Python app

## How to Run
1. Ensure you have **Java 17+** and **Maven** installed on your system.
2. Create a local `.env` file in this directory. It is ignored by Git. Make sure it contains:
   ```env
   SUPABASE_URL=https://<your-project>.supabase.co
   SUPABASE_PUBLISHABLE_KEY=your_key_here
   ```
3. Open a terminal in this directory and run:
   ```bash
   mvn spring-boot:run
   ```
4. The application will start on `http://localhost:8080`.

For Render, set `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY` in the service's environment settings. The app uses Render's `PORT` value when it is provided.

## Firebase Authentication (no billing link required)

Firebase Email/Password Authentication can be added without Cloud Run or a Google Cloud billing link. The application continues using Supabase for hotel users, roles, bookings, and cancellations; Firebase only authenticates the person signing in.

1. In the [Firebase console](https://console.firebase.google.com/), select `hotel-management-siva` and open **Authentication → Sign-in method**. Enable **Email/Password**.
2. In **Project settings → General**, register a **Web app** if one does not already exist. Copy its public `apiKey`, `authDomain`, `projectId`, and `appId` values.
3. In **Project settings → Service accounts**, generate a new private key. This is the server-only Firebase Admin credential. Store the JSON outside the project directory, or place its full one-line JSON value in Render as a protected environment variable. Never commit or paste this credential into source files.
4. Add the Firebase values from `.env.example` to your local `.env`. Use one private credential option:

   ```env
   FIREBASE_AUTH_ENABLED=true
   FIREBASE_PROJECT_ID=hotel-management-siva
   FIREBASE_WEB_API_KEY=your_public_web_api_key
   FIREBASE_WEB_AUTH_DOMAIN=hotel-management-siva.firebaseapp.com
   FIREBASE_WEB_APP_ID=your_web_app_id
   GOOGLE_APPLICATION_CREDENTIALS=C:\secure\firebase-service-account.json
   ```

   On Render, set `FIREBASE_SERVICE_ACCOUNT_JSON` to the full service-account JSON instead of a local file path.
5. In **Authentication → Settings → Authorized domains**, add `localhost` for local testing and your final Render hostname. This lets verification emails return visitors to `/login` after they confirm their address.
6. Start the app and test a new customer registration. New customers verify their email first, then sign in; only then does the app create their Supabase hotel profile. Existing Supabase users sign in once using their existing email and password to migrate securely to Firebase. Their booking history and role stay unchanged.

The Firebase Admin SDK verifies each ID token on the Java server and stores a server-issued `hotel_user_id` custom claim on the Firebase user. The claim is checked against the Supabase profile before a Spring session is created, so a separate Firebase account with the same email cannot access another customer’s bookings.

`FIREBASE_AUTH_ENABLED` defaults to `false`. Do not switch it to `true` until the Firebase console setup and private credential are complete; until then, the existing login and registration flow continues to work.

## Create an administrator
Register the account normally, then promote that account in the Supabase SQL editor:

```sql
UPDATE public.users
SET role = 'admin'
WHERE email = 'your-account@example.com';
```

There is no built-in or default administrator password. New account passwords are stored as BCrypt hashes. Existing Werkzeug PBKDF2 and scrypt hashes, plus legacy plain-text rows, are verified during sign-in and upgraded to BCrypt after a successful login.

If an older deployment already created the former default `sivakumar` administrator, its old `984231` login is blocked. Remove that old row in Supabase if it is no longer needed, then register a new account and promote it using the SQL above.
