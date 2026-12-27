# CSM AI Chat for Android

The app opens the supported chat site in its own browser view and adds a draggable AI menu. Users sign in with Google. Firebase authenticates accounts, stores app-credit balances and requests, and enforces admin-only operations. The Worker URL and access password are held by Firebase Cloud Functions, not the APK; the app invokes the authenticated Firebase backend.

## Build

Use JDK 17, Gradle 8.9, and Android SDK platform 35:

```sh
cd android-app
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions builds this APK on pushes and pull requests affecting `android-app/`; download it from the workflow run's artifacts. Debug APKs are for testing and are not Play Store release builds. For Google sign-in to work, configure the Firebase Android values and Google Web client ID as repository Actions secrets; without them the APK shows a setup notice.

For a local build, provide the same four Firebase client values in the environment before running Gradle:

```sh
export FIREBASE_API_KEY="..."
export FIREBASE_APP_ID="..."
export FIREBASE_PROJECT_ID="..."
export GOOGLE_WEB_CLIENT_ID="..."
gradle assembleDebug
```

## Firebase and GitHub setup

Create the Firebase project and Android app (`com.dearsamiya.mychat`), enable **Authentication → Google**, and create a Firestore database. Google sign-in also requires an OAuth Web client ID. Enable billing for Cloud Functions (Blaze plan) and create a service account with permission to deploy Firebase Functions and Firestore rules, create/write Secret Manager secrets, read Secret Manager versions, and manage Android app SHA certificates. This typically means Secret Manager Admin, Secret Manager Secret Accessor, and Firebase app-management permissions.

On the first authenticated Android build, GitHub Actions creates a stable signing keystore and stores its encrypted bundle as `csm-ai-android-signing` in Google Cloud Secret Manager in the same Firebase project (not Firestore). Later builds reuse the same key, and the workflow registers its SHA-1 fingerprint with the Firebase Android app. Do not delete or rotate that Secret Manager secret; doing so changes the app signing identity. Without `FIREBASE_SERVICE_ACCOUNT_JSON`, the workflow can compile a debug APK but cannot provision stable signing or Google sign-in SHA registration.

Add these **GitHub repository Actions secrets**:

| Secret | Value |
| --- | --- |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | The deploy service account JSON |
| `FIREBASE_PROJECT_ID` | Firebase/GCP project ID |
| `FIREBASE_API_KEY` | Firebase Android app API key |
| `FIREBASE_APP_ID` | Firebase Android app ID |
| `GOOGLE_WEB_CLIENT_ID` | OAuth Web client ID for Google sign-in |
| `WORKER_URL` | One to three HTTPS `*.workers.dev` origins, one per line. The backend tries each in order if an earlier Worker fails. |
| `WORKER_PASSWORD` | The Worker's server-side access password |

Push or manually run **Deploy Firebase backend** after saving these secrets. It deploys Firestore rules and Cloud Functions, and stores the Worker credentials in Firebase Secret Manager. The APK build workflow injects the public Firebase client configuration at build time and manages the signing key in Secret Manager. Never put the service-account JSON, Worker password, or signing key in source code or the APK.

For Worker failover, enter the primary URL first and up to two backup URLs on separate lines in the `WORKER_URL` secret. All configured Workers must accept the same `WORKER_PASSWORD`. Login, network, HTTP, malformed, or empty-reply failures cause the backend to try the next URL; requests stop at the first valid reply. Each attempt may take up to 35 seconds, so the chat call allows up to 120 seconds for all three Workers. A timeout may mean a Worker completed generation without returning its response, so a backup attempt can create another upstream request.

The configured admin is `csm.mohasin@gmail.com`. Automatic initial 1,000-credit grants are on by default and can be toggled from the admin panel. Admins can review one pending request per user (approval adds 1,000 credits), adjust credits, enable/disable users, and inspect recent activity. Turning off automatic grants does not alter credits for existing accounts. AI usage is charged at one app credit per four Unicode characters of sent and returned text. The backend reserves against each user's available balance, caps the reply to the affordable length, and reconciles the final charge after a successful reply.

## Set up and use

1. Install the debug APK and open the app. The supported chat site loads after sign-in.
2. Sign in with Google, then start a chat and open the floating-star settings.
3. Enable **Auto Reply** to handle new incoming messages. Auto Reply starts off.
4. When credits reach zero, request another 1,000 credits and wait for admin approval.
5. **Send replies automatically** is off by default; enable it only if you want replies sent without reviewing them first.

## Floating window and About

Tap **Minimize** in the app header (or press Home / leave the chat) and allow **Display over other apps** when Android asks. After granting that permission once, leaving the chat automatically keeps the full chat browser running in a compact floating window above other apps while its foreground notification is active. Drag the title bar to move it, use the lower-right corner to resize, **□** to maximize/restore, and **—** to minimize to a draggable bubble. Tap the bubble to restore the browser; **×** closes floating mode. Floating controls include Auto Reply, reply delay, typing speed, reply-length limit, typing animation, and manual/automatic send. The account/admin control button opens the full app.

The app header credits **dearsamiya**. The **About** page links to the developer profile and project/contact page on GitHub; no personal email address is published by this app.

The app only allows the chat domains already used by the extension. It uses an origin-restricted Android WebView message listener. Firebase validates the user and enforces credits server-side before sending chat text and recent context to the Worker. Worker credentials and credit balances are never trusted to the Android client.

Site markup, account state, or site rules may change and prevent detection or sending; verify the flow in a test chat before relying on it. If the secure WebView bridge is unavailable, update Android System WebView rather than enabling an unrestricted JavaScript bridge.
