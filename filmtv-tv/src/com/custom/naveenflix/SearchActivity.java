package com.custom.naveenflix;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TV D-pad, mouse, and keyboard friendly Search activity with debounced live search and responsive poster grid.
 */
public class SearchActivity extends Activity {
    private static final String TAG = "NaveenFlix";
    private static final int REQ_VOICE_SEARCH = 901;
    private static final int REQ_PERM_AUDIO = 902;
    private final ExecutorService bg = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private EditText input;
    private LinearLayout chipsRow;
    private LinearLayout gridContainer;
    private TextView pageLabel;
    private TextView btnPrev, btnNext;
    private View progress;
    private String currentQuery = "";
    private int currentPage = 1;
    private int searchSeq = 0;
    private boolean suppressAutoSearch = false;
    private Runnable pendingAutoSearch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.applyBrowserOrientation(this);
        final boolean phone = !UiHelper.isTv(this);
        final int pad = UiHelper.dp(this, phone ? 14 : 24);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0A0E17"));
        root.setPadding(pad, UiHelper.dp(this, 14), pad, UiHelper.dp(this, 14));

        // Top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(phone ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnBack = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnBack, PlayerIcons.BACK, 22, Color.WHITE);
        btnBack.setOnClickListener(v -> {
            finish();
            overridePendingTransition(0, 0);
        });

