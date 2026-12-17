package com.casefir.pathoway;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

public class MainActivity extends Activity {
    private static final int BG = Color.rgb(5, 9, 12);
    private static final int PANEL = Color.rgb(9, 17, 22);
    private static final int PANEL_SEL = Color.rgb(12, 40, 38);
    private static final int LINE = Color.rgb(30, 58, 62);
    private static final int TEAL = Color.rgb(34, 224, 192);
    private static final int TEAL_DIM = Color.rgb(18, 120, 108);
    private static final int TEXT = Color.rgb(232, 246, 242);
    private static final int MUTED = Color.rgb(127, 151, 163);
    private static final int WARN = Color.rgb(255, 170, 80);
    private static final int DANGER = Color.rgb(255, 96, 96);

    private static final int REQ_PICK_APK = 40;
    private static final int REQ_PICK_LIB = 41;
    private static final int REQ_UNINSTALL = 42;

    private static final String[] SPIN = {"|", "/", "-", "\\"};

    private static final String[][] PRESETS = {
            {"Essentials", "libpathoway_essentials.so",
                    "Speed Boost, Low Gravity, Freeze Time, FPS Unlock, Camera FOV"},
            {"Movement", "libpathoway_movement.so",
                    "Speed Boost, Low Gravity, Long Arms, Camera FOV"},
            {"Party", "libpathoway_party.so",
                    "Tag All, Freeze Time, Low Gravity, Speed Boost, FPS Unlock"},
            {"Full Kit", "libpathoway_full.so",
                    "All seven mods: Speed, Gravity, Freeze, FPS, Tag All, Long Arms, Camera FOV"},
    };
    private static final String[] ASSET_LIBS = {
            "libpathoway_main.so", "libpathoway_shield.so",
            "libpathoway_essentials.so", "libpathoway_movement.so",
            "libpathoway_party.so", "libpathoway_full.so",
    };

    /* ASCII 5-row block letters for P A T H O W A Y */
    private static final String[][][] GLYPHS = {
            {{"#### ", "#   #", "#### ", "#    ", "#    "}}, // P
            {{" ### ", "#   #", "#####", "#   #", "#   #"}}, // A
            {{"#####", "  #  ", "  #  ", "  #  ", "  #  "}}, // T
            {{"#   #", "#   #", "#####", "#   #", "#   #"}}, // H
            {{" ### ", "#   #", "#   #", "#   #", " ### "}}, // O
            {{"#   #", "#   #", "#   #", "# # #", " # # "}}, // W
            {{" ### ", "#   #", "#####", "#   #", "#   #"}}, // A
            {{"#   #", " # # ", "  #  ", "  #  ", "  #  "}}, // Y
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Object BOOT_TOKEN = new Object();

    private final List<Button> menuButtons = new ArrayList<>();
    private final List<Button> gameButtons = new ArrayList<>();
    private final List<View> revealViews = new ArrayList<>();

    private FrameLayout rootFrame;
    private ScrollView mainScroll;
    private LinearLayout bootOverlay;
    private TextView bootLogo, bootLog, bootBar;
    private TextView titleView, targetInfo, menuInfo, shieldInfo, statusText, spinText, resultText;
    private LinearLayout gameList;
    private Button buildButton, installButton, shareButton, shieldButton;
    private boolean shieldOn = true;

    private File targetFile;
    private String targetLabel = "", targetPkg = "", targetVersion = "";
    private boolean targetInstalled;
    private String origSha = "", origMd5 = "", origCrc = "";
    private long origSize;

    private String selectedPreset = "Essentials";
    private File customMenuFile;
    private String customMenuName = "";

    private File lastOutFile;
    private String lastOutName = "";
    private boolean building;
    private boolean busy;
    private boolean bootDone;
    private int spinTick;
    private Runnable resultStep;
    private ObjectAnimator titleAnim, buildAnim;

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            rootFrame = new FrameLayout(this);
            rootFrame.setBackgroundColor(BG);
            mainScroll = buildUi();
            rootFrame.addView(mainScroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(rootFrame);
            refreshMenuSelection();
            for (View v : revealViews) {
                v.setAlpha(0f);
                v.setTranslationY(dp(18));
            }
            buildBootOverlay();
            startBoot();
        } catch (Throwable t) {
            /* Never crash on launch: fall back to a minimal text screen. */
            try {
                ScrollView sv = new ScrollView(this);
                sv.setBackgroundColor(BG);
                TextView tv = term("PATHOWAY failed to start:\n" + t, 13, DANGER);
                tv.setPadding(dp(20), dp(20), dp(20), dp(20));
                sv.addView(tv);
                setContentView(sv);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (titleAnim != null) titleAnim.cancel();
        if (buildAnim != null) buildAnim.cancel();
        if (resultStep != null) ui.removeCallbacks(resultStep);
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /* ---------------- UI helpers ---------------- */

    private TextView term(String text, int sizeSp, int color) {
        return term(text, sizeSp, color, false);
    }

    private TextView term(String text, int sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return tv;
    }

    private GradientDrawable panelBg(int fill, int stroke, boolean thick) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(0);
        g.setStroke(dp(thick ? 2 : 1), stroke);
        return g;
    }

    private Button button(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(primary ? Color.WHITE : TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.MONOSPACE, primary ? Typeface.BOLD : Typeface.NORMAL);
        b.setAllCaps(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setBackground(panelBg(primary ? TEAL_DIM : Color.rgb(11, 22, 27), primary ? TEAL : LINE, false));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setMinHeight(dp(46));
        b.setStateListAnimator(null);
        b.setOnTouchListener((v, ev) -> {
            int a = ev.getAction();
            if (a == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate().scaleX(0.975f).scaleY(0.975f).setDuration(60).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            }
            return false;
        });
        return b;
    }

    private LinearLayout section(String header) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(panelBg(PANEL, LINE, false));
        c.setPadding(dp(14), dp(10), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        c.setLayoutParams(lp);

        TextView tv = term(header, 13, TEAL, true);
        tv.setLetterSpacing(0.06f);
        tv.setPadding(0, 0, 0, dp(4));
        c.addView(tv);

        View line = new View(this);
        line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        llp.setMargins(0, 0, 0, dp(8));
        line.setLayoutParams(llp);
        c.addView(line);
        revealViews.add(c);
        return c;
    }

    private void addRow(LinearLayout parent, View child, int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(topDp), 0, dp(bottomDp));
        parent.addView(child, lp);
    }

    private ScrollView buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(28));
        scroll.addView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        TextView top = term("+--------------------------------------------------------------+", 12, TEAL_DIM);
        header.addView(top);
        titleView = term("  PATHOWAY // MOD MENU INJECTOR", 26, TEAL, true);
        titleView.setLetterSpacing(0.1f);
        header.addView(titleView);
        TextView sub = term("  v" + Injector.VERSION + "  .  arm64  .  standalone Quest  .  no root\n"
                + "  terminal build  ::  choose target -> build -> install", 12, MUTED);
        header.addView(sub);
        header.addView(term("+--------------------------------------------------------------+", 12, TEAL_DIM));
        root.addView(header);
        revealViews.add(header);

        Button siteBtn = button("> open  casefir.github.io/Pathoway", false);
        siteBtn.setOnClickListener(v -> {
            try {
                Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse("https://casefir.github.io/Pathoway/"));
                browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(browser);
            } catch (Exception e) {
                setStatus("Could not open site: " + e);
            }
        });
        addRow(root, siteBtn, 10, 12);
        revealViews.add(siteBtn);

