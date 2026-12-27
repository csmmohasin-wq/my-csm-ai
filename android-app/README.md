# CSM AI Chat for Android

This Android app opens the supported chat site in its own browser view and adds a draggable AI menu over the page. It uses the same Cloudflare Worker request contract as the Chrome extension.

## Build

Use JDK 17, Gradle 8.9, and Android SDK platform 35:

```sh
cd android-app
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions builds this APK on pushes and pull requests affecting `android-app/`; download it from the workflow run's artifacts. Debug APKs are for testing and are not Play Store release builds.

## Set up and use

1. Install the debug APK and open the app. The supported chat site loads in the app.
2. Tap the floating star to open the settings panel.
3. Enter the HTTPS `*.workers.dev` URL and access password for your Worker, then connect and test it.
4. Start a chat on the page, then enable **Auto Reply**. Auto Reply starts off and only handles new incoming messages.
5. **Send replies automatically** is off by default; enable it only if you want replies sent without reviewing them first.

## Floating window and About

Tap **Minimize** in the app header (or press Home / leave the chat) and allow **Display over other apps** when Android asks. After granting that permission once, leaving the chat automatically keeps the full chat browser running in a compact floating window above other apps while its foreground notification is active. Drag the title bar to move it, use the lower-right corner to resize, **□** to maximize/restore, and **—** to minimize to a draggable bubble. Tap the bubble to restore the browser; **×** closes floating mode. The floating controls include Worker settings, Auto Reply, reply delay, a 25–1000 ms per-character typing-speed range, reply-length limit, typing animation, and manual/automatic send.

The app header credits **dearsamiya**. The **About** page links to the developer profile and project/contact page on GitHub; no personal email address is published by this app.

The app only allows the chat domains already used by the extension. It uses an origin-restricted Android WebView message listener and does not expose the Worker session token to page JavaScript. The password is sent to the Worker for sign-in and is not saved; the session token stays in memory and is cleared when the app closes. Chat text and recent context are sent to the configured Worker when a reply is requested.

Site markup, account state, or site rules may change and prevent detection or sending; verify the flow in a test chat before relying on it. If the secure WebView bridge is unavailable, update Android System WebView rather than enabling an unrestricted JavaScript bridge.