        input = new EditText(this);
        input.setHint("Type movie / show name...");
        input.setHintTextColor(Color.parseColor("#6E829E"));
        input.setTextColor(Color.WHITE);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPrivateImeOptions(null);
        input.setBackground(null);
        input.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 10), UiHelper.dp(this, 6), UiHelper.dp(this, 10));
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (isSubmitAction(actionId, event)) {
                if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) {
                    submitFromInput();
                }
                return true;
            }
            return false;
        });
        input.setOnKeyListener((v, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                    && event.getAction() == KeyEvent.ACTION_UP) {
                submitFromInput();
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (suppressAutoSearch) return;
                cancelPendingAutoSearch();
                final String q = s.toString().trim();
                if (q.length() >= 2) {
                    pendingAutoSearch = () -> {
                        if (!q.equals(currentQuery) || currentPage != 1) {
                            doSearch(q, 1, false);
                        }
                    };
                    mainHandler.postDelayed(pendingAutoSearch, 600);
                }
            }
        });

        TextView btnClear = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnClear, PlayerIcons.CLOSE, 22, Color.WHITE);
        btnClear.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        btnClear.setLayoutParams(clp);
        btnClear.setOnClickListener(v -> {
            if (input.getText() == null || input.getText().length() == 0) {
                finish();
                overridePendingTransition(0, 0);
                return;
            }
            cancelPendingAutoSearch();
            suppressAutoSearch = true;
            input.setText("");
            suppressAutoSearch = false;
            currentQuery = "";
            currentPage = 1;
            searchSeq++;
            progress.setVisibility(View.GONE);
            btnPrev.setVisibility(View.GONE);
            btnNext.setVisibility(View.GONE);
            pageLabel.setText("Popular searches:");
            ImageLoader.clearPending(gridContainer);
            gridContainer.removeAllViews();
            input.requestFocus();
        });

        TextView btnVoice = UiHelper.createPillButton(this, phone ? "" : "Voice");
        if (phone) {
            PlayerIcons.setIconOnly(btnVoice, PlayerIcons.MIC, 24, Color.WHITE);
            btnVoice.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
        } else {
            PlayerIcons.setStartIcon(btnVoice, PlayerIcons.MIC, 18, PlayerIcons.ICON_LIGHT_RED);
        }
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        btnVoice.setLayoutParams(vlp);
        btnVoice.setOnClickListener(v -> checkAndLaunchVoice());

        TextView btnGo = UiHelper.createPillButton(this, phone ? "" : "Search");
        if (phone) {
            PlayerIcons.setIconOnly(btnGo, PlayerIcons.SEARCH, 24, Color.WHITE);
            btnGo.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
        } else {
            PlayerIcons.setStartIcon(btnGo, PlayerIcons.SEARCH, 18, Color.WHITE);
        }
        btnGo.setOnClickListener(v -> submitFromInput());

        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setAddStatesFromChildren(true);
        searchBox.setBackgroundResource(R.drawable.focus_card);
        searchBox.addView(input, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        searchBox.addView(btnClear);
        searchBox.addView(btnVoice);

        if (phone) {
            LinearLayout topActions = new LinearLayout(this);
            topActions.setOrientation(LinearLayout.HORIZONTAL);
            topActions.setGravity(Gravity.CENTER_VERTICAL);
            topActions.addView(btnBack);
            topActions.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            topActions.addView(btnGo);
            top.addView(topActions, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.setMargins(0, UiHelper.dp(this, 8), 0, 0);
            top.addView(searchBox, ilp);
        } else {
            top.addView(btnBack);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            ilp.setMargins(UiHelper.dp(this, 12), 0, UiHelper.dp(this, 8), 0);
            top.addView(searchBox, ilp);
            top.addView(btnGo);
        }

        root.addView(top);

        // Hot chips row
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cslp.setMargins(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 8));
        chipScroll.setLayoutParams(cslp);
        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chipsRow);
        root.addView(chipScroll);

        // Paging + status bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        pageLabel = new TextView(this);
        pageLabel.setTextColor(Color.parseColor("#8CA2C0"));
        pageLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pageLabel.setText("Popular searches:");
        bar.addView(pageLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPrev = UiHelper.createPillButton(this, "\u25C0 Prev");
        btnPrev.setVisibility(View.GONE);
        btnPrev.setOnClickListener(v -> {
            if (currentPage > 1) doSearch(currentQuery, currentPage - 1, true);
        });
        bar.addView(btnPrev);

        btnNext = UiHelper.createPillButton(this, "Next \u25B6");
        btnNext.setVisibility(View.GONE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
        btnNext.setLayoutParams(nlp);
        btnNext.setOnClickListener(v -> doSearch(currentQuery, currentPage + 1, true));
        bar.addView(btnNext);
        root.addView(bar);

        android.widget.FrameLayout contentFrame = new android.widget.FrameLayout(this);
        ScrollView sv = new ScrollView(this);
        gridContainer = new LinearLayout(this);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        gridContainer.setPadding(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 20));
        sv.addView(gridContainer);
        contentFrame.addView(sv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        progress = UiHelper.createRedSpinner(this, 44);
        progress.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams prLp = new android.widget.FrameLayout.LayoutParams(
                UiHelper.dp(this, 44), UiHelper.dp(this, 44), Gravity.CENTER);
        contentFrame.addView(progress, prLp);
        root.addView(contentFrame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        populateChips(Arrays.asList("Avatar", "Marvel", "Bollywood", "Hindi", "Korean", "Anime", "Batman", "Spider"));
        loadHotSearches();
        input.requestFocus();
        if (getIntent().getBooleanExtra("auto_voice", false)) {
            mainHandler.postDelayed(this::checkAndLaunchVoice, 350);
        }
    }

    private static boolean isSubmitAction(int actionId, KeyEvent event) {
        if (actionId == EditorInfo.IME_ACTION_SEARCH
                || actionId == EditorInfo.IME_ACTION_DONE
                || actionId == EditorInfo.IME_ACTION_GO
                || actionId == EditorInfo.IME_ACTION_SEND
                || actionId == EditorInfo.IME_ACTION_NEXT) {
            return true;
        }
        return event != null && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER);
    }

    private void cancelPendingAutoSearch() {
        if (pendingAutoSearch != null) {
            mainHandler.removeCallbacks(pendingAutoSearch);
            pendingAutoSearch = null;
        }
    }

    private void checkAndLaunchVoice() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_AUDIO);
                return;
            }
        }
        launchVoiceSearch();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchVoiceSearch();
            } else {
                Toast.makeText(this, "Microphone permission is required for voice search", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private SpeechRecognizer activeRecognizer = null;
    private android.app.Dialog activeVoiceDialog = null;

    private void launchVoiceSearch() {
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            startInAppSpeechRecognizer();
            return;
        }
        launchVoiceIntentFallback();
    }

    private void startInAppSpeechRecognizer() {
        cleanupVoiceRecognizer();
        try {
            activeRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            android.widget.FrameLayout fl = new android.widget.FrameLayout(this);
            fl.setBackgroundColor(Color.parseColor("#CC06090F"));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            box.setPadding(UiHelper.dp(this, 28), UiHelper.dp(this, 24), UiHelper.dp(this, 28), UiHelper.dp(this, 24));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Color.parseColor("#141720"));
            bg.setCornerRadius(UiHelper.dp(this, 16));
            bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#353945"));
            box.setBackground(bg);

            android.widget.ImageView ivMic = new android.widget.ImageView(this);
            ivMic.setImageDrawable(PlayerIcons.create(this, PlayerIcons.MIC, 46, PlayerIcons.ICON_LIGHT_RED));
            LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(UiHelper.dp(this, 56), UiHelper.dp(this, 56));
            micLp.gravity = Gravity.CENTER_HORIZONTAL;
            box.addView(ivMic, micLp);

            final TextView tvPrompt = new TextView(this);
            tvPrompt.setText("Starting mic...");
            tvPrompt.setTextColor(Color.WHITE);
            tvPrompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            tvPrompt.setTypeface(Typeface.DEFAULT_BOLD);
            tvPrompt.setGravity(Gravity.CENTER);
            tvPrompt.setPadding(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 6));
            box.addView(tvPrompt);

            final TextView tvPartial = new TextView(this);
            tvPartial.setText("Speak movie or show name");
            tvPartial.setTextColor(Color.parseColor("#B0BAC9"));
            tvPartial.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tvPartial.setGravity(Gravity.CENTER);
            box.addView(tvPartial);

            TextView btnCancel = UiHelper.createPillButton(this, "Cancel");
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.topMargin = UiHelper.dp(this, 18);
            btnCancel.setLayoutParams(clp);
            btnCancel.setOnClickListener(v -> dlg.dismiss());
            box.addView(btnCancel);

            fl.addView(box, new android.widget.FrameLayout.LayoutParams(
                    UiHelper.dp(this, 360), LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            dlg.setContentView(fl);
            dlg.setOnDismissListener(d -> cleanupVoiceRecognizer());
            activeVoiceDialog = dlg;
            dlg.show();

            activeRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    Log.i(TAG, "VOICE_READY");
                    tvPrompt.setText("Listening...");
                }
                @Override public void onBeginningOfSpeech() {
                    tvPrompt.setText("Hearing you...");
                }
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    tvPrompt.setText("Processing...");
                }
                @Override public void onError(int error) {
                    Log.w(TAG, "VOICE_ERROR code=" + error);
                    if (activeVoiceDialog != null && activeVoiceDialog.isShowing()) {
                        activeVoiceDialog.dismiss();
                    }
                    cleanupVoiceRecognizer();
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        Toast.makeText(SearchActivity.this, "Microphone permission denied", Toast.LENGTH_SHORT).show();
                    } else if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        Toast.makeText(SearchActivity.this, "Didn't catch that. Try again.", Toast.LENGTH_SHORT).show();
                    } else if (error != SpeechRecognizer.ERROR_CLIENT) {
                        launchVoiceIntentFallback();
                    }
                }
                @Override public void onResults(Bundle results) {
                    ArrayList<String> matches = results != null ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    String spoken = (matches != null && !matches.isEmpty()) ? matches.get(0) : "";
                    Log.i(TAG, "VOICE_RESULT inApp spoken=" + spoken);
                    if (activeVoiceDialog != null && activeVoiceDialog.isShowing()) {
                        activeVoiceDialog.dismiss();
                    }
                    cleanupVoiceRecognizer();
                    if (!TextUtils.isEmpty(spoken)) {
                        applySpokenQuery(spoken);
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> matches = partialResults != null ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (matches != null && !matches.isEmpty() && !TextUtils.isEmpty(matches.get(0))) {
                        tvPartial.setText(matches.get(0));
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            Intent recIntent = buildVoiceIntent();
            recIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            activeRecognizer.startListening(recIntent);
        } catch (Throwable t) {
            Log.w(TAG, "In-app SpeechRecognizer failed: " + t.getMessage());
            cleanupVoiceRecognizer();
            launchVoiceIntentFallback();
        }
    }

    private void cleanupVoiceRecognizer() {
        if (activeRecognizer != null) {
            try { activeRecognizer.cancel(); } catch (Throwable ignored) {}
            try { activeRecognizer.destroy(); } catch (Throwable ignored) {}
            activeRecognizer = null;
        }
        activeVoiceDialog = null;
    }

    private void launchVoiceIntentFallback() {
        Intent intent = buildVoiceIntent();
        try {
            PackageManager pm = getPackageManager();
            Intent katnissIntent = buildVoiceIntent();
            katnissIntent.setPackage("com.google.android.katniss");
            List<ResolveInfo> list = pm.queryIntentActivities(katnissIntent, 0);
            if (list != null && !list.isEmpty()) {
                intent.setPackage("com.google.android.katniss");
            }
        } catch (Throwable ignored) {}

        try {
            startActivityForResult(intent, REQ_VOICE_SEARCH);
        } catch (Throwable t) {
            try {
                intent.setPackage(null);
                startActivityForResult(intent, REQ_VOICE_SEARCH);
            } catch (Throwable t2) {
                Log.w(TAG, "Voice intent failed: " + t2.getMessage());
                Toast.makeText(this, "Voice search is not available on this device", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private Intent buildVoiceIntent() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Listening... Speak movie or show name");
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        return intent;
    }

    private void applySpokenQuery(String spoken) {
        if (TextUtils.isEmpty(spoken)) return;
        spoken = spoken.trim();
        if (TextUtils.isEmpty(spoken)) return;
        cancelPendingAutoSearch();
        suppressAutoSearch = true;
        input.setText(spoken);
        input.setSelection(spoken.length());
        suppressAutoSearch = false;
        Toast.makeText(this, "\"" + spoken + "\"", Toast.LENGTH_SHORT).show();
        doSearch(spoken, 1, true);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) return;
        String spoken = intent.getStringExtra("query");
        if (TextUtils.isEmpty(spoken)) {
            ArrayList<String> matches = intent.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) spoken = matches.get(0);
        }
        if (TextUtils.isEmpty(spoken)) {
            spoken = intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        if (!TextUtils.isEmpty(spoken)) {
            applySpokenQuery(spoken);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_SEARCH) {
            Log.i(TAG, "VOICE_RESULT resultCode=" + resultCode + " hasData=" + (data != null));
            if (data != null) {
                String spoken = null;
                ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty() && !TextUtils.isEmpty(matches.get(0))) {
                    spoken = matches.get(0);
                }
                if (TextUtils.isEmpty(spoken)) {
                    String[] arr = data.getStringArrayExtra(RecognizerIntent.EXTRA_RESULTS);
                    if (arr != null && arr.length > 0 && !TextUtils.isEmpty(arr[0])) {
                        spoken = arr[0];
                    }
                }
                if (TextUtils.isEmpty(spoken)) {
                    spoken = data.getStringExtra(RecognizerIntent.EXTRA_RESULTS);
                }
                if (TextUtils.isEmpty(spoken)) {
                    spoken = data.getStringExtra("query");
                }
                if (TextUtils.isEmpty(spoken)) {
                    spoken = data.getStringExtra(Intent.EXTRA_TEXT);
                }
                if (TextUtils.isEmpty(spoken)) {
                    CharSequence cs = data.getCharSequenceExtra(RecognizerIntent.EXTRA_RESULTS);
                    if (cs != null) spoken = cs.toString();
                }
                Log.i(TAG, "VOICE_RESULT spoken=" + spoken);
                if (!TextUtils.isEmpty(spoken)) {
                    applySpokenQuery(spoken);
                }
            }
        }
    }

    private void submitFromInput() {
        cancelPendingAutoSearch();
        String q = input.getText().toString().trim();
        if (!TextUtils.isEmpty(q)) {
            doSearch(q, 1, true);
        }
    }

    private void populateChips(List<String> list) {
        chipsRow.removeAllViews();
        for (final String q : list) {
            TextView chip = UiHelper.createPillButton(this, q);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                cancelPendingAutoSearch();
                suppressAutoSearch = true;
                input.setText(q);
                input.setSelection(q.length());
                suppressAutoSearch = false;
                doSearch(q, 1, true);
            });
            chipsRow.addView(chip);
        }
    }

    private void loadHotSearches() {
        bg.execute(() -> {
            final List<String> hot = FilmApi.getHotSearch();
            if (!hot.isEmpty()) {
                runOnUiThread(() -> populateChips(hot));
            }
        });
    }

    private void doSearch(final String query, final int page, final boolean hideKeyboardAndFocusResult) {
        if (TextUtils.isEmpty(query)) return;
        if (hideKeyboardAndFocusResult) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        currentQuery = query;
        currentPage = page;
        final int seq = ++searchSeq;
        progress.setVisibility(View.VISIBLE);
        pageLabel.setText("Searching \"" + query + "\" (page " + page + ")...");
        bg.execute(() -> {
            try {
                List<FilmApi.VodItem> resultList = FilmApi.search(query, page);
                if (resultList == null || resultList.isEmpty()) {
                    // 1. If query contains words like 'special' or 'specials', strip and retry
                    String stripped = query.replaceAll("(?i)\\b(?:specials?|movie|movies|film)\\b", "")
                            .replaceAll("^[\\s\\-–:]+|[\\s\\-–:]+$", "").trim();
                    if (!stripped.isEmpty() && !stripped.equalsIgnoreCase(query)) {
                        resultList = FilmApi.search(stripped, page);
                    }
                }
                if (resultList == null || resultList.isEmpty()) {
                    // 2. Fallback for franchise specials like Doctor Who (e.g. "Day of the Doctor", "TARDIS", "Dalek")
                    String lower = query.toLowerCase(java.util.Locale.ROOT);
                    if (lower.contains("doctor") || lower.contains("tardis") || lower.contains("dalek")) {
                        resultList = FilmApi.search("Doctor Who", page);
                    }
                }
                final List<FilmApi.VodItem> items = resultList != null ? resultList : new java.util.ArrayList<>();
                final String prefLangName = prefLangToName(BackendApiClient.get().getPreferredLanguage(SearchActivity.this));
                if (!prefLangName.isEmpty() && items.size() > 1) {
                    java.util.Collections.sort(items, (a, b) -> {
                        int sa = langPriority(a != null ? a.lang : "", prefLangName);
                        int sb = langPriority(b != null ? b.lang : "", prefLangName);
                        return Integer.compare(sa, sb);
                    });
                }
                runOnUiThread(() -> {
                    if (seq != searchSeq) return;
                    progress.setVisibility(View.GONE);
                    renderGrid(items, hideKeyboardAndFocusResult);
                    pageLabel.setText("Results for \"" + query + "\" \u2022 Page " + page + " (" + items.size() + " items)");
                    btnPrev.setVisibility(page > 1 ? View.VISIBLE : View.GONE);
                    btnNext.setVisibility(items.size() >= 10 ? View.VISIBLE : View.GONE);
                });
            } catch (final Throwable t) {
                Log.e(TAG, "Search failed for: " + query, t);
                final String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                runOnUiThread(() -> {
                    if (seq != searchSeq) return;
                    progress.setVisibility(View.GONE);
                    pageLabel.setText("Search error: " + msg);
                });
            }
        });
    }

    private void renderGrid(List<FilmApi.VodItem> items, boolean focusFirstCard) {
        ImageLoader.clearPending(gridContainer);
        gridContainer.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No results found.");
            empty.setTextColor(Color.parseColor("#8CA2C0"));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            empty.setTypeface(Typeface.DEFAULT_BOLD);
            empty.setPadding(0, UiHelper.dp(this, 30), 0, 0);
            gridContainer.addView(empty);
            return;
        }
        final int hPadDp = UiHelper.isTv(this) ? 48 : 28;
        final int cols = UiHelper.gridColumns(this, hPadDp, 168);
        final int cardW = UiHelper.gridCardWidthDp(this, hPadDp, cols, 156);
        final int posterH = Math.round(cardW * (214f / 156f));
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, 0, 0, UiHelper.dp(this, 12));
                gridContainer.addView(row, rlp);
            }
            View card = UiHelper.createVodCard(this, items.get(i), cardW, posterH);
            row.addView(card);
            if (i == 0 && focusFirstCard) card.requestFocus();
        }
    }

    private static String prefLangToName(String code) {
        if (code == null) return "";
        String c = code.trim().toLowerCase(java.util.Locale.US);
        if ("ta".equals(c) || "tamil".equals(c)) return "tamil";
        if ("te".equals(c) || "telugu".equals(c)) return "telugu";
        if ("hi".equals(c) || "hindi".equals(c)) return "hindi";
        if ("ml".equals(c) || "malayalam".equals(c)) return "malayalam";
        if ("kn".equals(c) || "kannada".equals(c)) return "kannada";
        if ("en".equals(c) || "english".equals(c)) return "english";
        return c;
    }

    private static int langPriority(String itemLang, String prefLangLower) {
        if (itemLang == null) return 2;
        String l = itemLang.trim().toLowerCase(java.util.Locale.US);
        if (l.contains(prefLangLower)) return 0;
        if (l.contains("multi")) return 1;
        return 2;
    }

    @Override
    public void onBackPressed() {
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        cancelPendingAutoSearch();
        ImageLoader.clearPending(gridContainer);
        bg.shutdownNow();
        super.onDestroy();
    }
}
