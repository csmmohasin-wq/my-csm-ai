package com.dearsamiya.mychat;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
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
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String CHAT_URL = "https://twostrangers.bd/";
    private static final String PREFS = "csm_ai_settings";
    private static final String KEY_WORKER_URL = "worker_url";
    private static final String KEY_AUTO_SEND = "auto_send";
    private static final String KEY_SLOW_TYPING = "slow_typing";
    private static final String KEY_REPLY_DELAY = "reply_delay";
    private static final String KEY_MAX_REPLY_LENGTH = "max_reply_length";
    private static final String KEY_TYPING_SPEED_MS = "typing_speed_ms";
    private static final int DEFAULT_REPLY_DELAY_MS = 900;
    private static final int DEFAULT_MAX_REPLY_LENGTH = 500;
    private static final int DEFAULT_TYPING_SPEED_MS = 70;
    private static final String[] ALLOWED_HOSTS = {
            "twostrangers.bd", "www.twostrangers.bd",
            "twostrengersbd.com", "www.twostrengersbd.com"
    };
    private static final Set<String> ALLOWED_ORIGINS = new HashSet<>(Arrays.asList(
            "https://twostrangers.bd", "https://www.twostrangers.bd",
            "https://twostrengersbd.com", "https://www.twostrengersbd.com"
    ));

    private final ExecutorService workerExecutor = Executors.newSingleThreadExecutor();
    private SharedPreferences preferences;
    private FrameLayout root;
    private WebView webView;
    private TextView statusView;
    private TextView dialogStatusView;
    private TextView siteView;
    private Dialog settingsDialog;
    private volatile String workerUrl = "";
    private volatile String sessionToken = "";
    private volatile long sessionExpiresAt;
    private volatile boolean autoReplyEnabled;
    private volatile boolean autoSendEnabled;
    private volatile boolean slowTypingEnabled;
    private int replyDelayMs = DEFAULT_REPLY_DELAY_MS;
    private int maxReplyLength = DEFAULT_MAX_REPLY_LENGTH;
    private int typingSpeedMs = DEFAULT_TYPING_SPEED_MS;
    private boolean bridgeAvailable;
    private boolean pendingOverlayLaunch;
    private boolean suppressAutoFloat;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        workerUrl = preferences.getString(KEY_WORKER_URL, "");
        autoSendEnabled = preferences.getBoolean(KEY_AUTO_SEND, false);
        slowTypingEnabled = preferences.getBoolean(KEY_SLOW_TYPING, true);
        replyDelayMs = preferences.getInt(KEY_REPLY_DELAY, DEFAULT_REPLY_DELAY_MS);
        maxReplyLength = preferences.getInt(KEY_MAX_REPLY_LENGTH, DEFAULT_MAX_REPLY_LENGTH);
        typingSpeedMs = preferences.getInt(KEY_TYPING_SPEED_MS, DEFAULT_TYPING_SPEED_MS);
        buildBrowser();
        loadChatPage();
    }

    private void buildBrowser() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        configureWebView();
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(buildTopBar(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(66), Gravity.TOP));
        root.addView(buildFloatingButton());
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                view.setPadding(0, insets.getSystemWindowInsetTop(), 0,
                        insets.getSystemWindowInsetBottom());
                return insets;
            });
        }
        setContentView(root);
    }

    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (isAllowedSite(uri)) return false;
                setStatus("Blocked navigation outside the supported chat sites.");
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                Uri uri = Uri.parse(url);
                if (!isAllowedSite(uri)) return;
                siteView.setText(uri.getHost());
                injectChatObserver();
                setStatus(bridgeAvailable
                        ? "Chat page ready. Sign in to your AI Worker to connect."
                        : "This Android System WebView is too old for the secure chat bridge.");
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request.isForMainFrame()) setStatus("Could not load the chat page. Check your connection.");
            }
        });

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            bridgeAvailable = false;
            return;
        }
        bridgeAvailable = true;
        WebViewCompat.addWebMessageListener(webView, "CsmNative", ALLOWED_ORIGINS,
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    if (!isMainFrame || !isAllowedOrigin(sourceOrigin)) return;
                    handlePageMessage(message);
                });
    }

    private LinearLayout buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(8), dp(14), dp(8));
        bar.setBackgroundColor(0xF7FFFFFF);

        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("CSM AI · dearsamiya", 16, 0xFF17152B, true);
        statusView = text("Ready", 10, 0xFF77758B, false);
        statusView.setMaxLines(1);
        statusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleGroup.addView(title);
        titleGroup.addView(statusView);
        bar.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1));

        Button floating = actionButton("Minimize", false);
        floating.setTextSize(12);
        floating.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(floating, new LinearLayout.LayoutParams(-2, dp(40)));
        floating.setOnClickListener(view -> minimizeToFloatingWindow());

        Button about = actionButton("About", false);
        about.setTextSize(12);
        about.setPadding(dp(8), 0, dp(8), 0);
        LinearLayout.LayoutParams aboutParams = new LinearLayout.LayoutParams(-2, dp(40));
        aboutParams.leftMargin = dp(6);
        bar.addView(about, aboutParams);
        about.setOnClickListener(view -> showAbout());

        siteView = text("Opening chat…", 12, 0xFF55536A, false);
        siteView.setGravity(Gravity.CENTER);
        siteView.setPadding(dp(12), dp(8), dp(12), dp(8));
        siteView.setBackground(background(0xFFF0EFF8, dp(18), 0));
        bar.addView(siteView);
        return bar;
    }

    private View buildFloatingButton() {
        TextView button = text("✦", 25, Color.WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setElevation(dp(9));
        button.setBackground(background(0xFF7158E2, dp(24), 0));
        button.setContentDescription("Open CSM AI menu");
        button.setOnClickListener(view -> showSettings());
        button.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private float startX;
            private float startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) view.getLayoutParams();
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = layout.rightMargin;
                        startY = layout.bottomMargin;
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = downRawX - event.getRawX();
                        float dy = downRawY - event.getRawY();
                        if (Math.abs(dx) + Math.abs(dy) > dp(6)) dragged = true;
                        if (dragged) {
                            layout.rightMargin = Math.max(0, Math.round(startX + dx));
                            layout.bottomMargin = Math.max(0, Math.round(startY + dy));
                            view.setLayoutParams(layout);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) view.performClick();
                        return true;
                    default:
                        return false;
                }
            }
        });
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
                dp(58), dp(58), Gravity.BOTTOM | Gravity.END);
        layout.setMargins(0, 0, dp(20), dp(28));
        button.setLayoutParams(layout);
        return button;
    }

    private void loadChatPage() {
        if (!bridgeAvailable) {
            setStatus("Update Android System WebView to use the secure AI connection.");
        }
        webView.loadUrl(CHAT_URL);
    }

    private void injectChatObserver() {
        try (InputStream stream = getAssets().open("chat-observer.js");
             BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder source = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) source.append(line).append('\n');
            webView.evaluateJavascript(source.toString(), ignored ->
                    webView.evaluateJavascript("window.CSMChat && window.CSMChat.setEnabled("
                            + autoReplyEnabled + ")", null));
        } catch (Exception exception) {
            setStatus("Could not initialize chat support: " + exception.getMessage());
        }
    }

    private void handlePageMessage(WebMessageCompat message) {
        final JSONObject data;
        try {
            data = new JSONObject(message.getData());
        } catch (JSONException exception) {
            runOnUiThread(() -> setStatus("Chat page sent an invalid event."));
            return;
        }
        String type = data.optString("type");
        if ("status".equals(type)) {
            runOnUiThread(() -> setStatus(data.optString("message", "Chat status updated.")));
        } else if ("incoming".equals(type)) {
            handleIncoming(data);
        }
    }

    private void handleIncoming(JSONObject incoming) {
        if (!autoReplyEnabled || !bridgeAvailable) return;
        if (sessionToken.isEmpty() || System.currentTimeMillis() >= sessionExpiresAt) {
            sessionToken = "";
            runOnUiThread(() -> {
                autoReplyEnabled = false;
                setPageEnabled(false);
                setStatus("Worker session expired. Sign in again from the AI menu.");
            });
            return;
        }
        final String chatId = incoming.optString("chatId");
        final String messageId = incoming.optString("id");
        final String said = incoming.optString("said").trim();
        if (said.isEmpty() || messageId.isEmpty()) return;

        runOnUiThread(() -> setStatus("Incoming message detected. Asking your AI Worker…"));
        workerExecutor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", "cat");
                payload.put("source", "twostrangers");
                payload.put("sessionToken", sessionToken);
                payload.put("said", said.substring(0, Math.min(said.length(), 4000)));
                payload.put("firstAutoReply", false);
                JSONArray history = incoming.optJSONArray("history");
                payload.put("history", history == null ? new JSONArray() : safeHistory(history));
                JSONObject response = postWorker(workerUrl, payload);
                String reply = response.optString("reply").trim();
                if (reply.isEmpty()) throw new WorkerException("Worker returned an empty reply.");
                runOnUiThread(() -> applyReply(chatId, messageId, reply));
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    webView.evaluateJavascript("window.CSMChat && window.CSMChat.releaseBusy()", null);
                    String error = safeMessage(exception);
                    String normalizedError = error.toLowerCase(Locale.ROOT);
                    if (normalizedError.contains("session")
                            && (normalizedError.contains("invalid") || normalizedError.contains("expired"))) {
                        sessionToken = "";
                        autoReplyEnabled = false;
                        setPageEnabled(false);
                    }
                    setStatus("AI reply failed: " + error);
                });
            }
        });
    }

    private JSONArray safeHistory(JSONArray input) {
        JSONArray output = new JSONArray();
        int start = Math.max(0, input.length() - 14);
        for (int index = start; index < input.length(); index++) {
            JSONObject item = input.optJSONObject(index);
            if (item == null) continue;
            String text = item.optString("t").trim();
            if (text.isEmpty()) continue;
            JSONObject safe = new JSONObject();
            try {
                safe.put("r", "assistant".equals(item.optString("r")) ? "assistant" : "user");
                safe.put("t", text.substring(0, Math.min(text.length(), 600)));
                output.put(safe);
            } catch (JSONException ignored) {
                // The values above are JSON primitives and cannot fail to serialize.
            }
        }
        return output;
    }

    private void applyReply(String chatId, String messageId, String reply) {
        if (!autoReplyEnabled || !isAllowedSite(Uri.parse(webView.getUrl() == null ? "" : webView.getUrl()))) {
            setStatus("Auto Reply was turned off before the reply was ready.");
            return;
        }
        String script = "window.CSMChat && window.CSMChat.applyReply("
                + JSONObject.quote(chatId) + ","
                + JSONObject.quote(messageId) + ","
                + JSONObject.quote(reply.substring(0, Math.min(reply.length(), maxReplyLength))) + ","
                + autoSendEnabled + "," + slowTypingEnabled + ","
                + replyDelayMs + "," + typingSpeedMs + ")";
        webView.evaluateJavascript(script, null);
        setStatus("AI reply received. Preparing it in the chat…");
    }

    private JSONObject postWorker(String endpoint, JSONObject payload) throws Exception {
        URL url = new URL(endpoint);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(false);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        try {
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int status = connection.getResponseCode();
            InputStream responseStream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            StringBuilder responseBody = new StringBuilder();
            if (responseStream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(responseStream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) responseBody.append(line);
                }
            }
            JSONObject result;
            try {
                result = new JSONObject(responseBody.toString());
            } catch (JSONException exception) {
                throw new WorkerException("Worker returned an invalid response (HTTP " + status + ").");
            }
            if (status < 200 || status >= 300) {
                throw new WorkerException(result.optString("error", "Worker returned HTTP " + status + "."));
            }
            if (result.has("error")) throw new WorkerException(result.optString("error"));
            return result;
        } finally {
            connection.disconnect();
        }
    }

    private void showSettings() {
        if (settingsDialog != null && settingsDialog.isShowing()) return;
        Dialog dialog = new Dialog(this);
        settingsDialog = dialog;
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(22), dp(12), dp(22), dp(24));
        sheet.setBackground(background(Color.WHITE, dp(28), 0));

        View handle = new View(this);
        handle.setBackground(background(0xFFD8D6E2, dp(4), 0));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(38), dp(5));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(16);
        sheet.addView(handle, handleParams);

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView headingTitle = text("Your AI companion", 21, 0xFF17152B, true);
        heading.addView(headingTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = text("✕", 18, 0xFF69677A, true);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(view -> dialog.dismiss());
        heading.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        sheet.addView(heading);
        View dragHandle = heading;
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            private float initialX;
            private float initialY;
            private int windowX;
            private int windowY;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                Window current = dialog.getWindow();
                if (current == null) return false;
                android.view.WindowManager.LayoutParams params = current.getAttributes();
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    initialX = event.getRawX();
                    initialY = event.getRawY();
                    windowX = params.x;
                    windowY = params.y;
                    return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    params.x = windowX + Math.round(event.getRawX() - initialX);
                    params.y = windowY + Math.round(event.getRawY() - initialY);
                    current.setAttributes(params);
                    return true;
                }
                return event.getActionMasked() == MotionEvent.ACTION_UP;
            }
        });
        TextView intro = text("Open the chat here, connect your Worker, and choose how replies are handled.",
                13, 0xFF77758B, false);
        intro.setPadding(0, dp(5), 0, dp(16));
        sheet.addView(intro);

        dialogStatusView = text(statusView.getText().toString(), 13, 0xFF4E3DB2, true);
        dialogStatusView.setPadding(dp(13), dp(12), dp(13), dp(12));
        dialogStatusView.setBackground(background(0xFFF2F0FF, dp(15), 0));
        sheet.addView(dialogStatusView);

        Switch autoReply = addSwitch(sheet, "Auto Reply", "Only new incoming messages are handled.",
                autoReplyEnabled);
        autoReply.setOnCheckedChangeListener((button, checked) -> {
            if (checked && !hasSession()) {
                button.setChecked(false);
                setStatus("Sign in to your Worker before turning on Auto Reply.");
                return;
            }
            if (checked && !bridgeAvailable) {
                button.setChecked(false);
                setStatus("Update Android System WebView to enable the secure chat bridge.");
                return;
            }
            if (checked && !isAllowedSite(Uri.parse(webView.getUrl() == null ? "" : webView.getUrl()))) {
                button.setChecked(false);
                setStatus("Open a supported chat site before turning on Auto Reply.");
                return;
            }
            autoReplyEnabled = checked;
            setPageEnabled(checked);
            setStatus(checked ? "Auto Reply is on for new incoming messages."
                    : "Auto Reply is off.");
        });

        Switch autoSend = addSwitch(sheet, "Send replies automatically",
                "Off means you review and press Send yourself.", autoSendEnabled);
        autoSend.setOnCheckedChangeListener((button, checked) -> {
            autoSendEnabled = checked;
            preferences.edit().putBoolean(KEY_AUTO_SEND, checked).apply();
        });

        Switch slowTyping = addSwitch(sheet, "Typing animation",
                "Show the reply being entered in the message box.", slowTypingEnabled);
        slowTyping.setOnCheckedChangeListener((button, checked) -> {
            slowTypingEnabled = checked;
            preferences.edit().putBoolean(KEY_SLOW_TYPING, checked).apply();
        });

        addSlider(sheet, "Reply start delay", "ms", replyDelayMs / 100,
                progress -> {
                    replyDelayMs = progress * 100;
                    preferences.edit().putInt(KEY_REPLY_DELAY, replyDelayMs).apply();
                }, 50);
        addSlider(sheet, "Typing speed (fast → slow)", "ms / character",
                Math.max(0, (typingSpeedMs - 25) / 5),
                progress -> {
                    typingSpeedMs = 25 + progress * 5;
                    preferences.edit().putInt(KEY_TYPING_SPEED_MS, typingSpeedMs).apply();
                }, 195);
        addSlider(sheet, "Maximum reply length", "characters",
                Math.max(0, (maxReplyLength - 100) / 25),
                progress -> {
                    maxReplyLength = 100 + progress * 25;
                    preferences.edit().putInt(KEY_MAX_REPLY_LENGTH, maxReplyLength).apply();
                }, 16);

        TextView workerLabel = text("AI WORKER", 11, 0xFF77758B, true);
        workerLabel.setPadding(0, dp(17), 0, dp(8));
        sheet.addView(workerLabel);
        EditText endpoint = input("https://your-worker.workers.dev", false);
        endpoint.setText(workerUrl);
        sheet.addView(endpoint, matchWidth(dp(52)));
        EditText password = input("Worker access password", true);
        LinearLayout.LayoutParams passwordParams = matchWidth(dp(52));
        passwordParams.topMargin = dp(9);
        sheet.addView(password, passwordParams);

        Button connect = actionButton(hasSession() ? "Reconnect Worker" : "Connect Worker", true);
        LinearLayout.LayoutParams connectParams = matchWidth(dp(50));
        connectParams.topMargin = dp(12);
        sheet.addView(connect, connectParams);
        connect.setOnClickListener(view -> connectWorker(endpoint.getText().toString(),
                password.getText().toString(), connect, password));

        Button test = actionButton("Test Worker reply", false);
        LinearLayout.LayoutParams testParams = matchWidth(dp(48));
        testParams.topMargin = dp(8);
        sheet.addView(test, testParams);
        test.setOnClickListener(view -> testWorker());

        Button openSite = actionButton("Open / reload chat site", false);
        LinearLayout.LayoutParams siteParams = matchWidth(dp(48));
        siteParams.topMargin = dp(9);
        sheet.addView(openSite, siteParams);
        openSite.setOnClickListener(view -> {
            webView.loadUrl(CHAT_URL);
            dialog.dismiss();
        });

        TextView footer = text("Your password is used only to sign in. The session stays in memory and is cleared when the app closes.",
                11, 0xFF89879A, false);
        footer.setPadding(0, dp(15), 0, 0);
        sheet.addView(footer);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(sheet);
        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.35f);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setLayout(Math.min(dp(380), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.82f));
            window.setGravity(Gravity.CENTER);
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        window = dialog.getWindow();
        if (window != null) {
            window.setLayout(Math.min(dp(380), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.82f));
        }
    }

    private void minimizeToFloatingWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            pendingOverlayLaunch = true;
            suppressAutoFloat = true;
            setStatus("Allow Display over other apps to use the floating window.");
            Intent permissionIntent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(permissionIntent, 401);
            return;
        }
        startFloatingService();
        suppressAutoFloat = true;
        moveTaskToBack(true);
    }

    private void startFloatingService() {
        pendingOverlayLaunch = false;
        Intent service = new Intent(this, FloatingChatService.class);
        if (hasSession()) {
            service.putExtra("worker_session_token", sessionToken);
            service.putExtra("worker_session_expiry", sessionExpiresAt);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
        else startService(service);
        setStatus("Floating chat window opened. Drag its title bar to move it.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 401 && pendingOverlayLaunch) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                startFloatingService();
                moveTaskToBack(true);
            } else {
                pendingOverlayLaunch = false;
                suppressAutoFloat = false;
                setStatus("Floating window permission was not granted.");
            }
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (suppressAutoFloat || pendingOverlayLaunch || webView == null
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this))) {
            return;
        }
        String currentUrl = webView.getUrl();
        if (currentUrl != null && isAllowedSite(Uri.parse(currentUrl))) {
            startFloatingService();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        suppressAutoFloat = false;
        if (preferences != null) {
            replyDelayMs = preferences.getInt(KEY_REPLY_DELAY, DEFAULT_REPLY_DELAY_MS);
            maxReplyLength = preferences.getInt(KEY_MAX_REPLY_LENGTH, DEFAULT_MAX_REPLY_LENGTH);
            typingSpeedMs = preferences.getInt(KEY_TYPING_SPEED_MS, DEFAULT_TYPING_SPEED_MS);
        }
    }

    private void showAbout() {
        Dialog dialog = new Dialog(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(22), dp(24), dp(24));
        panel.setBackground(background(Color.WHITE, dp(24), 0));

        TextView heading = text("About CSM AI Chat", 21, 0xFF17152B, true);
        panel.addView(heading);
        TextView credit = text("Built by dearsamiya", 15, 0xFF514493, true);
        credit.setPadding(0, dp(10), 0, dp(8));
        panel.addView(credit);
        TextView details = text("A mobile chat companion with a movable floating browser window and AI reply controls.",
                14, 0xFF77758B, false);
        panel.addView(details);

        Button profile = actionButton("Developer profile · GitHub", false);
        LinearLayout.LayoutParams profileParams = matchWidth(dp(48));
        profileParams.topMargin = dp(18);
        panel.addView(profile, profileParams);
        profile.setOnClickListener(view -> openExternal("https://github.com/dearsamiya"));

        Button source = actionButton("Project and contact · GitHub", false);
        LinearLayout.LayoutParams sourceParams = matchWidth(dp(48));
        sourceParams.topMargin = dp(8);
        panel.addView(source, sourceParams);
        source.setOnClickListener(view -> openExternal("https://github.com/dearsamiya/my-chat-ai"));

        Button close = actionButton("Close", true);
        LinearLayout.LayoutParams closeParams = matchWidth(dp(48));
        closeParams.topMargin = dp(8);
        panel.addView(close, closeParams);
        close.setOnClickListener(view -> dialog.dismiss());

        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.CENTER);
        }
        dialog.show();
        window = dialog.getWindow();
        if (window != null) {
            window.setLayout(Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void openExternal(String url) {
        try {
            suppressAutoFloat = true;
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException exception) {
            setStatus("Could not open the link on this device.");
        }
    }

    private void connectWorker(String inputUrl, String password, Button button, EditText passwordInput) {
        final String normalized = normalizeWorkerUrl(inputUrl);
        if (normalized == null) {
            setStatus("Enter a valid HTTPS *.workers.dev URL.");
            return;
        }
        if (password == null || password.isEmpty()) {
            setStatus("Enter your Worker access password.");
            return;
        }
        button.setEnabled(false);
        button.setText("Connecting…");
        setStatus("Signing in to your AI Worker…");
        workerExecutor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", "login");
                payload.put("password", password);
                JSONObject result = postWorker(normalized, payload);
                String token = result.optString("sessionToken");
                long expiresIn = result.optLong("expiresIn");
                if (token.isEmpty() || expiresIn <= 0) {
                    throw new WorkerException("Worker did not return a valid login session.");
                }
                sessionToken = token;
                sessionExpiresAt = System.currentTimeMillis() + expiresIn * 1000;
                workerUrl = normalized;
                preferences.edit().putString(KEY_WORKER_URL, normalized).apply();
                runOnUiThread(() -> {
                    passwordInput.setText("");
                    button.setText("Worker connected");
                    button.setEnabled(true);
                    setStatus("Worker connected. Turn on Auto Reply when you're ready.");
                });
            } catch (Exception exception) {
                runOnUiThread(() -> {
                    button.setText("Connect Worker");
                    button.setEnabled(true);
                    setStatus("Worker sign-in failed: " + safeMessage(exception));
                });
            }
        });
    }

    private void testWorker() {
        if (!hasSession()) {
            setStatus("Connect your Worker first.");
            return;
        }
        workerExecutor.execute(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("type", "cat");
                payload.put("source", "twostrangers");
                payload.put("sessionToken", sessionToken);
                payload.put("history", new JSONArray());
                payload.put("firstAutoReply", false);
                payload.put("said", "Hi");
                JSONObject result = postWorker(workerUrl, payload);
                String reply = result.optString("reply").trim();
                if (reply.isEmpty()) throw new WorkerException("Worker returned an empty reply.");
                runOnUiThread(() -> setStatus("Worker test succeeded: " + reply));
            } catch (Exception exception) {
                runOnUiThread(() -> setStatus("Worker test failed: " + safeMessage(exception)));
            }
        });
    }

    private void setPageEnabled(boolean enabled) {
        if (webView == null) return;
        webView.evaluateJavascript("window.CSMChat && window.CSMChat.setEnabled(" + enabled + ")", null);
    }

    private boolean hasSession() {
        return !sessionToken.isEmpty() && System.currentTimeMillis() < sessionExpiresAt;
    }

    private void setStatus(String value) {
        if (statusView != null) statusView.setText(value);
        if (dialogStatusView != null) dialogStatusView.setText(value);
    }

    private boolean isAllowedOrigin(Uri uri) {
        return uri != null && "https".equals(uri.getScheme())
                && ALLOWED_ORIGINS.contains("https://" + uri.getHost());
    }

    private boolean isAllowedSite(Uri uri) {
        if (uri == null || !"https".equals(uri.getScheme())) return false;
        for (String host : ALLOWED_HOSTS) {
            if (host.equalsIgnoreCase(uri.getHost())) return true;
        }
        return false;
    }

    private String normalizeWorkerUrl(String value) {
        try {
            Uri uri = Uri.parse(value.trim());
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null
                    || !host.toLowerCase().endsWith(".workers.dev")
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))) {
                return null;
            }
            return "https://" + host.toLowerCase();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private Switch addSwitch(LinearLayout parent, String title, String detail, boolean checked) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(10), dp(10));
        row.setBackground(background(0xFFF8F7FC, dp(16), 0));
        LinearLayout.LayoutParams rowParams = matchWidth(-2);
        rowParams.topMargin = dp(9);
        parent.addView(row, rowParams);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView main = text(title, 14, 0xFF26243B, true);
        TextView sub = text(detail, 11, 0xFF858397, false);
        sub.setPadding(0, dp(3), 0, 0);
        labels.addView(main);
        labels.addView(sub);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch control = new Switch(this);
        control.setChecked(checked);
        row.addView(control);
        row.setOnClickListener(view -> control.setChecked(!control.isChecked()));
        return control;
    }

    private void addSlider(LinearLayout parent, String title, String unit, int initialProgress,
                           java.util.function.IntConsumer onChange, int max) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(10), dp(14), dp(8));
        panel.setBackground(background(0xFFF8F7FC, dp(16), 0));
        LinearLayout.LayoutParams panelParams = matchWidth(-2);
        panelParams.topMargin = dp(9);
        parent.addView(panel, panelParams);

        LinearLayout labels = new LinearLayout(this);
        labels.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(title, 14, 0xFF26243B, true);
        TextView value = text("", 12, 0xFF7158E2, true);
        labels.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        labels.addView(value);
        panel.addView(labels);

        SeekBar slider = new SeekBar(this);
        slider.setMax(max);
        slider.setProgress(Math.max(0, Math.min(max, initialProgress)));
        panel.addView(slider);
        Runnable updateValue = () -> {
            int amount;
            if (title.startsWith("Reply start")) {
                amount = slider.getProgress() * 100;
            } else if (title.startsWith("Typing speed")) {
                amount = 25 + slider.getProgress() * 5;
            } else {
                amount = 100 + slider.getProgress() * 25;
            }
            value.setText(amount + " " + unit);
        };
        updateValue.run();
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateValue.run();
                if (fromUser) onChange.accept(progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) { }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) { }
        });
    }

    private EditText input(String hint, boolean isPassword) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setTextSize(14);
        edit.setHint(hint);
        edit.setPadding(dp(14), 0, dp(14), 0);
        edit.setTextColor(0xFF26243B);
        edit.setHintTextColor(0xFF9997A8);
        edit.setBackground(background(0xFFF8F7FC, dp(14), 0));
        if (isPassword) {
            edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            edit.setText(workerUrl);
        }
        return edit;
    }

    private Button actionButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(primary ? Color.WHITE : 0xFF514493);
        button.setBackground(background(primary ? 0xFF7158E2 : 0xFFF0EFF8, dp(15), 0));
        return button;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable background(int color, int radius, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (strokeColor != 0) drawable.setStroke(dp(1), strokeColor);
        return drawable;
    }

    private LinearLayout.LayoutParams matchWidth(int height) {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.trim().isEmpty() ? "Unknown network error." : message;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else minimizeToFloatingWindow();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        workerExecutor.shutdownNow();
        sessionToken = "";
        super.onDestroy();
    }

    private static final class WorkerException extends Exception {
        WorkerException(String message) {
            super(message);
        }
    }
}