        /* ---- 01 target APK ---- */
        LinearLayout c1 = section("[ 01 ] TARGET FANGAME APK");
        targetInfo = term("> No APK selected.", 13, TEXT);
        targetInfo.setPadding(0, 0, 0, dp(8));
        targetInfo.setLineSpacing(dp(2), 1f);
        c1.addView(targetInfo);

        Button scanBtn = button("> scan installed apps", false);
        scanBtn.setOnClickListener(v -> scanApps());
        c1.addView(scanBtn);

        gameList = new LinearLayout(this);
        gameList.setOrientation(LinearLayout.VERTICAL);
        gameList.setPadding(0, dp(6), 0, dp(2));
        c1.addView(gameList);

        Button pickApk = button("> pick an APK file", false);
        pickApk.setOnClickListener(v -> pickFile(REQ_PICK_APK, new String[]{
                "application/vnd.android.package-archive", "application/zip", "application/octet-stream"}));
        addRow(c1, pickApk, 8, 0);
        root.addView(c1);

        /* ---- 02 menu lib ---- */
        LinearLayout c2 = section("[ 02 ] MOD MENU LIBRARY");
        TextView hint2 = term("Pre-made menus made by Pathoway, or load your own arm64 .so library.", 12, MUTED);
        hint2.setPadding(0, 0, 0, dp(8));
        c2.addView(hint2);
        for (int i = 0; i < PRESETS.length; i++) {
            String[] p = PRESETS[i];
            Button b = button("", false);
            b.setOnClickListener(v -> {
                selectedPreset = p[0];
                customMenuFile = null;
                refreshMenuSelection();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(3), 0, dp(3));
            b.setLayoutParams(lp);
            c2.addView(b);
            menuButtons.add(b);
        }
        Button pickLib = button("> load a custom .so library", false);
        pickLib.setOnClickListener(v -> pickFile(REQ_PICK_LIB, new String[]{"*/*"}));
        addRow(c2, pickLib, 6, 0);
        menuInfo = term("", 13, TEAL, true);
        menuInfo.setPadding(0, dp(8), 0, 0);
        c2.addView(menuInfo);
        root.addView(c2);

        /* ---- 03 checksum shield ---- */
        LinearLayout c3 = section("[ 03 ] CHECKSUM SHIELD");
        shieldButton = button("", false);
        shieldButton.setOnClickListener(v -> {
            shieldOn = !shieldOn;
            refreshShieldButton();
            setStatus(shieldOn ? "Checksum shield ON." : "Checksum shield OFF.");
        });
        c3.addView(shieldButton);
        TextView hint3 = term("Pathoway embeds the untouched original APK in the patched APK. "
                + "At runtime the shield returns the original bytes for every read of the game's APK, "
                + "so MD5, SHA, CRC32 and size checks match the original. Cost: patched APK is about 2x size.",
                12, MUTED);
        hint3.setPadding(0, dp(8), 0, dp(8));
        c3.addView(hint3);
        shieldInfo = term("> Select an APK to see its original checksum.", 12, TEXT);
        shieldInfo.setTextIsSelectable(true);
        shieldInfo.setLineSpacing(dp(2), 1f);
        c3.addView(shieldInfo);
        root.addView(c3);

        /* ---- 04 build ---- */
        LinearLayout c4 = section("[ 04 ] BUILD PATCHED APK");
        buildButton = button(">> BUILD PATCHED APK", true);
        buildButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        buildButton.setOnClickListener(v -> doBuild());
        c4.addView(buildButton);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        installButton = button(">> INSTALL PATCHED APK", false);
        LinearLayout.LayoutParams lpI = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpI.setMargins(0, dp(8), dp(4), 0);
        installButton.setLayoutParams(lpI);
        installButton.setEnabled(false);
        installButton.setAlpha(0.5f);
        installButton.setOnClickListener(v -> installPatched());
        actions.addView(installButton);
        shareButton = button(">> SHARE / EXPORT", false);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpS.setMargins(dp(4), dp(8), 0, 0);
        shareButton.setLayoutParams(lpS);
        shareButton.setEnabled(false);
        shareButton.setAlpha(0.5f);
        shareButton.setOnClickListener(v -> sharePatched());
        actions.addView(shareButton);
        c4.addView(actions);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.TOP);
        TextView prompt = term("> ", 13, TEAL, true);
        prompt.setPadding(0, dp(10), 0, 0);
        statusRow.addView(prompt);
        statusText = term("Idle. Pick a fangame APK and a mod menu library.", 13, MUTED);
        statusText.setPadding(0, dp(10), 0, 0);
        statusText.setTextIsSelectable(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        statusRow.addView(statusText, slp);
        spinText = term("_", 13, TEAL, true);
        spinText.setPadding(dp(4), dp(10), 0, 0);
        statusRow.addView(spinText);
        c4.addView(statusRow);

        resultText = term("", 12, TEXT);
        resultText.setPadding(0, dp(10), 0, 0);
        resultText.setTextIsSelectable(true);
        resultText.setLineSpacing(dp(2), 1f);
        c4.addView(resultText);
        root.addView(c4);

        TextView foot = term("+--------------------------------------------------------------+\n"
                + "After install: start the game, press X on the left controller.\n"
                + "Stick moves the selection, left/right changes a value, A toggles the row.", 12, MUTED);
        foot.setPadding(dp(2), dp(4), dp(2), 0);
        root.addView(foot);
        revealViews.add(foot);
        refreshShieldButton();

        return scroll;
    }

