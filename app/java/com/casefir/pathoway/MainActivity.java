package com.casefir.pathoway;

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
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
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
    private static final int BG = Color.rgb(8, 11, 14);
    private static final int CARD = Color.rgb(18, 24, 30);
    private static final int CARD_SEL = Color.rgb(20, 56, 58);
    private static final int LINE = Color.rgb(34, 46, 56);
    private static final int TEAL = Color.rgb(34, 224, 192);
    private static final int TEAL_DIM = Color.rgb(18, 120, 108);
    private static final int TEXT = Color.rgb(238, 243, 246);
    private static final int MUTED = Color.rgb(150, 166, 178);
    private static final int WARN = Color.rgb(255, 170, 80);
    private static final int DANGER = Color.rgb(255, 96, 96);

    private static final int REQ_PICK_APK = 40;
    private static final int REQ_PICK_LIB = 41;
    private static final int REQ_UNINSTALL = 42;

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

    private final List<Button> menuButtons = new ArrayList<>();
    private final List<Button> gameButtons = new ArrayList<>();
    private LinearLayout gameList;
    private TextView targetInfo, menuInfo, shieldInfo, statusText, resultText;
    private CheckBox shieldCheck;
    private Button buildButton, installButton, shareButton;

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

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildUi());
        refreshMenuSelection();
    }

    private TextView label(String text, int sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button button(String text, int bg) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setAllCaps(false);
        b.setAllCaps(false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), LINE);
        b.setBackground(g);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setMinHeight(dp(48));
        return b;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), LINE);
        c.setBackground(g);
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(14));
        c.setLayoutParams(lp);
        return c;
    }

    private TextView sectionTitle(String text) {
        TextView tv = label(text, 13, TEAL, true);
        tv.setLetterSpacing(0.08f);
        tv.setPadding(0, 0, 0, dp(8));
        return tv;
    }

    private void setCardBg(Button b, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(selected ? CARD_SEL : Color.rgb(24, 32, 40));
        g.setCornerRadius(dp(8));
        g.setStroke(dp(selected ? 2 : 1), selected ? TEAL : LINE);
        b.setBackground(g);
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(20), dp(24), dp(28));
        scroll.addView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("PATHOWAY", 32, TEAL, true);
        title.setLetterSpacing(0.12f);
        header.addView(title);
        TextView ver = label("  v" + Injector.VERSION, 14, MUTED, false);
        header.addView(ver);
        root.addView(header);

        TextView sub = label("Mod menu injector for Gorilla Tag fangames. Standalone Quest, arm64, no root.",
                14, MUTED, false);
        sub.setPadding(0, dp(4), 0, dp(12));
        root.addView(sub);

        Button siteBtn = button("Open Pathoway site  (casefir.github.io/Pathoway)", Color.rgb(20, 32, 38));
        siteBtn.setOnClickListener(v -> {
            try {
                Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse("https://casefir.github.io/Pathoway/"));
                browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(browser);
            } catch (Exception e) {
                setStatus("Could not open site: " + e);
            }
        });
        LinearLayout.LayoutParams siteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        siteBtn.setLayoutParams(siteLp);
        root.addView(siteBtn);
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(1, dp(14)));
        root.addView(gap);

        /* ---- Step 1: target APK ---- */
        LinearLayout c1 = card();
        c1.addView(sectionTitle("01 / TARGET FANGAME APK"));
        targetInfo = label("No APK selected.", 14, TEXT, false);
        targetInfo.setPadding(0, 0, 0, dp(8));
        c1.addView(targetInfo);

        Button scanBtn = button("Scan installed apps", Color.rgb(24, 34, 42));
        scanBtn.setOnClickListener(v -> scanApps());
        c1.addView(scanBtn);
        gameList = new LinearLayout(this);
        gameList.setOrientation(LinearLayout.VERTICAL);
        gameList.setPadding(0, dp(6), 0, dp(2));
        c1.addView(gameList);

        Button pickApk = button("Pick an APK file...", Color.rgb(24, 34, 42));
        pickApk.setOnClickListener(v -> pickFile(REQ_PICK_APK, new String[]{
                "application/vnd.android.package-archive", "application/zip", "application/octet-stream"}));
        c1.addView(pickApk);
        root.addView(c1);

        /* ---- Step 2: mod menu lib ---- */
        LinearLayout c2 = card();
        c2.addView(sectionTitle("02 / MOD MENU LIBRARY"));
        TextView hint2 = label("Pre-made menus made by Pathoway, or load your own arm64 .so library.",
                13, MUTED, false);
        hint2.setPadding(0, 0, 0, dp(8));
        c2.addView(hint2);
        for (String[] p : PRESETS) {
            Button b = button(p[0] + "  -  " + p[2], Color.rgb(24, 32, 40));
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(3), 0, dp(3));
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                selectedPreset = p[0];
                refreshMenuSelection();
            });
            c2.addView(b);
            menuButtons.add(b);
        }
        Button pickLib = button("Load a custom .so library...", Color.rgb(24, 34, 42));
        pickLib.setOnClickListener(v -> pickFile(REQ_PICK_LIB, new String[]{"*/*"}));
        c2.addView(pickLib);
        menuInfo = label("", 14, TEAL, true);
        menuInfo.setPadding(0, dp(8), 0, 0);
        c2.addView(menuInfo);
        root.addView(c2);

        /* ---- Step 3: checksum shield ---- */
        LinearLayout c3 = card();
        c3.addView(sectionTitle("03 / CHECKSUM SHIELD"));
        shieldCheck = new CheckBox(this);
        shieldCheck.setText("Spoof APK checksum from the original file");
        shieldCheck.setTextColor(TEXT);
        shieldCheck.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        shieldCheck.setChecked(true);
        c3.addView(shieldCheck);
        TextView hint3 = label("Pathoway embeds the untouched original APK in the patched APK. "
                + "At runtime the shield makes every read of the game's APK return the original bytes, "
                + "so APK hash checks (MD5, SHA, CRC32, size) match the original checksum. "
                + "Cost: the patched APK is about 2x the original size.", 13, MUTED, false);
        hint3.setPadding(0, dp(2), 0, dp(8));
        c3.addView(hint3);
        shieldInfo = label("Select an APK to see its original checksum.", 13, TEXT, false);
        shieldInfo.setTextIsSelectable(true);
        c3.addView(shieldInfo);
        root.addView(c3);

        /* ---- Step 4: build ---- */
        LinearLayout c4 = card();
        c4.addView(sectionTitle("04 / BUILD PATCHED APK"));
        buildButton = button("BUILD PATCHED APK", TEAL_DIM);
        buildButton.setTextColor(Color.WHITE);
        buildButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        buildButton.setTypeface(Typeface.DEFAULT_BOLD);
        buildButton.setOnClickListener(v -> doBuild());
        c4.addView(buildButton);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        installButton = button("INSTALL PATCHED APK", Color.rgb(24, 34, 42));
        LinearLayout.LayoutParams lpI = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpI.setMargins(0, dp(8), dp(6), 0);
        installButton.setLayoutParams(lpI);
        installButton.setEnabled(false);
        installButton.setAlpha(0.5f);
        installButton.setOnClickListener(v -> installPatched());
        actions.addView(installButton);
        shareButton = button("SHARE / EXPORT", Color.rgb(24, 34, 42));
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lpS.setMargins(dp(6), dp(8), 0, 0);
        shareButton.setLayoutParams(lpS);
        shareButton.setEnabled(false);
        shareButton.setAlpha(0.5f);
        shareButton.setOnClickListener(v -> sharePatched());
        actions.addView(shareButton);
        c4.addView(actions);

        statusText = label("Idle. Pick a fangame APK and a mod menu library.", 13, MUTED, false);
        statusText.setPadding(0, dp(10), 0, 0);
        statusText.setTextIsSelectable(true);
        c4.addView(statusText);

        resultText = label("", 13, TEXT, false);
        resultText.setPadding(0, dp(8), 0, 0);
        resultText.setTextIsSelectable(true);
        c4.addView(resultText);
        root.addView(c4);

        TextView foot = label("After installing the patched APK: start the game, press X on the left controller "
                + "to open the menu. Stick moves the selection, left/right changes a value, A toggles the row.",
                13, MUTED, false);
        foot.setPadding(dp(4), dp(2), dp(4), 0);
        root.addView(foot);

        return scroll;
    }

    private void setStatus(String s) {
        if (statusText == null) return;
        runOnUiThread(() -> statusText.setText(s));
    }

    private void refreshMenuSelection() {
        for (int i = 0; i < menuButtons.size(); i++) {
            setCardBg(menuButtons.get(i), PRESETS[i][0].equals(selectedPreset) && customMenuFile == null);
        }
        if (customMenuFile != null) {
            menuInfo.setText("Selected: Custom - " + customMenuName + " (" + (customMenuFile.length() / 1024) + " KB)");
        } else {
            String desc = "";
            for (String[] p : PRESETS) if (p[0].equals(selectedPreset)) desc = p[2];
            menuInfo.setText("Selected: " + selectedPreset + "  [" + desc + "]");
        }
    }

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
            new Thread(() -> {
                try {
                    File tmp = new File(getCacheDir(), "target_pick.apk");
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         OutputStream out = new FileOutputStream(tmp)) {
                        copy(in, out);
                    }
                    runOnUiThread(() -> adoptTarget(tmp));
                } catch (Exception e) {
                    setStatus("Could not read APK: " + e);
                }
            }).start();
        } else if (requestCode == REQ_PICK_LIB) {
            setStatus("Copying custom library...");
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
                    runOnUiThread(() -> {
                        if (err != null) {
                            setStatus("Custom library rejected: " + err);
                            tmp.delete();
                            return;
                        }
                        customMenuFile = tmp;
                        customMenuName = Injector.sanitizeMenu(fname.replaceAll("(?i)\\.so$", "").replaceFirst("(?i)^lib", ""));
                        refreshMenuSelection();
                        setStatus("Loaded custom library " + fname + ".");
                    });
                } catch (Exception e) {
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
        targetInfo.setText("Selected: " + label + " (" + pkg + (version.isEmpty() ? "" : " v" + version) + ")"
                + (installed ? "  [installed app]" : ""));
        shieldInfo.setText("Hashing original APK...");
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
                            shieldInfo.setText("This APK already has Pathoway injected.");
                            targetInfo.setText("Selected: " + label + " (" + pkg + ") - already patched");
                        });
                        return;
                    }
                }
                // Compute checksums with the same engine helper via a tiny inline digest.
                String[] hashes = hashFile(apk);
                runOnUiThread(() -> {
                    origSha = hashes[0];
                    origMd5 = hashes[1];
                    origCrc = hashes[2];
                    origSize = apk.length();
                    StringBuilder notes = new StringBuilder();
                    if (!flags[0] && flags[1]) {
                        notes.append("\nNote: no libmain.so found; Pathoway will add a loader (best effort).");
                    }
                    if (!flags[2]) {
                        notes.append("\nNote: libil2cpp.so not found; IL2CPP mods may not work.");
                    }
                    if (installed) {
                        notes.append("\nInstalled app: after the build, tap REPLACE + INSTALL. "
                                + "Android removes the old app first.");
                    }
                    if (!note.isEmpty()) notes.append("\n" + note);
                    targetInfo.setText("Selected: " + label + " (" + pkg
                            + (version.isEmpty() ? "" : " v" + version) + ")"
                            + (installed ? "  [installed app]" : "") + "  -  "
                            + (apk.length() / (1024 * 1024)) + " MB" + notes);
                    shieldInfo.setText("Original checksum\n"
                            + "SHA-256  " + origSha + "\n"
                            + "MD5      " + origMd5 + "\n"
                            + "CRC32    " + origCrc + "\n"
                            + "Size     " + origSize + " bytes");
                    setStatus("Target ready: " + label + ". Pick a mod menu library and build.");
                });
            } catch (Exception e) {
                runOnUiThread(() -> shieldInfo.setText("Could not inspect APK: " + e));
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
                gameList.removeAllViews();
                gameButtons.clear();
                if (results.isEmpty()) {
                    gameList.addView(label("No installed apps found. Use \"Pick an APK file\" instead.", 13, MUTED, false));
                } else {
                    PackageManager pm = getPackageManager();
                    for (String[] item : results) {
                        String text = item[0] + "  (" + item[1] + ")";
                        if (item[3].equals("1")) text += "  -  Unity arm64";
                        if (Integer.parseInt(item[5]) > 0) text += "  -  split APK";
                        Button b = button(text, Color.rgb(24, 34, 42));
                        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        try {
                            Drawable icon = pm.getApplicationIcon(item[1]);
                            int s = dp(28);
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
        final String splitNote = splits > 0
                ? "Split APK app: only the base APK is patched. The patched APK may not install or run."
                : "";
        new Thread(() -> {
            try {
                File tmp = new File(getCacheDir(), "target_installed.apk");
                copyToCache(new File(sourceDir), tmp);
                runOnUiThread(() -> selectTarget(tmp, label, pkg, version, true, splitNote));
            } catch (Exception e) {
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
            installButton.setText(targetInstalled ? "REPLACE + INSTALL" : "INSTALL PATCHED APK");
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
        final boolean spoof = shieldCheck.isChecked();
        final File target = targetFile;
        final String label = targetLabel;
        final String pkg = targetPkg;
        final String version = targetVersion;

        building = true;
        buildButton.setEnabled(false);
        buildButton.setAlpha(0.6f);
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
                final String res = "Build OK: " + outName + "\n"
                        + "Menu: " + r.menuName + (r.spoof ? "  |  checksum shield: ON" : "  |  checksum shield: OFF") + "\n"
                        + "Original SHA-256: " + r.origSha256 + "\n"
                        + "Patched  SHA-256: " + r.patchedSha256 + "\n"
                        + "Patched size: " + (r.patchedSize / (1024 * 1024)) + " MB\n"
                        + (r.spoof
                            ? "The patched APK has a new checksum. At runtime the shield serves the original APK bytes, so the game's APK hash checks see the original checksum above.\n"
                            : "Checksum shield is off: the game sees the patched APK and its new checksum.\n")
                        + (targetInstalled
                            ? "REPLACE + INSTALL removes the installed app first (its data is erased), then opens the installer for the patched APK.\n"
                            : "")
                        + (exported != null ? "Saved to " + exported : "Saved in app files: " + outFile.getAbsolutePath());
                runOnUiThread(() -> {
                    building = false;
                    buildButton.setEnabled(true);
                    buildButton.setAlpha(1f);
                    setResultButtons(true);
                    statusText.setText("Patched APK is ready.");
                    resultText.setText(res);
                });
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> {
                    building = false;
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
