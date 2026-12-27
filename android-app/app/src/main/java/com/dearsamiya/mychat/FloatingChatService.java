package com.dearsamiya.mychat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class FloatingChatService extends Service {
    private static final String CHANNEL_ID = "floating_chat";
    private static final int NOTIFICATION_ID = 8201;
    private static final String PREFS = "csm_ai_settings";
    private static final String CHAT_URL = "https://twostrangers.bd/";
    private static final Set<String> ALLOWED_ORIGINS = new HashSet<>(Arrays.asList(
            "https://twostrangers.bd", "https://www.twostrangers.bd",
            "https://twostrengersbd.com", "https://www.twostrengersbd.com"
    ));

    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final int[] screen = new int[2];
    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private SharedPreferences preferences;
    private FrameLayout windowRoot;
    private LinearLayout windowCard;
    private LinearLayout titleBar;
    private FrameLayout body;
    private View resizeHandle;
    private View minimizedBubble;
    private WebView webView;
    private TextView statusView;
    private Switch autoReplySwitch;
    private Switch settingsAutoReplySwitch;
    private String workerUrl = "";
    private volatile String sessionToken = "";
    private volatile long sessionExpiresAt;
    private volatile boolean autoReply;
    private volatile boolean autoSend;
    private volatile boolean slowTyping;
    private volatile int typingSpeedMs = 70;
    private boolean bridgeAvailable;
    private boolean minimized;
    private boolean maximized;
    private View pageView;
    private View settingsView;
    private View aboutView;
    private EditText workerUrlInput;
    private EditText passwordInput;
    private Button connectButton;

    @Override
    public void onCreate() {
        super.onCreate();
        preferences = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        workerUrl = preferences.getString("worker_url", "");
        autoSend = preferences.getBoolean("auto_send", false);
        slowTyping = preferences.getBoolean("slow_typing", true);
        typingSpeedMs = preferences.getInt("typing_speed_ms", 70);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildFloatingWindow();
        windowManager.addView(windowRoot, windowParams);
        webView.loadUrl(CHAT_URL);
    }

    private void buildFloatingWindow() {
        android.graphics.Point size = new android.graphics.Point();
        windowManager.getDefaultDisplay().getRealSize(size);
        screen[0] = size.x;
        screen[1] = size.y;

        windowRoot = new FrameLayout(this);
        windowCard = new LinearLayout(this);
        windowCard.setOrientation(LinearLayout.VERTICAL);
        windowCard.setBackground(background(Color.WHITE, dp(20), 0xFFDCD9EA));
        windowCard.setClipToOutline(true);
        windowCard.setElevation(dp(12));

        titleBar = new LinearLayout(this);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);
        titleBar.setPadding(dp(12), dp(5), dp(8), dp(5));
        titleBar.setBackgroundColor(0xFFF7F6FC);
        titleBar.setOnTouchListener(new DragListener(false));

        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("CSM AI Chat", 15, 0xFF211E38, true);
        TextView subtitle = text("by dearsamiya", 10, 0xFF77758B, false);
        titleGroup.addView(title);
        titleGroup.addView(subtitle);
        titleBar.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1));
        addWindowButton(titleBar, "—", "Minimize", this::minimizeWindow);
        addWindowButton(titleBar, "□", "Resize window", this::toggleMaximize);
        addWindowButton(titleBar, "×", "Close floating window", this::stopSelf);
        windowCard.addView(titleBar, new LinearLayout.LayoutParams(-1, dp(52)));

        body = new FrameLayout(this);
        buildBrowser();
        pageView = buildBrowserPage();
        settingsView = buildSettingsPage();
        aboutView = buildAboutPage();
        body.addView(pageView, new FrameLayout.LayoutParams(-1, -1));
        windowCard.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(-1, -1);
        windowRoot.addView(windowCard, cardParams);
        resizeHandle = text("◢", 15, 0xFF7158E2, true);
        ((TextView) resizeHandle).setGravity(Gravity.CENTER);
        resizeHandle.setBackground(background(0xFFF0EFF8, dp(12), 0));
        resizeHandle.setContentDescription("Resize floating window");
        resizeHandle.setOnTouchListener(new DragListener(true));
        FrameLayout.LayoutParams resizeParams = new FrameLayout.LayoutParams(dp(36), dp(36),
                Gravity.BOTTOM | Gravity.END);
        resizeParams.setMargins(0, 0, dp(8), dp(8));
        windowRoot.addView(resizeHandle, resizeParams);

        windowParams = new WindowManager.LayoutParams(
                Math.min(dp(360), screen[0] - dp(24)),
                Math.min(dp(560), screen[1] - dp(100)),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        windowParams.gravity = Gravity.TOP | Gravity.START;
        windowParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        windowParams.x = Math.max(dp(8), (screen[0] - windowParams.width) / 2);
        windowParams.y = Math.max(dp(32), (screen[1] - windowParams.height) / 3);
    }

    private void buildBrowser() {
        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (isAllowedOrigin(request.getUrl())) return false;
                setStatus("Navigation outside the supported chat sites is blocked.");
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (isAllowedOrigin(Uri.parse(url))) {
                    injectObserver();
                    setStatus(bridgeAvailable ? "Chat page ready." : "Update Android System WebView.");
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request.isForMainFrame()) setStatus("Could not load the chat page.");
            }
        });
        bridgeAvailable = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER);
        if (bridgeAvailable) {
            WebViewCompat.addWebMessageListener(webView, "CsmNative", ALLOWED_ORIGINS,
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        if (isMainFrame && isAllowedOrigin(sourceOrigin)) handlePageMessage(message);
                    });
        }
    }

    private View buildBrowserPage() {
        FrameLayout page = new FrameLayout(this);
        page.addView(webView, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(10), dp(7), dp(10), dp(7));
        controls.setBackgroundColor(0xF7FFFFFF);
        statusView = text("Loading chat…", 11, 0xFF55536A, false);
        statusView.setMaxLines(1);
        statusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        controls.addView(statusView, new LinearLayout.LayoutParams(0, -2, 1));

        Button settings = smallButton("☰");
        settings.setContentDescription("Open floating controls");
        controls.addView(settings);
        settings.setOnClickListener(view -> showPage(settingsView));

        autoReplySwitch = new Switch(this);
        autoReplySwitch.setText("AI");
        autoReplySwitch.setTextSize(12);
        autoReplySwitch.setChecked(autoReply);
        autoReplySwitch.setOnCheckedChangeListener((button, checked) -> setAutoReply(checked));
        controls.addView(autoReplySwitch);
        FrameLayout.LayoutParams controlParams = new FrameLayout.LayoutParams(-1, dp(50), Gravity.BOTTOM);
        page.addView(controls, controlParams);
        return page;
    }

    private View buildSettingsPage() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(15), dp(12), dp(15), dp(14));
        panel.setBackgroundColor(Color.WHITE);

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("AI controls", 18, 0xFF211E38, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button back = smallButton("Chat");
        heading.addView(back);
        back.setOnClickListener(view -> showPage(pageView));
        panel.addView(heading);

        TextView note = text("Drag the title bar to move this window. Use the lower-right handle to resize.",
                11, 0xFF77758B, false);
        note.setPadding(0, dp(5), 0, dp(10));
        panel.addView(note);

        Switch reply = new Switch(this);
        reply.setText("Auto Reply");
        reply.setTextSize(14);
        reply.setChecked(autoReply);
        reply.setOnCheckedChangeListener((button, checked) -> setAutoReply(checked));
        panel.addView(reply);
        settingsAutoReplySwitch = reply;

        Switch send = new Switch(this);
        send.setText("Send automatically");
        send.setTextSize(14);
        send.setChecked(autoSend);
        send.setOnCheckedChangeListener((button, checked) -> {
            autoSend = checked;
            preferences.edit().putBoolean("auto_send", checked).apply();
        });
        panel.addView(send);

        Switch typing = new Switch(this);
        typing.setText("Typing animation");
        typing.setTextSize(14);
        typing.setChecked(slowTyping);
        typing.setOnCheckedChangeListener((button, checked) -> {
            slowTyping = checked;
            preferences.edit().putBoolean("slow_typing", checked).apply();
        });
        panel.addView(typing);

        addSlider(panel, "Reply start delay", preferences.getInt("reply_delay", 900) / 100,
                50, false);
        addTypingSpeedSlider(panel, preferences.getInt("typing_speed_ms", 70));
        addSlider(panel, "Maximum reply length",
                Math.max(0, (preferences.getInt("max_reply_length", 500) - 100) / 25),
                16, true);

        TextView workerLabel = text("CLOUDFLARE WORKER", 11, 0xFF77758B, true);
        workerLabel.setPadding(0, dp(12), 0, dp(5));
        panel.addView(workerLabel);
        workerUrlInput = editText("https://your-worker.workers.dev", false);
        workerUrlInput.setText(workerUrl);
        panel.addView(workerUrlInput, new LinearLayout.LayoutParams(-1, dp(48)));
        passwordInput = editText("Worker access password", true);
        LinearLayout.LayoutParams passwordParams = new LinearLayout.LayoutParams(-1, dp(48));
        passwordParams.topMargin = dp(6);
        panel.addView(passwordInput, passwordParams);

        connectButton = actionButton("Connect Worker", true);
        LinearLayout.LayoutParams connectParams = new LinearLayout.LayoutParams(-1, dp(46));
        connectParams.topMargin = dp(8);
        panel.addView(connectButton, connectParams);
        connectButton.setOnClickListener(view -> connectWorker());

        Button test = actionButton("Test Worker reply", false);
        LinearLayout.LayoutParams testParams = new LinearLayout.LayoutParams(-1, dp(44));
        testParams.topMargin = dp(6);
        panel.addView(test, testParams);
        test.setOnClickListener(view -> testWorker());

        Button about = actionButton("About and contacts", false);
        LinearLayout.LayoutParams aboutParams = new LinearLayout.LayoutParams(-1, dp(44));
        aboutParams.topMargin = dp(6);
        panel.addView(about, aboutParams);
        about.setOnClickListener(view -> showPage(aboutView));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(panel);
        return scroll;
    }

    private View buildAboutPage() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(15), dp(18), dp(18));
        panel.setBackgroundColor(Color.WHITE);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("About", 20, 0xFF211E38, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button back = smallButton("Settings");
        heading.addView(back);
        back.setOnClickListener(view -> showPage(settingsView));
        panel.addView(heading);

        TextView credit = text("CSM AI Chat\nDeveloped by dearsamiya", 16, 0xFF514493, true);
        credit.setPadding(0, dp(20), 0, dp(12));
        panel.addView(credit);
        panel.addView(text("Mobile chat companion with an optional floating browser window and AI reply controls.",
                13, 0xFF77758B, false));
        addLinkButton(panel, "Developer profile · GitHub", "https://github.com/dearsamiya");
        addLinkButton(panel, "Project and contact · GitHub",
                "https://github.com/dearsamiya/my-chat-ai");
        return panel;
    }

    private void addLinkButton(LinearLayout parent, String label, String url) {
        Button link = actionButton(label, false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(46));
        params.topMargin = dp(10);
        parent.addView(link, params);
        link.setOnClickListener(view -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (android.content.ActivityNotFoundException exception) {
                setStatus("Could not open this contact link.");
            }
        });
    }

    private void addSlider(LinearLayout panel, String title, int initial, int max, boolean length) {
        TextView label = text("", 12, 0xFF514493, true);
        panel.addView(text(title, 12, 0xFF55536A, true));
        SeekBar seek = new SeekBar(this);
        seek.setMax(max);
        seek.setProgress(Math.min(max, Math.max(0, initial)));
        panel.addView(seek);
        Runnable update = () -> {
            int value = length ? 100 + seek.getProgress() * 25 : seek.getProgress() * 100;
            label.setText(value + (length ? " characters" : " ms"));
            if (length) preferences.edit().putInt("max_reply_length", value).apply();
            else preferences.edit().putInt("reply_delay", value).apply();
        };
        update.run();
        panel.addView(label);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) update.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
    }

    private void addTypingSpeedSlider(LinearLayout panel, int initialSpeed) {
        panel.addView(text("Typing speed (fast → slow)", 12, 0xFF55536A, true));
        TextView label = text(initialSpeed + " ms / character", 12, 0xFF514493, true);
        SeekBar seek = new SeekBar(this);
        seek.setMax(195);
        seek.setProgress(Math.max(0, Math.min(195, (initialSpeed - 25) / 5)));
        panel.addView(seek);
        panel.addView(label);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                typingSpeedMs = 25 + progress * 5;
                label.setText(typingSpeedMs + " ms / character");
                preferences.edit().putInt("typing_speed_ms", typingSpeedMs).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
    }

    private void handlePageMessage(WebMessageCompat message) {
        try {
            JSONObject data = new JSONObject(message.getData());
            String type = data.optString("type");
            if ("status".equals(type)) {
                postStatus(data.optString("message", "Chat status updated."));
            } else if ("incoming".equals(type)) {
                handleIncoming(data);
            }
        } catch (JSONException exception) {
            postStatus("Chat page sent an invalid event.");
        }
    }

    private void handleIncoming(JSONObject incoming) {
        if (!autoReply || !bridgeAvailable) return;
        if (sessionToken.isEmpty() || System.currentTimeMillis() >= sessionExpiresAt) {
            sessionToken = "";
            postStatus("Worker session expired. Sign in again.");
            setAutoReply(false);
            return;
        }
        String chatId = incoming.optString("chatId");
        String messageId = incoming.optString("id");
        String said = incoming.optString("said").trim();
        if (said.isEmpty() || messageId.isEmpty()) return;
        postStatus("Incoming message. Asking your Worker…");
        network.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", "cat");
                payload.put("source", "twostrangers");
                payload.put("sessionToken", sessionToken);
                payload.put("said", said.substring(0, Math.min(said.length(), 4000)));
                payload.put("firstAutoReply", false);
                payload.put("history", safeHistory(incoming.optJSONArray("history")));
                String reply = postWorker(workerUrl, payload).optString("reply").trim();
                if (reply.isEmpty()) throw new WorkerException("Worker returned an empty reply.");
                int maxLength = preferences.getInt("max_reply_length", 500);
                String limited = reply.substring(0, Math.min(reply.length(), maxLength));
                int delay = preferences.getInt("reply_delay", 900);
                postToPage(chatId, messageId, limited, delay);
                postStatus("AI reply received. Preparing it in the chat…");
            } catch (Exception exception) {
                webView.post(() -> webView.evaluateJavascript(
                        "window.CSMChat && window.CSMChat.releaseBusy()", null));
                postStatus("AI reply failed: " + safeMessage(exception));
            }
        });
    }

    private JSONArray safeHistory(JSONArray input) {
        JSONArray output = new JSONArray();
        if (input == null) return output;
        for (int index = Math.max(0, input.length() - 14); index < input.length(); index++) {
            JSONObject item = input.optJSONObject(index);
            if (item == null) continue;
            String value = item.optString("t").trim();
            if (value.isEmpty()) continue;
            JSONObject entry = new JSONObject();
            try {
                entry.put("r", "assistant".equals(item.optString("r")) ? "assistant" : "user");
                entry.put("t", value.substring(0, Math.min(600, value.length())));
                output.put(entry);
            } catch (JSONException ignored) {
                // JSON primitives used here cannot fail serialization.
            }
        }
        return output;
    }

    private void postToPage(String chatId, String messageId, String reply, int delay) {
        String script = "window.CSMChat && window.CSMChat.applyReply("
                + JSONObject.quote(chatId) + "," + JSONObject.quote(messageId) + ","
                + JSONObject.quote(reply) + "," + autoSend + "," + slowTyping + ","
                + delay + "," + typingSpeedMs + ")";
        webView.post(() -> webView.evaluateJavascript(script, null));
    }

    private void connectWorker() {
        String endpoint = normalizeWorkerUrl(workerUrlInput.getText().toString());
        String password = passwordInput.getText().toString();
        if (endpoint == null) {
            setStatus("Enter a valid HTTPS *.workers.dev URL.");
            return;
        }
        if (password.isEmpty()) {
            setStatus("Enter your Worker access password.");
            return;
        }
        workerUrl = endpoint;
        connectButton.setEnabled(false);
        connectButton.setText("Connecting…");
        network.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", "login");
                payload.put("password", password);
                JSONObject response = postWorker(endpoint, payload);
                String token = response.optString("sessionToken");
                long expiry = response.optLong("expiresIn");
                if (token.isEmpty() || expiry <= 0) throw new WorkerException("Worker returned an invalid session.");
                sessionToken = token;
                sessionExpiresAt = System.currentTimeMillis() + expiry * 1000;
                preferences.edit().putString("worker_url", endpoint).apply();
                workerUrlInput.post(() -> {
                    passwordInput.setText("");
                    connectButton.setText("Worker connected");
                    connectButton.setEnabled(true);
                    setStatus("Worker connected. Enable Auto Reply when ready.");
                });
            } catch (Exception exception) {
                workerUrlInput.post(() -> {
                    connectButton.setText("Connect Worker");
                    connectButton.setEnabled(true);
                    setStatus("Worker sign-in failed: " + safeMessage(exception));
                });
            }
        });
    }

    private void testWorker() {
        if (sessionToken.isEmpty() || System.currentTimeMillis() >= sessionExpiresAt) {
            setStatus("Connect your Worker first.");
            return;
        }
        network.execute(() -> {
            try {
                JSONObject request = new JSONObject();
                request.put("type", "cat");
                request.put("source", "twostrangers");
                request.put("sessionToken", sessionToken);
                request.put("history", new JSONArray());
                request.put("firstAutoReply", false);
                request.put("said", "Hi");
                String reply = postWorker(workerUrl, request).optString("reply").trim();
                if (reply.isEmpty()) throw new WorkerException("Worker returned an empty reply.");
                postStatus("Worker test succeeded: " + reply);
            } catch (Exception exception) {
                postStatus("Worker test failed: " + safeMessage(exception));
            }
        });
    }

    private JSONObject postWorker(String endpoint, JSONObject payload) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(false);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try {
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder body = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                }
            }
            JSONObject result;
            try {
                result = new JSONObject(body.toString());
            } catch (JSONException exception) {
                throw new WorkerException("Worker returned an invalid response.");
            }
            if (status < 200 || status >= 300 || result.has("error")) {
                throw new WorkerException(result.optString("error", "Worker returned HTTP " + status + "."));
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    private String normalizeWorkerUrl(String input) {
        try {
            Uri uri = Uri.parse(input.trim());
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null
                    || !host.toLowerCase(java.util.Locale.ROOT).endsWith(".workers.dev")
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))) {
                return null;
            }
            return "https://" + host.toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private void injectObserver() {
        try (InputStream stream = getAssets().open("chat-observer.js");
             BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder script = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) script.append(line).append('\n');
            webView.evaluateJavascript(script.toString(), ignored ->
                    webView.evaluateJavascript("window.CSMChat && window.CSMChat.setEnabled("
                            + autoReply + ")", null));
        } catch (Exception exception) {
            setStatus("Could not start chat detection: " + safeMessage(exception));
        }
    }

    private void setAutoReply(boolean enabled) {
        if (enabled && (sessionToken.isEmpty() || System.currentTimeMillis() >= sessionExpiresAt)) {
            enabled = false;
            setStatus("Connect your Worker before enabling Auto Reply.");
        } else if (enabled && !bridgeAvailable) {
            enabled = false;
            setStatus("Update Android System WebView to use the secure bridge.");
        } else {
            setStatus(enabled ? "Auto Reply is on for new messages." : "Auto Reply is off.");
        }
        autoReply = enabled;
        if (autoReplySwitch != null && autoReplySwitch.isChecked() != enabled) {
            autoReplySwitch.setChecked(enabled);
        }
        if (settingsAutoReplySwitch != null && settingsAutoReplySwitch.isChecked() != enabled) {
            settingsAutoReplySwitch.setChecked(enabled);
        }
        webView.evaluateJavascript("window.CSMChat && window.CSMChat.setEnabled(" + enabled + ")", null);
    }

    private void showPage(View page) {
        if (body.getChildCount() > 0) body.removeAllViews();
        body.addView(page, new FrameLayout.LayoutParams(-1, -1));
    }

    private void minimizeWindow() {
        if (minimized) {
            restoreWindow();
            return;
        }
        minimized = true;
        windowCard.setVisibility(View.GONE);
        resizeHandle.setVisibility(View.GONE);
        TextView bubble = text("✦", 25, Color.WHITE, true);
        minimizedBubble = bubble;
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(background(0xFF7158E2, dp(28), 0));
        bubble.setElevation(dp(12));
        bubble.setOnTouchListener(new DragListener(false));
        bubble.setOnClickListener(view -> restoreWindow());
        windowRoot.addView(bubble, new FrameLayout.LayoutParams(-1, -1));
        windowParams.width = dp(62);
        windowParams.height = dp(62);
        windowManager.updateViewLayout(windowRoot, windowParams);
    }

    private void restoreWindow() {
        if (!minimized) return;
        minimized = false;
        if (minimizedBubble != null) {
            windowRoot.removeView(minimizedBubble);
            minimizedBubble = null;
        }
        windowCard.setVisibility(View.VISIBLE);
        resizeHandle.setVisibility(View.VISIBLE);
        windowParams.width = Math.min(dp(360), screen[0] - dp(24));
        windowParams.height = Math.min(dp(560), screen[1] - dp(100));
        windowManager.updateViewLayout(windowRoot, windowParams);
    }

    private void toggleMaximize() {
        if (minimized) restoreWindow();
        if (maximized) {
            windowParams.width = Math.min(dp(360), screen[0] - dp(24));
            windowParams.height = Math.min(dp(560), screen[1] - dp(100));
            windowParams.x = Math.max(dp(8), (screen[0] - windowParams.width) / 2);
            windowParams.y = Math.max(dp(32), (screen[1] - windowParams.height) / 3);
            maximized = false;
        } else {
            windowParams.width = screen[0] - dp(16);
            windowParams.height = screen[1] - dp(70);
            windowParams.x = dp(8);
            windowParams.y = dp(28);
            maximized = true;
        }
        windowManager.updateViewLayout(windowRoot, windowParams);
    }

    private final class DragListener implements View.OnTouchListener {
        private final boolean resize;
        private float startRawX;
        private float startRawY;
        private int startX;
        private int startY;
        private int startWidth;
        private int startHeight;

        DragListener(boolean resize) {
            this.resize = resize;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            if (minimized && !resize) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    startRawX = event.getRawX();
                    startRawY = event.getRawY();
                    startX = windowParams.x;
                    startY = windowParams.y;
                    return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    windowParams.x = clamp(startX + Math.round(event.getRawX() - startRawX),
                            0, screen[0] - windowParams.width);
                    windowParams.y = clamp(startY + Math.round(event.getRawY() - startRawY),
                            0, screen[1] - windowParams.height);
                    windowManager.updateViewLayout(windowRoot, windowParams);
                    return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && Math.abs(event.getRawX() - startRawX) + Math.abs(event.getRawY() - startRawY) < dp(8)) {
                    restoreWindow();
                    return true;
                }
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                startRawX = event.getRawX();
                startRawY = event.getRawY();
                startX = windowParams.x;
                startY = windowParams.y;
                startWidth = windowParams.width;
                startHeight = windowParams.height;
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                int dx = Math.round(event.getRawX() - startRawX);
                int dy = Math.round(event.getRawY() - startRawY);
                if (resize) {
                    windowParams.width = clamp(startWidth + dx, dp(260), screen[0] - dp(12));
                    windowParams.height = clamp(startHeight + dy, dp(260), screen[1] - dp(50));
                } else {
                    windowParams.x = clamp(startX + dx, 0, screen[0] - windowParams.width);
                    windowParams.y = clamp(startY + dy, 0, screen[1] - windowParams.height);
                }
                windowManager.updateViewLayout(windowRoot, windowParams);
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_UP;
        }
    }

    private void addWindowButton(LinearLayout bar, String glyph, String description, Runnable action) {
        TextView button = text(glyph, 18, 0xFF514493, true);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(description);
        bar.addView(button, new LinearLayout.LayoutParams(dp(36), dp(40)));
        button.setOnClickListener(view -> action.run());
    }

    private Button smallButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(11);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(7), 0, dp(7), 0);
        button.setTextColor(0xFF514493);
        button.setBackground(background(0xFFF0EFF8, dp(12), 0));
        return button;
    }

    private Button actionButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(primary ? Color.WHITE : 0xFF514493);
        button.setBackground(background(primary ? 0xFF7158E2 : 0xFFF0EFF8, dp(13), 0));
        return button;
    }

    private EditText editText(String hint, boolean password) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(13);
        input.setHint(hint);
        input.setPadding(dp(10), 0, dp(10), 0);
        input.setTextColor(0xFF26243B);
        input.setHintTextColor(0xFF9997A8);
        input.setBackground(background(0xFFF8F7FC, dp(12), 0));
        input.setInputType(password
                ? android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                : android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        return input;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private boolean isAllowedOrigin(Uri uri) {
        return uri != null && "https".equals(uri.getScheme())
                && ALLOWED_ORIGINS.contains("https://" + uri.getHost());
    }

    private void setStatus(String value) {
        if (statusView != null) statusView.post(() -> statusView.setText(value));
    }

    private void postStatus(String value) {
        if (statusView != null) statusView.post(() -> statusView.setText(value));
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.trim().isEmpty() ? "Network error." : message;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "Floating chat window", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Keeps the user-requested chat window available over other apps.");
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent launch = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("CSM AI Chat is floating")
                .setContentText("Tap to return to your chat controls.")
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String token = intent.getStringExtra("worker_session_token");
            long expiry = intent.getLongExtra("worker_session_expiry", 0L);
            if (token != null && !token.isEmpty() && expiry > System.currentTimeMillis()) {
                sessionToken = token;
                sessionExpiresAt = expiry;
                if (connectButton != null) connectButton.setText("Worker connected");
                postStatus("Worker session connected.");
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (windowRoot != null && windowRoot.isAttachedToWindow()) {
            windowManager.removeView(windowRoot);
        }
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        network.shutdownNow();
        sessionToken = "";
        super.onDestroy();
    }

    private static final class WorkerException extends Exception {
        WorkerException(String message) {
            super(message);
        }
    }
}