    private void refreshShieldButton() {
        if (shieldButton == null) return;
        shieldButton.setText((shieldOn ? "[x] " : "[ ] ") + "SPOOF APK CHECKSUM FROM ORIGINAL FILE");
        shieldButton.setTextColor(shieldOn ? TEAL : MUTED);
        shieldButton.setBackground(panelBg(shieldOn ? PANEL_SEL : Color.rgb(11, 22, 27),
                shieldOn ? TEAL : LINE, shieldOn));
    }

    private void setStatus(String s) {
        if (statusText == null) return;
        runOnUiThread(() -> {
            if (statusText == null || isFinishing() || isDestroyed()) return;
            statusText.animate().cancel();
            statusText.setText(s);
            statusText.setAlpha(0.25f);
            statusText.setTranslationX(-dp(10));
            statusText.animate().alpha(1f).translationX(0f).setDuration(150).start();
        });
    }

    private void setBusy(boolean b) {
        busy = b;
        if (!b && spinText != null) spinText.setText("_");
    }

    private void refreshMenuSelection() {
        for (int i = 0; i < menuButtons.size(); i++) {
            Button b = menuButtons.get(i);
            boolean sel = PRESETS[i][0].equals(selectedPreset) && customMenuFile == null;
            b.setText((sel ? "[>] " : "[ ] ") + (i + 1) + "  " + PRESETS[i][0] + "  ::  " + PRESETS[i][2]);
            b.setTextColor(sel ? TEAL : MUTED);
            b.setBackground(panelBg(sel ? PANEL_SEL : Color.rgb(11, 22, 27), sel ? TEAL : LINE, sel));
        }
        if (customMenuFile != null) {
            menuInfo.setText(">> selected: CUSTOM :: " + customMenuName + " (" + (customMenuFile.length() / 1024) + " KB)");
        } else {
            String desc = "";
            for (String[] p : PRESETS) if (p[0].equals(selectedPreset)) desc = p[2];
            menuInfo.setText(">> selected: " + selectedPreset.toUpperCase(Locale.US) + " :: " + desc);
        }
    }

