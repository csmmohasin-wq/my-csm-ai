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

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.functions.HttpsCallableOptions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final String CHAT_URL = "https://twostrangers.bd/";
    private static final String PREFS = "csm_ai_settings";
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

    private SharedPreferences preferences;
    private FirebaseAuth firebaseAuth;
    private GoogleSignInClient googleSignInClient;
    private ListenerRegistration accountListener;
    private ListenerRegistration creditRequestListener;
    private FrameLayout root;
    private WebView webView;
    private TextView statusView;
    private TextView dialogStatusView;
    private TextView siteView;
    private TextView creditsView;
    private Button requestCreditsButton;
    private Dialog settingsDialog;
    private int creditBalance;
    private boolean creditRequestPending;
    private String userRole = "user";
    private String userEmail = "";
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
        autoSendEnabled = preferences.getBoolean(KEY_AUTO_SEND, false);
        slowTypingEnabled = preferences.getBoolean(KEY_SLOW_TYPING, true);
        replyDelayMs = preferences.getInt(KEY_REPLY_DELAY, DEFAULT_REPLY_DELAY_MS);
        maxReplyLength = preferences.getInt(KEY_MAX_REPLY_LENGTH, DEFAULT_MAX_REPLY_LENGTH);
        typingSpeedMs = preferences.getInt(KEY_TYPING_SPEED_MS, DEFAULT_TYPING_SPEED_MS);
        if (!FirebaseBackend.initialize(this)
                || BuildConfig.GOOGLE_WEB_CLIENT_ID.isEmpty()) {
            showFirebaseSetupMessage();
            return;
        }
        firebaseAuth = FirebaseAuth.getInstance();
        GoogleSignInOptions signInOptions = new GoogleSignInOptions.Builder(
                GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail()
                .requestIdToken(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                .build();
        googleSignInClient = GoogleSignIn.getClient(this, signInOptions);
        if (firebaseAuth.getCurrentUser() == null) showSignInScreen();
        else loadAccount();
    }

    private void showFirebaseSetupMessage() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(28), dp(28), dp(28), dp(28));
        panel.addView(text("Firebase setup required", 22, 0xFF17152B, true));
        TextView details = text("Add the Firebase Android app values and Google Web client ID to the GitHub Actions secrets, then build the APK again.",
                14, 0xFF77758B, false);
        details.setGravity(Gravity.CENTER);
        details.setPadding(0, dp(12), 0, 0);
        panel.addView(details);
        setContentView(panel);
    }

    private void showSignInScreen() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(28), dp(28), dp(28), dp(28));
        panel.addView(text("CSM AI Chat", 26, 0xFF17152B, true));
        TextView message = text("Sign in with Google to use your AI credits.", 15, 0xFF77758B, false);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, dp(10), 0, dp(20));
        panel.addView(message);
        Button signIn = actionButton("Sign in with Google", true);
        panel.addView(signIn, matchWidth(dp(52)));
        signIn.setOnClickListener(view -> {
            Intent intent = googleSignInClient.getSignInIntent();
            startActivityForResult(intent, 902);
        });
        Button retry = actionButton("Retry account connection", false);
        LinearLayout.LayoutParams retryParams = matchWidth(dp(48));
        retryParams.topMargin = dp(10);
        panel.addView(retry, retryParams);
        retry.setOnClickListener(view -> loadAccount());
        setContentView(panel);
    }

    private void loadAccount() {
        if (firebaseAuth == null || firebaseAuth.getCurrentUser() == null) {
            showSignInScreen();
            return;
        }
        setContentView(text("Connecting to your Firebase account…", 16, 0xFF514493, true));
        FirebaseBackend.functions().getHttpsCallable("getAccount").call(new HashMap<>())
                .addOnSuccessListener(result -> {
                    Map<?, ?> profile = (Map<?, ?>) result.getData();
                    if (!Boolean.TRUE.equals(profile.get("enabled"))) {
                        showDisabledAccount();
                        return;
                    }
                    userEmail = String.valueOf(profile.get("email"));
                    userRole = String.valueOf(profile.get("role"));
                    Object credits = profile.get("credits");
                    creditBalance = credits instanceof Number ? ((Number) credits).intValue() : 0;
                    Object creditRequest = profile.get("creditRequest");
                    creditRequestPending = creditRequest instanceof Map
                            && "pending".equals(((Map<?, ?>) creditRequest).get("status"));
                    listenForAccountChanges();
                    buildBrowser();
                    loadChatPage();
                    if (getIntent().getBooleanExtra("open_controls", false)) {
                        getIntent().removeExtra("open_controls");
                        showSettings();
                    }
                })
                .addOnFailureListener(error -> {
                    showSignInScreen();
                    android.widget.Toast.makeText(this,
                            "Account connection failed: " + safeMessage(error),
                            android.widget.Toast.LENGTH_LONG).show();
                });
    }

    private void showDisabledAccount() {
        autoReplyEnabled = false;
        setPageEnabled(false);
        destroyBrowser();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(28), dp(28), dp(28), dp(28));
        panel.addView(text("Account disabled", 22, 0xFFB3261E, true));
        panel.addView(text("Contact the app admin if you think this is a mistake.",
                14, 0xFF77758B, false));
        Button signOut = actionButton("Sign out", false);
        panel.addView(signOut, matchWidth(dp(48)));
        signOut.setOnClickListener(view -> signOut());
        setContentView(panel);
    }

    private void signOut() {
        stopService(new Intent(this, FloatingChatService.class));
        destroyBrowser();
        if (accountListener != null) {
            accountListener.remove();
            accountListener = null;
        }
        if (creditRequestListener != null) {
            creditRequestListener.remove();
            creditRequestListener = null;
        }
        if (firebaseAuth != null) firebaseAuth.signOut();
        if (googleSignInClient != null) googleSignInClient.signOut();
        autoReplyEnabled = false;
        showSignInScreen();
    }

    private void destroyBrowser() {
        if (settingsDialog != null && settingsDialog.isShowing()) settingsDialog.dismiss();
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        root = null;
        statusView = null;
        dialogStatusView = null;
        siteView = null;
        creditsView = null;
        requestCreditsButton = null;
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
        if (firebaseAuth == null || firebaseAuth.getCurrentUser() == null) {
            runOnUiThread(() -> {
                autoReplyEnabled = false;
                setPageEnabled(false);
                setStatus("Sign in with Google to use AI replies.");
            });
            return;
        }
        if (creditBalance <= 0) {
            runOnUiThread(() -> {
                autoReplyEnabled = false;
                setPageEnabled(false);
                setStatus("No credits remain. Request more credits from admin.");
            });
            return;
        }
        final String chatId = incoming.optString("chatId");
        final String messageId = incoming.optString("id");
        final String said = incoming.optString("said").trim();
        if (said.isEmpty() || messageId.isEmpty()) return;

        setStatus("Incoming message detected. Asking your AI…");
        Map<String, Object> payload = new HashMap<>();
        payload.put("said", said.substring(0, Math.min(said.length(), 4000)));
        payload.put("history", safeHistoryList(incoming.optJSONArray("history")));
        payload.put("maxReplyChars", Math.min(maxReplyLength, 1000));
        FirebaseBackend.functions().getHttpsCallable("generateReply",
                new HttpsCallableOptions.Builder().setTimeout(120_000).build()).call(payload)
                .addOnSuccessListener(result -> {
                    Map<?, ?> response = (Map<?, ?>) result.getData();
                    String reply = String.valueOf(response.get("reply")).trim();
                    creditBalance = ((Number) response.get("remainingCredits")).intValue();
                    if (creditsView != null) {
                        creditsView.setText(userEmail + " · " + creditBalance + " app credits");
                    }
                    updateCreditRequestButton();
                    if (reply.isEmpty()) {
                        webView.evaluateJavascript("window.CSMChat && window.CSMChat.releaseBusy()", null);
                        setStatus("AI returned an empty reply.");
                        return;
                    }
                    applyReply(chatId, messageId, reply);
                })
                .addOnFailureListener(error -> {
                    webView.evaluateJavascript("window.CSMChat && window.CSMChat.releaseBusy()", null);
                    setStatus("AI reply failed: " + safeMessage(error));
                    refreshAccount();
                });
    }

    private List<Map<String, String>> safeHistoryList(JSONArray input) {
        List<Map<String, String>> output = new ArrayList<>();
        if (input == null) return output;
        int start = Math.max(0, input.length() - 14);
        for (int index = start; index < input.length(); index++) {
            JSONObject item = input.optJSONObject(index);
            if (item == null) continue;
            String value = item.optString("t").trim();
            if (value.isEmpty()) continue;
            Map<String, String> entry = new HashMap<>();
            entry.put("r", "assistant".equals(item.optString("r")) ? "assistant" : "user");
            entry.put("t", value.substring(0, Math.min(value.length(), 600)));
            output.add(entry);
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
        TextView intro = text("Use your Firebase account and remaining app credits to control AI replies.",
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
                setStatus("Sign in and make sure you have credits before turning on Auto Reply.");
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

        TextView account = text(userEmail + " · " + creditBalance + " app credits",
                13, 0xFF514493, true);
        account.setPadding(0, dp(16), 0, dp(4));
        sheet.addView(account);
        creditsView = account;

        Button requestCredits = actionButton("Request 1,000 credits", creditBalance <= 0);
        LinearLayout.LayoutParams requestParams = matchWidth(dp(48));
        requestParams.topMargin = dp(8);
        sheet.addView(requestCredits, requestParams);
        requestCredits.setEnabled(creditBalance <= 0);
        requestCreditsButton = requestCredits;
        updateCreditRequestButton();
        if ("admin".equals(userRole)) requestCredits.setVisibility(View.GONE);
        requestCredits.setOnClickListener(view -> requestCredits());

        if ("admin".equals(userRole)) {
            Button admin = actionButton("Admin panel", true);
            LinearLayout.LayoutParams adminParams = matchWidth(dp(48));
            adminParams.topMargin = dp(8);
            sheet.addView(admin, adminParams);
            admin.setOnClickListener(view -> showAdminPanel());
        }

        Button signOutButton = actionButton("Sign out · " + userEmail, false);
        LinearLayout.LayoutParams signOutParams = matchWidth(dp(48));
        signOutParams.topMargin = dp(8);
        sheet.addView(signOutButton, signOutParams);
        signOutButton.setOnClickListener(view -> {
            dialog.dismiss();
            signOut();
        });

        Button openSite = actionButton("Open / reload chat site", false);
        LinearLayout.LayoutParams siteParams = matchWidth(dp(48));
        siteParams.topMargin = dp(9);
        sheet.addView(openSite, siteParams);
        openSite.setOnClickListener(view -> {
            webView.loadUrl(CHAT_URL);
            dialog.dismiss();
        });

        TextView footer = text("Worker credentials stay on the Firebase backend. Recent chat context is sent there only when an AI reply is requested.",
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

    private void requestCredits() {
        FirebaseBackend.functions().getHttpsCallable("requestCredits").call(new HashMap<>())
                .addOnSuccessListener(result -> {
                    creditRequestPending = true;
                    updateCreditRequestButton();
                    setStatus("Credit request sent to admin for review.");
                })
                .addOnFailureListener(error -> setStatus("Could not request credits: " + safeMessage(error)));
    }

    private void refreshAccount() {
        FirebaseBackend.functions().getHttpsCallable("getAccount").call(new HashMap<>())
                .addOnSuccessListener(result -> {
                    Map<?, ?> profile = (Map<?, ?>) result.getData();
                    if (!Boolean.TRUE.equals(profile.get("enabled"))) {
                        autoReplyEnabled = false;
                        showDisabledAccount();
                        return;
                    }
                    creditBalance = ((Number) profile.get("credits")).intValue();
                    if (creditsView != null) {
                        creditsView.setText(userEmail + " · " + creditBalance + " app credits");
                    }
                    updateCreditRequestButton();
                });
    }

    private void listenForAccountChanges() {
        if (accountListener != null || firebaseAuth == null
                || firebaseAuth.getCurrentUser() == null) return;
        String uid = firebaseAuth.getCurrentUser().getUid();
        accountListener = FirebaseFirestore.getInstance().collection("users").document(uid)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null || snapshot == null || !snapshot.exists()) return;
                    if (Boolean.FALSE.equals(snapshot.getBoolean("enabled"))) {
                        autoReplyEnabled = false;
                        showDisabledAccount();
                        return;
                    }
                    Long credits = snapshot.getLong("credits");
                    creditBalance = credits == null ? 0 : credits.intValue();
                    if (creditsView != null) {
                        creditsView.setText(userEmail + " · " + creditBalance + " app credits");
                    }
                    updateCreditRequestButton();
                });
        creditRequestListener = FirebaseFirestore.getInstance().collection("creditRequests").document(uid)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) return;
                    creditRequestPending = snapshot != null && snapshot.exists()
                            && "pending".equals(snapshot.getString("status"));
                    updateCreditRequestButton();
                });
    }

    private void updateCreditRequestButton() {
        if (requestCreditsButton == null) return;
        boolean canRequest = creditBalance <= 0 && !creditRequestPending;
        requestCreditsButton.setEnabled(canRequest);
        requestCreditsButton.setText(creditBalance > 0 ? "Credit request available at zero balance"
                : creditRequestPending ? "Credit request pending admin approval" : "Request 1,000 credits");
    }

    private void showAdminPanel() {
        Dialog dialog = new Dialog(this);
        dialog.setContentView(text("Loading admin dashboard…", 15, 0xFF514493, true));
        dialog.show();
        FirebaseBackend.functions().getHttpsCallable("adminDashboard").call(new HashMap<>())
                .addOnSuccessListener(result -> {
                    Map<?, ?> dashboard = (Map<?, ?>) result.getData();
                    renderAdminDashboard(dialog, dashboard);
                })
                .addOnFailureListener(error -> {
                    dialog.dismiss();
                    setStatus("Could not load admin dashboard: " + safeMessage(error));
                });
    }

    private void renderAdminDashboard(Dialog dialog, Map<?, ?> dashboard) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(18));
        panel.setBackground(background(Color.WHITE, dp(22), 0));
        panel.addView(text("Admin panel", 22, 0xFF17152B, true));

        Switch autoGrant = new Switch(this);
        autoGrant.setText("Automatically give new users 1,000 credits");
        autoGrant.setChecked(Boolean.TRUE.equals(dashboard.get("autoGrantInitialCredits")));
        panel.addView(autoGrant);
        autoGrant.setOnCheckedChangeListener((button, enabled) -> {
            Map<String, Object> data = new HashMap<>();
            data.put("action", "setAutoGrant");
            data.put("enabled", enabled);
            callAdminAction(data, ignored -> setStatus(enabled
                    ? "Automatic initial credits are on." : "Automatic initial credits are off."));
        });

        addAdminSection(panel, "Admin account");
        addAdminUserRow(panel, userEmail, creditBalance + " app credits",
                "Adjust balance", () -> {
                    dialog.dismiss();
                    promptCreditAdjustment(firebaseAuth.getCurrentUser().getUid(), userEmail);
                }, "Refresh", () -> {
                    dialog.dismiss();
                    showAdminPanel();
                });

        addAdminSection(panel, "Pending credit requests");
        List<?> requests = dashboard.get("requests") instanceof List
                ? (List<?>) dashboard.get("requests") : new ArrayList<>();
        if (requests.isEmpty()) panel.addView(text("No pending requests.", 13, 0xFF77758B, false));
        for (Object item : requests) {
            if (!(item instanceof Map)) continue;
            Map<?, ?> creditRequest = (Map<?, ?>) item;
            String uid = String.valueOf(creditRequest.get("uid"));
            String email = String.valueOf(creditRequest.get("email"));
            addAdminUserRow(panel, email, "Credit request", "Approve", () -> {
                Map<String, Object> action = adminUserAction("approveRequest", uid);
                callAdminAction(action, ignored -> {
                    dialog.dismiss();
                    showAdminPanel();
                });
            }, "Reject", () -> {
                Map<String, Object> action = adminUserAction("rejectRequest", uid);
                callAdminAction(action, ignored -> {
                    dialog.dismiss();
                    showAdminPanel();
                });
            });
        }

        addAdminSection(panel, "Users");
        List<?> users = dashboard.get("users") instanceof List
                ? (List<?>) dashboard.get("users") : new ArrayList<>();
        for (Object item : users) {
            if (!(item instanceof Map)) continue;
            Map<?, ?> profile = (Map<?, ?>) item;
            if ("admin".equals(profile.get("role"))) continue;
            String uid = String.valueOf(profile.get("uid"));
            String email = String.valueOf(profile.get("email"));
            int credits = profile.get("credits") instanceof Number
                    ? ((Number) profile.get("credits")).intValue() : 0;
            boolean enabled = !Boolean.FALSE.equals(profile.get("enabled"));
            addAdminUserRow(panel, email, credits + " credits · "
                            + (enabled ? "enabled" : "disabled"),
                    enabled ? "Disable" : "Enable", () -> {
                        Map<String, Object> action = adminUserAction("setEnabled", uid);
                        action.put("enabled", !enabled);
                        callAdminAction(action, ignored -> {
                            dialog.dismiss();
                            showAdminPanel();
                        });
                    }, "Adjust", () -> {
                        dialog.dismiss();
                        promptCreditAdjustment(uid, email);
                    });
        }

        addAdminSection(panel, "Recent activity");
        List<?> usage = dashboard.get("usage") instanceof List
                ? (List<?>) dashboard.get("usage") : new ArrayList<>();
        for (Object item : usage) {
            if (!(item instanceof Map)) continue;
            Map<?, ?> entry = (Map<?, ?>) item;
            Object detailsValue = entry.get("details");
            String details = detailsValue instanceof Map
                    ? " · " + ((Map<?, ?>) detailsValue).toString() : "";
            String summary;
            if (entry.containsKey("creditsUsed")) {
                summary = String.valueOf(entry.get("creditsUsed")) + " credits · "
                        + String.valueOf(entry.get("status")) + " · "
                        + String.valueOf(entry.get("inputChars")) + " input chars";
            } else {
                summary = String.valueOf(entry.get("action")) + details;
            }
            panel.addView(text(String.valueOf(entry.get("email")) + " · " + summary,
                    11, 0xFF77758B, false));
        }

        Button close = actionButton("Close", false);
        LinearLayout.LayoutParams closeParams = matchWidth(dp(46));
        closeParams.topMargin = dp(12);
        panel.addView(close, closeParams);
        close.setOnClickListener(view -> dialog.dismiss());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(24)),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.85f));
        }
    }

    private void addAdminSection(LinearLayout panel, String title) {
        TextView heading = text(title, 15, 0xFF514493, true);
        heading.setPadding(0, dp(14), 0, dp(6));
        panel.addView(heading);
    }

    private void addAdminUserRow(LinearLayout panel, String title, String detail,
                                 String firstAction, Runnable firstClick,
                                 String secondAction, Runnable secondClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(background(0xFFF8F7FC, dp(12), 0));
        LinearLayout.LayoutParams params = matchWidth(-2);
        params.topMargin = dp(5);
        panel.addView(row, params);
        row.addView(text(title, 12, 0xFF26243B, true));
        row.addView(text(detail, 11, 0xFF77758B, false));
        LinearLayout actions = new LinearLayout(this);
        Button first = actionButton(firstAction, true);
        Button second = actionButton(secondAction, false);
        actions.addView(first, new LinearLayout.LayoutParams(0, dp(42), 1));
        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        secondParams.leftMargin = dp(6);
        actions.addView(second, secondParams);
        row.addView(actions);
        first.setOnClickListener(view -> firstClick.run());
        second.setOnClickListener(view -> secondClick.run());
    }

    private Map<String, Object> adminUserAction(String action, String uid) {
        Map<String, Object> data = new HashMap<>();
        data.put("action", action);
        data.put("targetUid", uid);
        return data;
    }

    private void promptCreditAdjustment(String uid, String email) {
        EditText amount = input("Signed amount, e.g. 500 or -200", false);
        amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        new android.app.AlertDialog.Builder(this)
                .setTitle("Adjust credits for " + email)
                .setView(amount)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dialog, which) -> {
                    try {
                        int adjustment = Integer.parseInt(amount.getText().toString().trim());
                        Map<String, Object> action = adminUserAction("adjustCredits", uid);
                        action.put("amount", adjustment);
                        callAdminAction(action, ignored -> showAdminPanel());
                    } catch (NumberFormatException error) {
                        setStatus("Enter a valid whole-number credit adjustment.");
                    }
                })
                .show();
    }

    private void callAdminAction(Map<String, Object> data, Consumer<Object> onSuccess) {
        FirebaseBackend.functions().getHttpsCallable("adminAction").call(data)
                .addOnSuccessListener(result -> onSuccess.accept(result.getData()))
                .addOnFailureListener(error ->
                        setStatus("Admin action failed: " + safeMessage(error)));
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
        else startService(service);
        setStatus("Floating chat window opened. Drag its title bar to move it.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 902) {
            if (resultCode != RESULT_OK) {
                setContentView(text("Google sign-in was cancelled.", 14, 0xFF77758B, false));
                showSignInScreen();
                return;
            }

            try {
                String idToken = GoogleSignIn.getSignedInAccountFromIntent(data)
                        .getResult(ApiException.class).getIdToken();
                AuthCredential credential = GoogleAuthProvider.getCredential(idToken, null);
                firebaseAuth.signInWithCredential(credential)
                        .addOnSuccessListener(result -> loadAccount())
                        .addOnFailureListener(error -> {
                            showSignInScreen();
                            android.widget.Toast.makeText(this,
                                    "Google sign-in failed: " + safeMessage(error),
                                    android.widget.Toast.LENGTH_LONG).show();
                        });
            } catch (ApiException exception) {
                showSignInScreen();
                android.widget.Toast.makeText(this,
                        "Google sign-in failed: " + safeMessage(exception),
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("open_controls", false) && root != null) {
            intent.removeExtra("open_controls");
            showSettings();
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

    private void setPageEnabled(boolean enabled) {
        if (webView == null) return;
        webView.evaluateJavascript("window.CSMChat && window.CSMChat.setEnabled(" + enabled + ")", null);
    }

    private boolean hasSession() {
        return firebaseAuth != null && firebaseAuth.getCurrentUser() != null && creditBalance > 0;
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
        if (accountListener != null) accountListener.remove();
        if (creditRequestListener != null) creditRequestListener.remove();
        super.onDestroy();
    }

}
