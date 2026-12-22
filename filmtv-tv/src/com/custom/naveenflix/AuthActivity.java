package com.custom.naveenflix;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mandatory Google-Only Sign-In Activity supporting:
 * - Phone: One-tap browser OAuth returning via naveenflix://auth?ticket=...
 * - Android TV: QR Code + 6-character pairing code polling (zero remote typing)
 */
public class AuthActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvStatus;
    private ProgressBar progress;
    private LinearLayout tvPairBox;
    private ImageView ivQr;
    private TextView tvCode;
    private TextView tvPairUrl;
    private TextView btnGooglePhone;
    private TextView btnPairMode;
    private LinearLayout pendingBox;
    private TextView tvPendingInfo;
    private TextView btnCheckApproval;
    private TextView btnCheckUpdate;
    private TextView btnSignOut;

    private volatile String activeTvCode = "";
    private volatile boolean isPolling = false;
    private volatile boolean isDestroyedFlag = false;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!isPolling || isDestroyedFlag || TextUtils.isEmpty(activeTvCode)) return;
            final String codeToPoll = activeTvCode;
            bg.execute(() -> {
                try {
                    String status = BackendApiClient.get().pollTvPairCode(AuthActivity.this, codeToPoll);
                    if ("authorized".equals(status)) {
                        isPolling = false;
                        runOnUiThread(() -> onLoginSuccess());
                        return;
                    } else if ("expired".equals(status)) {
                        isPolling = false;
                        runOnUiThread(() -> {
                            tvStatus.setText("Code expired. Click Refresh Code to get a new one.");
                            btnPairMode.setText("↻  Refresh Pairing Code");
                        });
                        return;
                    }
                } catch (Throwable ignored) {}
                handler.postDelayed(pollTask, 3000L);
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.applyBrowserOrientation(this);

        if (BackendApiClient.get().isApproved(this) && !hasAuthTicket(getIntent())) {
            goMain();
            return;
        }

        final boolean isTv = UiHelper.isTv(this);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#0A0708"));
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 28), UiHelper.dp(this, 24), UiHelper.dp(this, 28));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(UiHelper.dp(this, 26), UiHelper.dp(this, 26), UiHelper.dp(this, 26), UiHelper.dp(this, 26));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(Color.parseColor("#140E10"));
        cbg.setCornerRadius(UiHelper.dp(this, 16));
        cbg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#35181C"));
        card.setBackground(cbg);

        TextView brand = new TextView(this);
        SpannableString brandText = new SpannableString("◆ NAVEENFLIX");
        brandText.setSpan(new ForegroundColorSpan(Color.parseColor("#E50914")), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brandText.setSpan(new ForegroundColorSpan(Color.WHITE), 1, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brandText.setSpan(new ForegroundColorSpan(Color.parseColor("#E50914")), 8, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brand.setText(brandText);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        brand.setLetterSpacing(0.08f);
        card.addView(brand);

        TextView tvSub = new TextView(this);
        tvSub.setText("Sign in with Google to stream and sync your Watch History, Resume Position & Subtitles across Phone and TV.");
        tvSub.setTextColor(Color.parseColor("#B0B3B8"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvSub.setGravity(Gravity.CENTER);
        tvSub.setPadding(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 18));
        card.addView(tvSub);

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        card.addView(progress);

        tvStatus = new TextView(this);
        tvStatus.setTextColor(Color.parseColor("#FFE082"));
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 12));
        card.addView(tvStatus);

        // Phone Google Sign-In Button
        btnGooglePhone = UiHelper.createPrimaryPlayButton(this, "G   Continue with Google");
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 48));
        glp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
        btnGooglePhone.setLayoutParams(glp);
        btnGooglePhone.setOnClickListener(v -> launchPhoneGoogleBrowser());
        if (isTv) {
            btnGooglePhone.setVisibility(View.GONE);
        }
        card.addView(btnGooglePhone);

        // TV QR + Code Pairing Box
        tvPairBox = new LinearLayout(this);
        tvPairBox.setOrientation(LinearLayout.VERTICAL);
        tvPairBox.setGravity(Gravity.CENTER_HORIZONTAL);
        tvPairBox.setVisibility(isTv ? View.VISIBLE : View.GONE);

        ivQr = new ImageView(this);
        int qrSize = UiHelper.dp(this, 180);
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(qrSize, qrSize);
        qrlp.setMargins(0, 0, 0, UiHelper.dp(this, 12));
        ivQr.setBackgroundColor(Color.WHITE);
        ivQr.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6));
        tvPairBox.addView(ivQr, qrlp);

        tvPairUrl = new TextView(this);
        tvPairUrl.setTextColor(Color.parseColor("#CBD5E1"));
        tvPairUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvPairUrl.setGravity(Gravity.CENTER);
        tvPairBox.addView(tvPairUrl);

        tvCode = new TextView(this);
        tvCode.setTextColor(Color.WHITE);
        tvCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        tvCode.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvCode.setLetterSpacing(0.25f);
        tvCode.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 14));
        tvPairBox.addView(tvCode);

        card.addView(tvPairBox);

        btnPairMode = UiHelper.createPillButton(this, isTv ? "Generate New Code" : "Or Sign In via QR / TV Code");
        PlayerIcons.setStartIcon(btnPairMode, isTv ? PlayerIcons.REFRESH : PlayerIcons.TV, 16, PlayerIcons.ICON_LIGHT_RED);
        btnPairMode.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnPairMode.setOnClickListener(v -> {
            tvPairBox.setVisibility(View.VISIBLE);
            startTvPairing();
        });
        card.addView(btnPairMode);

        // Pending / Rejected Approval Box
        pendingBox = new LinearLayout(this);
        pendingBox.setOrientation(LinearLayout.VERTICAL);
        pendingBox.setGravity(Gravity.CENTER_HORIZONTAL);
        pendingBox.setVisibility(View.GONE);

        tvPendingInfo = new TextView(this);
        tvPendingInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvPendingInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvPendingInfo.setGravity(Gravity.CENTER);
        tvPendingInfo.setPadding(0, 0, 0, UiHelper.dp(this, 16));
        pendingBox.addView(tvPendingInfo);

        btnCheckApproval = UiHelper.createPrimaryPlayButton(this, "↻  Check Approval Status");
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 46));
        calp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
        btnCheckApproval.setLayoutParams(calp);
        btnCheckApproval.setOnClickListener(v -> checkApprovalStatus());
        pendingBox.addView(btnCheckApproval);

        btnCheckUpdate = UiHelper.createPillButton(this, "⬆  Check for App Updates");
        LinearLayout.LayoutParams culp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        culp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
        btnCheckUpdate.setLayoutParams(culp);
        btnCheckUpdate.setOnClickListener(v -> checkForAppUpdates());
        pendingBox.addView(btnCheckUpdate);

        btnSignOut = UiHelper.createPillButton(this, "Sign Out / Switch Account");
        btnSignOut.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnSignOut.setOnClickListener(v -> signOutToLogin());
        pendingBox.addView(btnSignOut);

        card.addView(pendingBox);

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int cardW = Math.min(maxW, UiHelper.dp(this, 440));
        root.addView(card, new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.addView(root);
        setContentView(sv);

        // Refresh discovery config first so apiBaseUrl is current
        tvStatus.setText("Connecting to NaveenFlix cloud...");
        AppConfigManager.get().refreshAsync(this, true, (cfg, fromNet) -> runOnUiThread(() -> {
            if (hasAuthTicket(getIntent())) {
                handleAuthIntent(getIntent());
            } else if (BackendApiClient.get().isLoggedIn(this) && !BackendApiClient.get().isApproved(this)) {
                showPendingApprovalState();
                checkApprovalStatus();
            } else if (isTv) {
                startTvPairing();
                btnPairMode.requestFocus();
            } else {
                tvStatus.setText("Ready to sign in");
                btnGooglePhone.requestFocus();
            }
        }));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAuthIntent(intent);
    }

    private boolean hasAuthTicket(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        Uri u = intent.getData();
        return "naveenflix".equals(u.getScheme()) && !TextUtils.isEmpty(u.getQueryParameter("ticket"));
    }

    private void handleAuthIntent(Intent intent) {
        if (!hasAuthTicket(intent)) return;
        final String ticket = intent.getData().getQueryParameter("ticket");
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("Verifying Google account...");
        btnGooglePhone.setEnabled(false);

        bg.execute(() -> {
            try {
                BackendApiClient.get().exchangeGoogleTicket(AuthActivity.this, ticket);
                runOnUiThread(this::onLoginSuccess);
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    btnGooglePhone.setEnabled(true);
                    tvStatus.setText("Sign-in failed: " + t.getMessage());
                    Toast.makeText(AuthActivity.this, "Login failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void launchPhoneGoogleBrowser() {
        try {
            String url = BackendApiClient.get().getGoogleLoginStartUrl(this);
            tvStatus.setText("Opening Google Sign-In in browser...");
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, "No web browser available: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startTvPairing() {
        isPolling = false;
        handler.removeCallbacks(pollTask);
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("Generating TV pairing code...");
        tvCode.setText("------");

        bg.execute(() -> {
            try {
                BackendApiClient.TvPairResult res = BackendApiClient.get().requestTvPairCode(AuthActivity.this);
                activeTvCode = res.code;
                Bitmap qrBmp = null;
                if (!TextUtils.isEmpty(res.qrPngBase64)) {
                    byte[] raw = Base64.decode(res.qrPngBase64, Base64.DEFAULT);
                    qrBmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                }
                final Bitmap finalBmp = qrBmp;
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    if (finalBmp != null) {
                        ivQr.setImageBitmap(finalBmp);
                        ivQr.setVisibility(View.VISIBLE);
                    } else {
                        ivQr.setVisibility(View.GONE);
                    }
                    tvPairUrl.setText("Scan QR or open on phone:\n" + res.shortUrl);
                    tvCode.setText(res.code);
                    tvStatus.setText("Waiting for Google sign-in on your phone...");
                    isPolling = true;
                    handler.postDelayed(pollTask, 3000L);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    tvStatus.setText("Could not generate pairing code: " + t.getMessage());
                });
            }
        });
    }

    private void onLoginSuccess() {
        if (!BackendApiClient.get().isApproved(this)) {
            showPendingApprovalState();
            return;
        }
        CloudSyncManager.get().resetSyncCursor(this);
        goMain();
    }

    private void showPendingApprovalState() {
        isPolling = false;
        handler.removeCallbacks(pollTask);
        progress.setVisibility(View.GONE);
        btnGooglePhone.setVisibility(View.GONE);
        tvPairBox.setVisibility(View.GONE);
        btnPairMode.setVisibility(View.GONE);
        pendingBox.setVisibility(View.VISIBLE);

        BackendApiClient.AuthUser u = BackendApiClient.get().getCurrentUser(this);
        boolean rejected = "rejected".equalsIgnoreCase(u.status);
        String ver = AppConfigManager.getCurrentVersionName(this);
        if (rejected) {
            tvStatus.setText("Something went wrong");
            tvPendingInfo.setText("Something went wrong loading your account (" + u.email + ").\n\nPlease make sure your app is updated to the latest version (current: v" + ver + ") and try again.");
            btnCheckApproval.setText("↻  Try Again");
            btnCheckUpdate.requestFocus();
        } else {
            tvStatus.setText("Waiting for admin approval");
            tvPendingInfo.setText("Signed in as " + u.email + ".\n\nYour account is pending approval by the owner. Tap Check Approval Status once approved.");
            btnCheckApproval.setText("↻  Check Approval Status");
            btnCheckApproval.requestFocus();
        }
    }

    private void checkForAppUpdates() {
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("Checking for updates...");
        AppConfigManager.get().refreshAsync(this, true, (cfg, fromNet) -> runOnUiThread(() -> {
            progress.setVisibility(View.GONE);
            if (AppConfigManager.isUpdateAvailable(AuthActivity.this, cfg)) {
                tvStatus.setText("Update available: v" + cfg.latestVersionName);
                AppConfigManager.showUpdateDialog(AuthActivity.this, cfg);
            } else {
                Toast.makeText(AuthActivity.this, "You are on the latest version (v" + AppConfigManager.getCurrentVersionName(AuthActivity.this) + ")", Toast.LENGTH_SHORT).show();
                showPendingApprovalState();
            }
        }));
    }

    private void checkApprovalStatus() {
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("Checking approval status...");
        bg.execute(() -> {
            try {
                String status = BackendApiClient.get().fetchAndUpdateUserStatus(AuthActivity.this);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    if ("approved".equalsIgnoreCase(status)) {
                        onLoginSuccess();
                    } else {
                        showPendingApprovalState();
                    }
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    tvStatus.setText("Could not check status: " + t.getMessage());
                });
            }
        });
    }

    private void signOutToLogin() {
        BackendApiClient.get().clearSession(this);
        pendingBox.setVisibility(View.GONE);
        boolean isTv = UiHelper.isTv(this);
        btnPairMode.setVisibility(View.VISIBLE);
        if (isTv) {
            btnGooglePhone.setVisibility(View.GONE);
            tvPairBox.setVisibility(View.VISIBLE);
            startTvPairing();
        } else {
            btnGooglePhone.setVisibility(View.VISIBLE);
            tvPairBox.setVisibility(View.GONE);
            tvStatus.setText("Ready to sign in");
            btnGooglePhone.requestFocus();
        }
    }

    private void goMain() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    @Override
    protected void onDestroy() {
        isDestroyedFlag = true;
        isPolling = false;
        handler.removeCallbacks(pollTask);
        bg.shutdownNow();
        super.onDestroy();
    }
}