    /* ---------------- boot overlay / animations ---------------- */

    private String[] logoRows() {
        String[] rows = new String[5];
        for (int r = 0; r < 5; r++) {
            StringBuilder sb = new StringBuilder();
            for (int g = 0; g < GLYPHS.length; g++) {
                if (g > 0) sb.append(' ');
                sb.append(GLYPHS[g][0][r]);
            }
            rows[r] = sb.toString();
        }
        return rows;
    }

    private String joinFrom(String[] arr, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n && i < arr.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(arr[i]);
        }
        return sb.toString();
    }

    private String bar(int pct) {
        int k = Math.round(pct / 5.0f);
        StringBuilder sb = new StringBuilder("[ ");
        for (int i = 0; i < 20; i++) sb.append(i < k ? '#' : '.');
        sb.append(" ] ").append(pct).append('%');
        return sb.toString();
    }

    private void buildBootOverlay() {
        bootOverlay = new LinearLayout(this);
        bootOverlay.setOrientation(LinearLayout.VERTICAL);
        bootOverlay.setBackgroundColor(BG);
        bootOverlay.setGravity(Gravity.CENTER);
        bootOverlay.setPadding(dp(24), dp(20), dp(24), dp(20));
        bootOverlay.setClickable(true);
        bootOverlay.setOnClickListener(v -> finishBoot());

        bootLogo = term("", 10, TEAL);
        bootLogo.setGravity(Gravity.CENTER_HORIZONTAL);
        bootLogo.setLineSpacing(dp(2), 1f);
        bootOverlay.addView(bootLogo);

        TextView tag = term("m o d   m e n u   i n j e c t o r   ::   v" + Injector.VERSION, 11, TEAL_DIM, true);
        tag.setGravity(Gravity.CENTER_HORIZONTAL);
        tag.setPadding(0, dp(8), 0, dp(12));
        bootOverlay.addView(tag);

        bootLog = term("", 12, MUTED);
        bootLog.setGravity(Gravity.START);
        bootOverlay.addView(bootLog);

        bootBar = term("", 12, TEAL, true);
        bootBar.setPadding(0, dp(10), 0, 0);
        bootOverlay.addView(bootBar);

        TextView skip = term("[ tap to skip ]", 11, LINE);
        skip.setPadding(0, dp(14), 0, 0);
        bootOverlay.addView(skip);

        rootFrame.addView(bootOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void startBoot() {
        final String[] logo = logoRows();
        final String[] log = {
                "> boot  pathoway terminal v" + Injector.VERSION,
                "> host  arm64 . standalone quest . no root",
                "> mod   ascii renderer ............ [ok]",
                "> mod   checksum shield ........... [ok]",
                "> mod   mod menu presets .......... [4/4]",
                "> mod   installer bridge .......... [ok]",
        };
        long t = 60;
        for (int i = 0; i < logo.length; i++) {
            final int n = i + 1;
            ui.postDelayed(() -> bootLogo.setText(joinFrom(logo, n)), BOOT_TOKEN, t);
            t += 80;
        }
        for (int i = 0; i < log.length; i++) {
            final int n = i + 1;
            ui.postDelayed(() -> bootLog.setText(joinFrom(log, n)), BOOT_TOKEN, t);
            t += 95;
        }
        for (int p = 0; p <= 100; p += 4) {
            final int pct = p;
            ui.postDelayed(() -> bootBar.setText(bar(pct)), BOOT_TOKEN, 110 + pct * 13);
        }
        ui.postDelayed(this::finishBoot, BOOT_TOKEN, 110 + 100 * 13 + 320);
    }

    private void finishBoot() {
        if (bootDone || isFinishing() || isDestroyed()) return;
        bootDone = true;
        ui.removeCallbacksAndMessages(BOOT_TOKEN);
        if (bootOverlay != null) {
            bootOverlay.setOnClickListener(null);
            bootOverlay.animate().alpha(0f).setDuration(320)
                    .withEndAction(() -> {
                        if (rootFrame != null && bootOverlay != null) rootFrame.removeView(bootOverlay);
                    }).start();
        }
        for (int i = 0; i < revealViews.size(); i++) {
            View v = revealViews.get(i);
            v.animate().alpha(1f).translationY(0f).setStartDelay(i * 55L).setDuration(340).start();
        }
        titleAnim = ObjectAnimator.ofFloat(titleView, View.ALPHA, 1f, 0.65f);
        titleAnim.setDuration(1200);
        titleAnim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        titleAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        titleAnim.start();
        ticker.run();
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) return;
            spinTick++;
            if (spinText != null) {
                if (busy) {
                    spinText.setText(SPIN[spinTick % SPIN.length]);
                    spinText.setTextColor(TEAL);
                } else {
                    spinText.setText((spinTick / 4) % 2 == 0 ? "_" : " ");
                    spinText.setTextColor(TEAL);
                }
            }
            ui.postDelayed(this, 110);
        }
    };

    private void revealResult(final String full) {
        if (resultText == null) return;
        if (resultStep != null) ui.removeCallbacks(resultStep);
        resultText.setText("");
        final int[] idx = {0};
        resultStep = new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed() || resultText == null) return;
                idx[0] = Math.min(full.length(), idx[0] + 8);
                resultText.setText(full.substring(0, idx[0]));
                if (idx[0] < full.length()) ui.postDelayed(this, 5);
            }
        };
        ui.postDelayed(resultStep, 20);
    }

    /* ---------------- file picking ---------------- */

    private void pickFile(int req, String[] mimes) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        try {
            startActivityForResult(intent, req);
        } catch (Exception e) {
            setStatus("File picker error: " + e);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_UNINSTALL) {
            if (resultCode == RESULT_OK) {
                setStatus("Old app removed. Opening the installer...");
                installPatchedNow();
            } else {
                setStatus("Uninstall cancelled. Tap REPLACE + INSTALL to try again.");
            }
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_APK) {
            setStatus("Copying selected APK...");
            setBusy(true);
            new Thread(() -> {
                try {
                    File tmp = new File(getCacheDir(), "target_pick.apk");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(tmp)) {
                        copy(in, out);
                    }
                    runOnUiThread(() -> adoptTarget(tmp));
                } catch (Exception e) {
                    setBusy(false);
                    setStatus("Could not read APK: " + e);
                }
            }).start();
        } else if (requestCode == REQ_PICK_LIB) {
            setStatus("Copying custom library...");
            setBusy(true);
            new Thread(() -> {
                try {
                    File tmp = new File(getCacheDir(), "custom_menu.so");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(tmp)) {
                        copy(in, out);
                    }
                    String name = uri.getLastPathSegment();
                    if (name != null && name.contains("/")) name = name.substring(name.lastIndexOf('/') + 1);
                    if (name == null || name.isEmpty()) name = "custom_menu.so";
                    final String fname = name;
                    String err = validateMenuLib(tmp);
                    final String ferr = err;
                    runOnUiThread(() -> {
                        setBusy(false);
                        if (ferr != null) {
                            setStatus("Custom library rejected: " + ferr);
                            tmp.delete();
                            return;
                        }
                        customMenuFile = tmp;
                        customMenuName = Injector.sanitizeMenu(fname.replaceAll("(?i)\\.so$", "").replaceFirst("(?i)^lib", ""));
                        refreshMenuSelection();
                        setStatus("Loaded custom library " + fname + ".");
                    });
                } catch (Exception e) {
                    setBusy(false);
                    setStatus("Could not read library: " + e);
                }
            }).start();
        }
    }

    private static String validateMenuLib(File f) {
        try {
            byte[] h = new byte[20];
            try (InputStream in = new FileInputStream(f)) {
                int n = in.read(h);
                if (n < 20) return "file is too small";
            }
            if (h[0] != 0x7f || h[1] != 'E' || h[2] != 'L' || h[3] != 'F') return "not an ELF file";
            if (h[4] != 2) return "not a 64-bit library";
            int type = (h[16] & 0xff) | ((h[17] & 0xff) << 8);
            int machine = (h[18] & 0xff) | ((h[19] & 0xff) << 8);
            if (type != 3) return "not a shared library (.so)";
            if (machine != 183) return "not an arm64 (aarch64) library";
            if (f.length() > 32L * 1024 * 1024) return "library is too large";
            return null;
        } catch (Exception e) {
            return e.toString();
        }
    }

    private void copyToCache(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
    }

    private void adoptTarget(File apk) {
        PackageManager pm = getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        if (pi == null || pi.applicationInfo == null) {
            setBusy(false);
            setStatus("This file is not a valid APK (could not read package info).");
            return;
        }
        pi.applicationInfo.sourceDir = apk.getAbsolutePath();
        pi.applicationInfo.publicSourceDir = apk.getAbsolutePath();
        String label = String.valueOf(pm.getApplicationLabel(pi.applicationInfo));
        selectTarget(apk, label, pi.packageName, pi.versionName == null ? "" : pi.versionName, false, "");
    }

    private void selectTarget(File apk, String label, String pkg, String version, boolean installed, String note) {
        targetFile = apk;
        targetLabel = label;
        targetPkg = pkg;
        targetVersion = version;
        targetInstalled = installed;
        origSha = "";
        origMd5 = "";
        origCrc = "";
        origSize = 0;
        lastOutFile = null;
        setResultButtons(false);
        resultText.setText("");
        refreshInstallLabel();
        targetInfo.setText("> selected: " + label + " (" + pkg + (version.isEmpty() ? "" : " v" + version) + ")"
                + (installed ? "  [installed app]" : ""));
        shieldInfo.setText("> hashing original APK...");
        new Thread(() -> {
            try {
                // Inspect the APK for arm64 Unity layout before hashing.
                final boolean[] flags = new boolean[3]; // libmain, libunity, il2cpp
                try (ZipFile z = new ZipFile(apk)) {
                    flags[0] = z.getEntry("lib/arm64-v8a/libmain.so") != null;
                    flags[1] = z.getEntry("lib/arm64-v8a/libunity.so") != null;
                    flags[2] = z.getEntry("lib/arm64-v8a/libil2cpp.so") != null;
                    if (z.getEntry("lib/arm64-v8a/libpathoway_shield.so") != null
                            || z.getEntry("assets/pathoway/original.apk") != null) {
                        runOnUiThread(() -> {
                            setBusy(false);
                            shieldInfo.setText("! This APK already has Pathoway injected.");
                            targetInfo.setText("> selected: " + label + " (" + pkg + ") - already patched");
                        });
                        return;
                    }
                }
                String[] hashes = hashFile(apk);
                runOnUiThread(() -> {
                    setBusy(false);
                    origSha = hashes[0];
                    origMd5 = hashes[1];
                    origCrc = hashes[2];
                    origSize = apk.length();
                    StringBuilder notes = new StringBuilder();
                    if (!flags[0] && flags[1]) {
                        notes.append("\n! no libmain.so found; Pathoway will add a loader (best effort).");
                    }
                    if (!flags[2]) {
                        notes.append("\n! libil2cpp.so not found; IL2CPP mods may not work.");
                    }
                    if (installed) {
                        notes.append("\n! installed app: after the build, tap REPLACE + INSTALL. "
                                + "Android removes the old app first.");
                    }
                    if (!note.isEmpty()) notes.append("\n! " + note);
                    targetInfo.setText("> selected: " + label + " (" + pkg
                            + (version.isEmpty() ? "" : " v" + version) + ")"
                            + (installed ? "  [installed app]" : "") + "  -  "
                            + (apk.length() / (1024 * 1024)) + " MB" + notes);
                    shieldInfo.setText("> original checksum\n"
                            + "  SHA-256  " + origSha + "\n"
                            + "  MD5      " + origMd5 + "\n"
                            + "  CRC32    " + origCrc + "\n"
                            + "  Size     " + origSize + " bytes");
                    setStatus("Target ready: " + label + ". Pick a mod menu library and build.");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    shieldInfo.setText("! Could not inspect APK: " + e);
                });
            }
        }).start();
    }

    private static String[] hashFile(File f) throws Exception {
        java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
        java.security.MessageDigest md5 = java.security.MessageDigest.getInstance("MD5");
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                sha.update(buf, 0, n);
                md5.update(buf, 0, n);
                crc.update(buf, 0, n);
            }
        }
        return new String[]{hex(sha.digest()), hex(md5.digest()), String.format(Locale.US, "%08x", crc.getValue())};
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x & 0xff));
        return sb.toString();
    }

    private void scanApps() {
        setStatus("Scanning installed apps...");
        setBusy(true);
        new Thread(() -> {
            List<String[]> found = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : apps) {
                    if (ai.packageName.equals(getPackageName())) continue;
                    if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) continue;
                    if (ai.sourceDir == null) continue;
                    boolean unity = false;
                    try (ZipFile z = new ZipFile(ai.sourceDir)) {
                        unity = z.getEntry("lib/arm64-v8a/libunity.so") != null
                                || (z.getEntry("lib/arm64-v8a/libil2cpp.so") != null
                                    && z.getEntry("lib/arm64-v8a/libmain.so") != null);
                    } catch (Exception ignored) {}
                    String label = String.valueOf(pm.getApplicationLabel(ai));
                    String version = "";
                    int splits = 0;
                    try {
                        PackageInfo pi = pm.getPackageInfo(ai.packageName, 0);
                        if (pi.versionName != null) version = pi.versionName;
                        if (ai.splitSourceDirs != null) splits = ai.splitSourceDirs.length;
                    } catch (Exception ignored) {}
                    found.add(new String[]{label, ai.packageName, ai.sourceDir, unity ? "1" : "0",
                            version, String.valueOf(splits)});
                }
            } catch (Exception e) {
                setBusy(false);
                setStatus("Scan error: " + e);
                return;
            }
            Collections.sort(found, new Comparator<String[]>() {
                @Override
                public int compare(String[] a, String[] b) {
                    int pa = priority(a[0] + " " + a[1]) ? 0 : (a[3].equals("1") ? 1 : 2);
                    int pb = priority(b[0] + " " + b[1]) ? 0 : (b[3].equals("1") ? 1 : 2);
                    if (pa != pb) return pa - pb;
                    return a[0].compareToIgnoreCase(b[0]);
                }
            });
            if (found.size() > 120) found = new ArrayList<>(found.subList(0, 120));
            final List<String[]> results = found;
            runOnUiThread(() -> {
                setBusy(false);
                gameList.removeAllViews();
                gameButtons.clear();
                if (results.isEmpty()) {
                    gameList.addView(term("> No installed apps found. Use \"pick an APK file\" instead.", 12, MUTED));
                } else {
                    PackageManager pm = getPackageManager();
                    for (int i = 0; i < results.size(); i++) {
                        String[] item = results.get(i);
                        String text = "> " + item[0] + "  (" + item[1] + ")";
                        if (item[3].equals("1")) text += "  [unity arm64]";
                        if (Integer.parseInt(item[5]) > 0) text += "  [split]";
                        Button b = button(text, false);
                        try {
                            Drawable icon = pm.getApplicationIcon(item[1]);
                            int s = dp(26);
                            icon.setBounds(0, 0, s, s);
                            b.setCompoundDrawables(icon, null, null, null);
                            b.setCompoundDrawablePadding(dp(10));
                        } catch (Exception ignored) {}
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                        lp.setMargins(0, dp(3), 0, dp(3));
                        b.setLayoutParams(lp);
                        b.setOnClickListener(v -> copyInstalledAndSelect(item[0], item[1], item[2], item[4],
                                Integer.parseInt(item[5])));
                        gameList.addView(b);
                        gameButtons.add(b);
                        if (i < 14) {
                            b.setAlpha(0f);
                            b.setTranslationX(-dp(14));
                            b.animate().alpha(1f).translationX(0f).setStartDelay(i * 28L).setDuration(220).start();
                        }
                    }
                }
                setStatus("Found " + results.size() + " installed app(s). Tap one to use its APK.");
            });
        }).start();
    }

    private static boolean priority(String s) {
        String h = s.toLowerCase(Locale.US);
        return h.contains("gorilla") || h.contains("monke") || h.contains("gtag") || h.contains("tag")
                || h.contains("fan game") || h.contains("fangame");
    }

    private void copyInstalledAndSelect(String label, String pkg, String sourceDir, String version, int splits) {
        setStatus("Copying " + label + " APK...");
        setBusy(true);
        final String splitNote = splits > 0
                ? "Split APK app: only the base APK is patched. The patched APK may not install or run."
                : "";
        new Thread(() -> {
            try {
                File tmp = new File(getCacheDir(), "target_installed.apk");
                copyToCache(new File(sourceDir), tmp);
                runOnUiThread(() -> selectTarget(tmp, label, pkg, version, true, splitNote));
            } catch (Exception e) {
                setBusy(false);
                setStatus("Could not copy installed APK: " + e
                        + ". Try Pick an APK file or pull the APK with SideQuest.");
            }
        }).start();
    }

    private File ensureLib(String assetName) throws Exception {
        File dir = new File(getFilesDir(), "libs");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, assetName);
        try (InputStream in = getAssets().open("libs/" + assetName); OutputStream os = new FileOutputStream(out)) {
            copy(in, os);
        }
        return out;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }

    private static byte[] readFile(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            copy(in, bos);
            return bos.toByteArray();
        }
    }

    private void refreshInstallLabel() {
        if (installButton != null) {
            installButton.setText(targetInstalled ? ">> REPLACE + INSTALL" : ">> INSTALL PATCHED APK");
        }
    }

    private void setResultButtons(boolean enabled) {
        installButton.setEnabled(enabled);
        installButton.setAlpha(enabled ? 1f : 0.5f);
        shareButton.setEnabled(enabled);
        shareButton.setAlpha(enabled ? 1f : 0.5f);
    }

    private void doBuild() {
        if (building) return;
        if (targetFile == null || !targetFile.isFile()) {
            setStatus("Select a target fangame APK first.");
            return;
        }
        if (targetPkg == null || targetPkg.isEmpty()) {
            setStatus("Target package name is unknown. Pick another APK.");
            return;
        }
        final boolean useCustom = customMenuFile != null && customMenuFile.isFile();
        final String preset = selectedPreset;
        final String customName = customMenuName;
        final boolean spoof = shieldOn;
        final File target = targetFile;
        final String label = targetLabel;
        final String pkg = targetPkg;
        final String version = targetVersion;
        final boolean wasInstalled = targetInstalled;

        building = true;
        setBusy(true);
        buildButton.setEnabled(false);
        if (buildAnim != null) buildAnim.cancel();
        buildAnim = ObjectAnimator.ofFloat(buildButton, View.ALPHA, 1f, 0.45f);
        buildAnim.setDuration(520);
        buildAnim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        buildAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        buildAnim.start();
        setResultButtons(false);
        resultText.setText("");
        setStatus("Building patched APK for " + label + "...");

        new Thread(() -> {
            try {
                File mainLib = ensureLib("libpathoway_main.so");
                File shieldLib = ensureLib("libpathoway_shield.so");
                File menuLib;
                String menuName;
                if (useCustom) {
                    menuLib = customMenuFile;
                    menuName = customName;
                } else {
                    String assetName = PRESETS[0][1];
                    for (String[] p : PRESETS) if (p[0].equals(preset)) assetName = p[1];
                    menuLib = ensureLib(assetName);
                    menuName = preset;
                }
                Injector.Config cfg = new Injector.Config();
                cfg.mainLib = readFile(mainLib);
                cfg.shieldLib = readFile(shieldLib);
                cfg.menuLib = readFile(menuLib);
                cfg.menuName = menuName;
                cfg.spoof = spoof;
                cfg.pkg = pkg;
                cfg.label = label;
                cfg.versionName = version;
                cfg.keystore = Injector.readAll(getAssets().open("signing.p12"));
                cfg.ksPass = "pathoway";
                cfg.ksAlias = "pathoway";

                File outDir = new File(getFilesDir(), "out");
                outDir.mkdirs();
                File[] old = outDir.listFiles();
                if (old != null) for (File f : old) f.delete();

                String safeName = label.replaceAll("[^A-Za-z0-9._-]+", "_");
                if (safeName.isEmpty()) safeName = "fangame";
                String outName = safeName + "-pathoway.apk";
                File outFile = new File(outDir, outName);

                Injector.Result r = Injector.inject(target, outFile, cfg, msg -> setStatus(msg));

                String exported = exportToDownloads(outFile, outName);

                lastOutFile = outFile;
                lastOutName = outName;
                final String res = ">> BUILD OK: " + outName + "\n"
                        + "   menu: " + r.menuName + (r.spoof ? "  |  checksum shield: ON" : "  |  checksum shield: OFF") + "\n"
                        + "   original SHA-256: " + r.origSha256 + "\n"
                        + "   patched  SHA-256: " + r.patchedSha256 + "\n"
                        + "   patched size: " + (r.patchedSize / (1024 * 1024)) + " MB\n"
                        + (r.spoof
                            ? "   The patched APK has a new checksum. At runtime the shield serves the original APK bytes, so the game's APK hash checks see the original checksum above.\n"
                            : "   Checksum shield is off: the game sees the patched APK and its new checksum.\n")
                        + (wasInstalled
                            ? "   REPLACE + INSTALL removes the installed app first (its data is erased), then opens the installer for the patched APK.\n"
                            : "")
                        + (exported != null ? "   saved to " + exported : "   saved in app files: " + outFile.getAbsolutePath());
                runOnUiThread(() -> {
                    building = false;
                    setBusy(false);
                    if (buildAnim != null) buildAnim.cancel();
                    buildButton.setEnabled(true);
                    buildButton.setAlpha(1f);
                    setResultButtons(true);
                    statusText.setText("Patched APK is ready.");
                    revealResult(res);
                });
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    building = false;
                    setBusy(false);
                    if (buildAnim != null) buildAnim.cancel();
                    buildButton.setEnabled(true);
                    buildButton.setAlpha(1f);
                    statusText.setText("Build failed: " + err);
                    resultText.setText("");
                });
            }
        }).start();
    }

    private String exportToDownloads(File apk, String displayName) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            v.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pathoway");
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            try (InputStream in = new FileInputStream(apk);
                 OutputStream os = getContentResolver().openOutputStream(uri)) {
                copy(in, os);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
            return "Download/Pathoway/" + displayName;
        } catch (Exception e) {
            return null;
        }
    }

    private Uri outUri() {
        return Uri.parse("content://" + PathowayProvider.AUTHORITY + "/" + lastOutName);
    }

    private void installPatched() {
        if (lastOutFile == null || !lastOutFile.isFile()) return;
        boolean installedNow = false;
        if (targetInstalled && targetPkg != null && !targetPkg.isEmpty()) {
            try {
                getPackageManager().getPackageInfo(targetPkg, 0);
                installedNow = true;
            } catch (Exception ignored) {}
        }
        if (installedNow) {
            new AlertDialog.Builder(this)
                    .setTitle("Replace installed app?")
                    .setMessage("The patched APK has the Pathoway signature, so Android cannot update "
                            + targetLabel + " in place.\n\nPathoway will remove the installed app first "
                            + "(its app data is erased), then open the installer for the patched APK.")
                    .setPositiveButton("UNINSTALL + INSTALL", (d, w) -> uninstallForResult())
                    .setNeutralButton("INSTALL ONLY", (d, w) -> installPatchedNow())
                    .setNegativeButton("Cancel", null)
                    .show();
        } else {
            installPatchedNow();
        }
    }

    private void uninstallForResult() {
        try {
            Intent i = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + targetPkg));
            i.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(i, REQ_UNINSTALL);
        } catch (Exception e) {
            setStatus("Could not open the uninstaller: " + e + ". Remove the app manually, then install again.");
        }
    }

    private void installPatchedNow() {
        if (lastOutFile == null || !lastOutFile.isFile()) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(outUri(), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            setStatus("No installer found. Open Download/Pathoway/" + lastOutName + " in Files or SideQuest.");
        } catch (Exception e) {
            setStatus("Install error: " + e);
        }
    }

    private void sharePatched() {
        if (lastOutFile == null || !lastOutFile.isFile()) return;
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/vnd.android.package-archive");
            i.putExtra(Intent.EXTRA_STREAM, outUri());
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share patched APK"));
        } catch (Exception e) {
            setStatus("Share error: " + e + ". The APK is also in Download/Pathoway/.");
        }
    }
}
