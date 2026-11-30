package dev.nnwreplace;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String TERMUX = "com.termux";
    private static final String RUN_PERMISSION = TERMUX + ".permission.RUN_COMMAND";
    private static final String PREFIX = "/data/data/com.termux/files/usr/bin/";
    private static final String HELP = "https://github.com/sonjilox/NNWReplace#quick-start";
    private static final String CLI_PATH = "$HOME/.nnwreplace/v0.5.2";
    private static final String LEGACY_CLI_PATH = "$HOME/.nnwreplace/v0.5.0";
    private static final String WATCH_CLI_PATH = "$HOME/.nnwreplace/v0.5.1";
    private static final String CLI_BASE = "https://raw.githubusercontent.com/sonjilox/"
            + "NNWReplace/v0.5.2/guest/";
    private static final String CONNECT_COMMAND = "mkdir -p ~/.termux && "
            + "touch ~/.termux/termux.properties && "
            + "sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' "
            + "~/.termux/termux.properties && "
            + "printf '\\nallow-external-apps=true\\n' >> ~/.termux/termux.properties && "
            + "termux-reload-settings";
    private static final int PICK_IMAGE = 40;
    private static final int GRANT_TERMUX = 41;
    private static final int BG = 0xff1d201c;
    private static final int WELL = 0xff111410;
    private static final int STROKE = 0xff4a4f43;
    private static final int TEXT = 0xfff3ebd7;
    private static final int MUTED = 0xffc1bcac;
    private static final int PLATE = 0xffe9dec4;
    private static final int INK = 0xff282a23;
    private static final int PHONE_LABEL = 0xff56564a;
    private static final int AMBER = 0xfff2a47c;
    private static final int READY = 0xffbfd39c;
    private static final int ERROR = 0xffffbdab;
    private static final int RUST = 0xffa43b20;
    private static final Typeface DISPLAY = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);
    private static final String[] PROFILES = {"Light", "Balanced", "High", "Maximum"};
    private static final int[] BUDGETS = {35, 50, 70, 80};
    private static final long MIB = 1024L * 1024L;

    private SharedPreferences state;
    private LinearLayout root;
    private TextView status;
    private ProgressBar progress;
    private VmConsole console;
    private ImageTransfer transfer;
    private long transferred, imageSize;
    private String transferError = "";
    private String displayError = "";
    private boolean displayConnected;
    private boolean manualConsole;
    private boolean displayTimedOut;
    private boolean diagnosticsRequested;
    private TextView displayStage;
    private Button markReady, retryDisplay;
    private boolean resumed;
    private boolean refreshNeeded;
    private int pickSlot;
    private int scrollY;
    private ScrollView dashboard;

    private final SharedPreferences.OnSharedPreferenceChangeListener resultListener =
            (preferences, key) -> {
                if (!"pending".equals(key) || preferences.getBoolean("pending", false)) return;
                String action = preferences.getString("action", "");
                boolean ok = preferences.getBoolean("resultOk", false);
                if ("diagnostics".equals(action)) {
                    onDiagnostics();
                    return;
                }
                if (isTransfer(action)) {
                    releaseTransfer();
                    String result = preferences.getString("result", "");
                    if (!ok && !transferError.isEmpty() && result.contains("transfer was interrupted")) {
                        preferences.edit().putString("result", transferError).apply();
                    }
                }
                if (ok && "start".equals(action) && resumed) {
                    openConsole();
                } else if (console == null || ("stop".equals(action) && ok)) {
                    showDashboard();
                } else {
                    showStatus(preferences.getString("result", ""), ok ? READY : ERROR);
                }
                if (ok && ("setup".equals(action) || isTransfer(action) || "remove".equals(action))) {
                    refreshNeeded = true;
                    if (resumed) refresh();
                }
            };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("vm", MODE_PRIVATE);
        ConsoleExit.recover(this, state);
        pickSlot = saved == null ? 13 : saved.getInt("pickSlot", 13);
        state.registerOnSharedPreferenceChangeListener(resultListener);
        showDashboard();
        if (pending()) {
            if (isTransfer(state.getString("action", ""))) {
                finishTransfer("The app closed during the transfer. Try importing again.", false);
            } else {
                scheduleTimeout(state.getInt("sequence", 0), state.getLong("deadline", 0));
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("pickSlot", pickSlot);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (console == null) showDashboard();
        if (console == null && (refreshNeeded || ready())) refresh();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        releaseTransfer();
        if (console != null) {
            console.close();
            ConsoleExit.finish(state);
        }
        state.unregisterOnSharedPreferenceChangeListener(resultListener);
        super.onDestroy();
    }

    private void refresh() {
        if (ready() && !pending() && run("inspect", 20000)) refreshNeeded = false;
    }

    private boolean pending() {
        return state.getBoolean("pending", false);
    }

    private boolean termuxInstalled() {
        return getPackageManager().getLaunchIntentForPackage(TERMUX) != null;
    }

    private boolean granted() {
        return checkSelfPermission(RUN_PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean ready() {
        return termuxInstalled() && granted() && state.getBoolean("ready", false);
    }

    private int dp(int size) {
        return Math.round(getResources().getDisplayMetrics().density * size);
    }

    private LinearLayout column() {
        var view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private void layout() {
        root = column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(root);
    }

    private GradientDrawable shape(int color, int radius) {
        var background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private TextView label(LinearLayout parent, String title, int size, int color, boolean bold) {
        var text = new TextView(this);
        text.setText(title);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setLineSpacing(dp(2), 1);
        if (bold) text.setTypeface(DISPLAY);
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private TextView caption(LinearLayout parent, String title, int color) {
        var text = label(parent, title, 11, color, false);
        text.setTypeface(MONO);
        text.setLetterSpacing(.09f);
        return text;
    }

    private void space(LinearLayout parent, int height) {
        parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }

    private void rule(LinearLayout parent, int color) {
        var line = new View(this);
        line.setBackgroundColor(color);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private Button button(LinearLayout parent, String title, boolean primary,
                          boolean enabled, Runnable action) {
        var button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(DISPLAY);
        button.setLetterSpacing(.018f);
        button.setTextColor(enabled && primary ? INK : enabled ? TEXT : MUTED);
        button.setMinHeight(dp(48));
        button.setMinimumWidth(0);
        button.setPadding(dp(9), dp(9), dp(9), dp(9));
        var border = shape(enabled && primary ? AMBER : WELL, 8);
        border.setStroke(dp(1), enabled && primary ? AMBER : STROKE);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ae906d), border, null));
        button.setEnabled(enabled);
        button.setOnClickListener(view -> action.run());
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        var params = new LinearLayout.LayoutParams(horizontal ? 0 : -1, -2, horizontal ? 1 : 0);
        params.topMargin = dp(8);
        if (horizontal && parent.getChildCount() > 0) params.leftMargin = dp(7);
        parent.addView(button, params);
        return button;
    }

    private LinearLayout row(LinearLayout parent) {
        var controls = new LinearLayout(this);
        parent.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        return controls;
    }

    private LinearLayout weightedColumn(LinearLayout parent) {
        var section = column();
        parent.addView(section, new LinearLayout.LayoutParams(0, -2, 1));
        return section;
    }

    private void showDashboard() {
        if (dashboard != null) scrollY = dashboard.getScrollY();
        if (console != null) {
            console.close();
            console = null;
            ConsoleExit.finish(state);
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        layout();
        boolean readyNow = ready();
        boolean running = readyNow && state.getBoolean("running", false);
        boolean busy = pending() && !"inspect".equals(state.getString("action", ""));
        int slot = state.getInt("slot", 13);
        String format = state.getString("image" + slot, "");
        var frame = column();
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(620));
        var frameParams = new LinearLayout.LayoutParams(width, -1);
        frameParams.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(frame, frameParams);
        dashboard = new ScrollView(this);
        dashboard.setFillViewport(true);
        dashboard.setClipToPadding(false);
        frame.addView(dashboard, new LinearLayout.LayoutParams(-1, 0, 1));
        var content = column();
        content.setPadding(dp(20), dp(18), dp(20), dp(24));
        dashboard.addView(content);

        showHeader(content, running ? "GUEST RUNNING" : readyNow ? "ENGINE READY" : "ENGINE OFFLINE",
                running || readyNow);
        space(content, 20);
        if (readyNow) showLab(content, slot, format, running, busy);
        else showSetup(content, busy);

        space(content, 14);
        var feedback = column();
        content.addView(feedback, new LinearLayout.LayoutParams(-1, -2));
        status = label(feedback, "", 14, READY, false);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(AMBER));
        progress.setIndeterminateTintList(ColorStateList.valueOf(AMBER));
        feedback.addView(progress, new LinearLayout.LayoutParams(-1, dp(10)));
        updateFeedback();
        if (state.contains(ConsoleExit.REPORT)) {
            button(feedback, "Previous app exit report", false, true, this::showExitReport);
        }
        String action = state.getString("action", "");
        if (busy && isTransfer(action)) {
            button(feedback, "import-sample".equals(action) ? "Cancel download" : "Cancel import",
                    false, true, this::cancelImport);
        }
        if (!busy && !state.getString("startError", "").isEmpty()) {
            button(feedback, "Boot diagnostics", false, true, this::showDiagnostics);
        }

        if (readyNow) {
            rule(frame, STROKE);
            var dock = column();
            dock.setPadding(dp(20), 0, dp(20), dp(10));
            frame.addView(dock, new LinearLayout.LayoutParams(-1, -2));
            if (running) {
                var actions = row(dock);
                button(actions, "Open guest console", true, !busy && state.contains("password"),
                        this::openConsole);
                button(actions, "Stop VM", false, !busy, () -> run("stop", 20000));
            } else if (format.isEmpty()) {
                button(dock, "Import image", true, !busy, () -> chooseImage(slot));
            } else {
                button(dock, "Boot Android " + slot, true, !busy, () -> startVm(slot));
            }
        }
        ScrollView current = dashboard;
        current.post(() -> {
            if (current != dashboard) return;
            current.scrollTo(0, scrollY);
            if (busy || (!"inspect".equals(state.getString("action", ""))
                    && !state.getBoolean("resultOk", true))) {
                revealFeedback();
            }
        });
    }

    private void showHeader(LinearLayout content, String stateLabel, boolean active) {
        var top = row(content);
        top.setGravity(Gravity.CENTER_VERTICAL);
        var brand = weightedColumn(top);
        var identity = label(brand, "NNWReplace", 25, TEXT, true);
        identity.setLetterSpacing(-.01f);
        var stateColumn = column();
        top.addView(stateColumn, new LinearLayout.LayoutParams(-2, -2));
        var stateMark = caption(stateColumn, "●  " + stateLabel, active ? READY : AMBER);
        stateMark.setGravity(Gravity.END);
    }

    private LinearLayout faceplate(LinearLayout content) {
        var front = column();
        front.setPadding(dp(14), dp(12), dp(14), dp(14));
        var surround = shape(PLATE, 13);
        surround.setStroke(dp(2), 0xffc7baa0);
        front.setBackground(surround);
        content.addView(front, new LinearLayout.LayoutParams(-1, -2));
        return front;
    }

    private int headingSize() {
        Configuration configuration = getResources().getConfiguration();
        return configuration.screenWidthDp < 350 || configuration.fontScale > 1.3f ? 34 : 41;
    }

    private void diagram(LinearLayout row, boolean connected, int width, int height) {
        if (getResources().getConfiguration().fontScale > 1.5f) return;
        row.addView(new SignalDiagram(this, connected),
                new LinearLayout.LayoutParams(dp(width), dp(height)));
    }

    private void showSetup(LinearLayout content, boolean busy) {
        boolean installed = termuxInstalled();
        var front = faceplate(content);
        var intro = row(front);
        intro.setGravity(Gravity.CENTER_VERTICAL);
        var wording = weightedColumn(intro);
        caption(wording, installed ? "STEP 2 / 2" : "STEP 1 / 2", PHONE_LABEL);
        label(wording, installed ? "Connect\nTermux" : "Install\nTermux", headingSize(), INK, true);
        diagram(intro, installed, 91, 112);
        space(front, 8);
        rule(front, 0xffc7baa0);
        space(front, 10);
        label(front, installed
                ? "Enable the connection in Termux once. NNWReplace installs QEMU after you grant access."
                : "Termux provides the engine that runs Android images on this phone.",
                15, INK, false);
        space(content, 12);
        if (installed) {
            label(content, "Copy the command, paste it in Termux and press Enter. "
                    + "Then return to NNWReplace.", 15, MUTED, false);
            button(content, "Copy command and open Termux", false, !busy, this::copyAndOpen);
            button(content, busy ? "Preparing the engine…" : "Connect and install",
                    true, !busy, this::install);
            if (!granted()) {
                button(content, "Open app permissions", false, !busy, this::openPermissions);
            }
            button(content, "Manual Termux mode", false, !busy, this::showManualMode);
        } else {
            label(content, "Install it from F-Droid, open it once, then return here.", 15, MUTED, false);
            button(content, "Get Termux", true, true,
                    () -> openLink("https://f-droid.org/packages/com.termux/"));
        }
        var guide = button(content, "Setup guide", false, !busy, () -> openLink(HELP));
        guide.setBackground(new RippleDrawable(ColorStateList.valueOf(0x304a4f43),
                shape(BG, 8), null));
        guide.setTextColor(MUTED);
    }

    private void showLab(LinearLayout content, int slot, String format, boolean running, boolean busy) {
        boolean hasImage = !format.isEmpty();
        var front = faceplate(content);
        var info = row(front);
        info.setGravity(Gravity.CENTER_VERTICAL);
        var wording = weightedColumn(info);
        caption(wording, "GUEST SLOT", PHONE_LABEL);
        var heading = label(wording, "Android " + slot, headingSize(), INK, true);
        heading.setLetterSpacing(-.018f);
        label(wording, hasImage ? format.toUpperCase(Locale.ROOT) + " image installed" : "No image installed",
                14, hasImage ? INK : PHONE_LABEL, true);
        diagram(info, hasImage, 75, 82);
        space(front, 10);
        var slots = row(front);
        for (int version = 13; version <= 17; version++) {
            int target = version;
            boolean filled = !state.getString("image" + version, "").isEmpty();
            selectKey(slots, Integer.toString(version), "Android " + version
                    + (filled ? ", image installed" : ", empty"), version == slot, filled, !busy, true,
                    () -> {
                        if (target == slot) return;
                        state.edit().putInt("slot", target).apply();
                        showDashboard();
                    });
        }

        space(content, 17);
        if (hasImage && !running) {
            showPerformance(content, busy);
        } else if (!hasImage && !running) {
            caption(content, "IMAGE FORMAT", AMBER);
            label(content, "Bootable x86-64 ISO or QCOW2.", 16, TEXT, true);
            if (slot == 13) button(content, "Try Android 13", false, !busy,
                    this::confirmSample);
        }
        if (!running) {
            space(content, 8);
            var tools = row(content);
            if (hasImage) button(tools, "Remove image", false, !busy, () -> confirmRemove(slot));
            button(tools, "Setup & help", false, !busy, this::showHelp);
        }
    }

    private void showPerformance(LinearLayout content, boolean busy) {
        int selection = state.getInt("budget", 1);
        int[] limits = resourceLimits();
        var metrics = row(content);
        var ram = weightedColumn(metrics);
        var cpu = weightedColumn(metrics);
        caption(ram, "GUEST MEMORY", AMBER);
        label(ram, String.format(Locale.ROOT, "%.1f GiB", limits[0] / 1024.0), 31, TEXT, true);
        caption(cpu, "VIRTUAL CORES", AMBER);
        label(cpu, Integer.toString(limits[1]), 31, TEXT, true);
        space(content, 6);
        rule(content, STROKE);
        space(content, 11);
        caption(content, "PERFORMANCE PROFILE", MUTED);
        label(content, PROFILES[selection], 18, TEXT, true);
        space(content, 6);
        var selector = row(content);
        for (int index = 0; index < BUDGETS.length; index++) {
            int target = index;
            selectKey(selector, BUDGETS[index] + "%", PROFILES[index] + ", " + BUDGETS[index]
                    + " percent", index == selection, false, !busy, false, () -> {
                        if (target == selection) return;
                        state.edit().putInt("budget", target).apply();
                        showDashboard();
                    });
        }
        if (limits[0] < 1536) {
            space(content, 8);
            label(content, "Free up memory before booting a guest.", 14, ERROR, false);
        }
    }

    private void selectKey(LinearLayout row, String title, String spoken, boolean active,
                           boolean filled, boolean enabled, boolean light, Runnable action) {
        var key = new Button(this);
        key.setAllCaps(false);
        key.setText(light ? title + "\n" + (filled ? "●" : "\u00a0") : title);
        key.setTypeface(MONO);
        key.setTextSize(14);
        key.setTextColor(active ? light ? TEXT : INK : light ? INK : TEXT);
        key.setPadding(dp(2), 0, dp(2), 0);
        key.setMinHeight(dp(49));
        key.setMinimumWidth(0);
        key.setSelected(active);
        key.setEnabled(enabled);
        key.setContentDescription(spoken + (active ? ", selected" : ""));
        var enclosure = shape(active ? light ? INK : AMBER : light ? 0xffd8cbb0 : WELL, 6);
        enclosure.setStroke(dp(1), active && light ? RUST : light ? 0xffb7a88c : STROKE);
        key.setBackground(new RippleDrawable(ColorStateList.valueOf(0x43736b53), enclosure, null));
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) params.leftMargin = dp(5);
        row.addView(key, params);
        key.setOnClickListener(view -> action.run());
    }

    private void showHelp() {
        new AlertDialog.Builder(this).setTitle("Emulator setup")
                .setItems(new String[]{"Check Termux packages", "Open setup guide", "Boot diagnostics"},
                        (dialog, choice) -> {
                            if (choice == 0) install();
                            else if (choice == 1) openLink(HELP);
                            else showDiagnostics();
                        }).setNegativeButton("Close", null).show();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (console == null) showDashboard();
    }

    private int[] resourceLimits() {
        var info = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(info);
        int percent = BUDGETS[state.getInt("budget", 1)];
        long reserve = Math.max(1536, info.threshold / MIB + 512);
        long ram = Math.min(Math.min(info.totalMem / MIB * percent / 100, 8192),
                info.availMem / MIB - reserve);
        int vcpus = Runtime.getRuntime().availableProcessors() * percent / 100;
        return new int[]{info.lowMemory ? 0 : (int) Math.max(0, ram / 128 * 128),
                Math.min(6, Math.max(1, vcpus))};
    }

    private void updateFeedback() {
        String action = state.getString("action", "");
        boolean busy = pending() && !"inspect".equals(action);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            boolean measuring = isTransfer(action) && imageSize > 0;
            progress.setIndeterminate(!measuring);
            if (measuring) progress.setProgress((int) Math.min(100, transferred * 100 / imageSize));
            switch (action) {
                case "setup":
                    showStatus("Checking Termux and installing missing packages…", READY);
                    break;
                case "import-sample":
                    showStatus(transferred >= imageSize
                            ? "Verifying SHA-256 and preparing the boot image…"
                            : String.format(Locale.ROOT, "Downloading Android 13 · %.2f of %.2f GB",
                                    transferred / 1e9, imageSize / 1e9), READY);
                    break;
                case "import-stream":
                    showStatus(String.format(Locale.ROOT, "Importing image · %d MiB copied",
                            transferred / MIB), READY);
                    break;
                case "start":
                    showStatus("Starting QEMU…", READY);
                    break;
                case "diagnostics":
                    showStatus("Reading the QEMU log…", READY);
                    break;
                default:
                    showStatus("Updating the virtual machine…", READY);
            }
            return;
        }

        String message = state.getString("result", "");
        if (message.equals("QEMU is ready.")) {
            message = "";
        }
        if (message.contains("allow-external-apps")) {
            message = "Run the connection command in Termux, then tap Connect and install again.";
        }
        showStatus(message, state.getBoolean("resultOk", false) ? READY : ERROR);
    }

    private void showStatus(String message, int color) {
        if (status == null) return;
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        status.setTextColor(color);
        status.setText(message);
        if (color == ERROR && !message.isEmpty()) status.post(this::revealFeedback);
    }

    private void revealFeedback() {
        if (dashboard != null && status != null && status.isShown()) {
            status.requestRectangleOnScreen(new android.graphics.Rect(
                    0, 0, status.getWidth(), status.getHeight()), true);
        }
    }

    private void startVm(int slot) {
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE) {
            showStatus("The phone is too hot. Try again after it cools down.", ERROR);
            return;
        }
        int[] limits = resourceLimits();
        if (limits[0] < 1536) {
            showStatus("Close memory-intensive apps and try again.", ERROR);
            return;
        }
        String password = String.format(Locale.ROOT, "%08x", new SecureRandom().nextInt());
        run("start", 20000, Integer.toString(slot), Integer.toString(limits[0]),
                Integer.toString(limits[1]), password);
    }

    private void install() {
        if (!granted()) {
            requestPermissions(new String[]{RUN_PERMISSION}, GRANT_TERMUX);
            return;
        }
        run("setup", 15 * 60 * 1000);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != GRANT_TERMUX) return;
        if (granted()) {
            root.post(this::install);
        } else {
            showStatus("Termux access was not granted. If Android does not show it in "
                    + "App permissions, use Manual Termux mode.", ERROR);
        }
    }

    private void openPermissions() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    private void copyAndOpen() {
        copyIntoTermux("NNWReplace connection", CONNECT_COMMAND);
    }

    private void copyIntoTermux(String label, String command) {
        var clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText(label, command));
        openTermux();
    }

    private void openTermux() {
        Intent terminal = getPackageManager().getLaunchIntentForPackage(TERMUX);
        if (terminal != null) startActivity(terminal);
        else showStatus("Install Termux before using the terminal command.", ERROR);
    }

    private void showManualMode() {
        boolean hasKey = state.contains("manualPassword");
        String[] options = hasKey
                ? new String[]{"Open guest display", "Copy start command", "Stop in Termux"}
                : new String[]{"Copy start command"};
        new AlertDialog.Builder(this).setTitle("Manual Termux mode")
                .setItems(options, (dialog, choice) -> {
                    if (!hasKey || choice == 1) chooseManualImage();
                    else if (choice == 0) openManualConsole();
                    else copyManualStop();
                })
                .setNegativeButton("Close", null).show();
    }

    private void chooseManualImage() {
        new AlertDialog.Builder(this).setTitle("Start in Termux")
                .setItems(new String[]{"Android 13 sample (2.34 GB)", "An image already imported"},
                        (dialog, choice) -> {
                            if (choice == 0) copyManualStart(13, true);
                            else new AlertDialog.Builder(this).setTitle("Choose the imported slot")
                                    .setItems(new String[]{"Android 13", "Android 14", "Android 15",
                                            "Android 16", "Android 17"},
                                            (picker, slot) -> copyManualStart(13 + slot, false))
                                    .show();
                        }).setNegativeButton("Cancel", null).show();
    }

    private void copyManualStart(int slot, boolean sample) {
        int[] limits = resourceLimits();
        if (sample) {
            limits[0] = Math.min(limits[0], 3072);
            limits[1] = Math.min(limits[1], 2);
        }
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE || limits[0] < 1536) {
            showStatus("Free up memory or let the phone cool down before starting a guest.", ERROR);
            return;
        }
        String password = String.format(Locale.ROOT, "%08x", new SecureRandom().nextInt());
        String command = "pkg install -y python qemu-system-x86-64-headless coreutils curl"
                + " && mkdir -p \"" + CLI_PATH + "\"";
        for (String file : new String[]{"nnwreplace.py", "bliss-live.json", "bliss-live.cfg"}) {
            command += " && curl -fLsS --proto '=https' --proto-redir '=https' "
                    + CLI_BASE + file + " -o \"" + CLI_PATH + "/" + file + "\"";
        }
        String cli = "python \"" + CLI_PATH + "/nnwreplace.py\" ";
        command += (sample ? " && " + cli + "sample" : "") + " && " + cli + "start "
                + slot + " " + limits[0] + " " + limits[1] + " " + password + " --watch";
        String startCommand = command;
        new AlertDialog.Builder(this).setTitle("Run the start command")
                .setMessage("Paste the copied command into Termux and press Enter. "
                        + (sample ? "Sample starts with " + limits[0] + " MiB and " + limits[1]
                                + " vCPU. If the slot is empty, the sample needs 2.88 GB free. " : "")
                        + "Wait for VM started. Return here and choose Open guest display.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Copy and open Termux", (dialog, which) -> {
                    state.edit().putString("manualPassword", password)
                            .remove("manualAndroidReady").apply();
                    copyIntoTermux("NNWReplace manual start", startCommand);
                }).show();
    }

    private String manualCommand(String arguments, String legacyArguments) {
        String current = "\"" + CLI_PATH + "/nnwreplace.py\"";
        String previous = "\"" + WATCH_CLI_PATH + "/nnwreplace.py\"";
        return "if [ -f " + current + " ]; then python " + current + " " + arguments
                + "; elif [ -f " + previous + " ]; then python " + previous + " " + arguments
                + "; else python \"" + LEGACY_CLI_PATH + "/nnwreplace.py\" "
                + legacyArguments + "; fi";
    }

    private void copyManualStop() {
        new AlertDialog.Builder(this).setTitle("Stop in Termux")
                .setMessage("Press Ctrl+C in the Termux session running the VM. "
                        + "You can also paste the stop command into a new Termux session.")
                .setNegativeButton("Close", null)
                .setNeutralButton("Open Termux", (dialog, which) -> openTermux())
                .setPositiveButton("Copy stop command", (dialog, which) -> copyIntoTermux(
                        "NNWReplace manual stop", manualCommand("stop", "stop"))).show();
    }

    private void openManualConsole() {
        openConsole(state.getString("manualPassword", ""), true);
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException error) {
            showStatus("Open this address in a browser:\n" + url, ERROR);
        }
    }

    private void chooseImage(int slot) {
        pickSlot = slot;
        var picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        startActivityForResult(picker, PICK_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_IMAGE || resultCode != RESULT_OK || data == null
                || data.getData() == null) return;
        Uri image = data.getData();
        root.post(() -> importImage(image));
    }

    private void importImage(Uri image) {
        if (pending() && !"inspect".equals(state.getString("action", ""))) {
            showStatus("Wait for the current task to finish before importing an image.", ERROR);
            return;
        }
        long size = -1;
        try (var metadata = getContentResolver().query(image,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (metadata != null && metadata.moveToFirst() && !metadata.isNull(0)) {
                size = metadata.getLong(0);
            }
        } catch (RuntimeException ignored) {
            // Some document providers do not expose the byte count.
        }

        startTransfer("import-stream", pickSlot, size,
                () -> getContentResolver().openInputStream(image));
    }

    private void confirmSample() {
        try {
            String metadata = assetText("bliss-live.json");
            var sample = new JSONObject(metadata);
            long size = sample.getLong("size");
            long required = size + 512 * MIB;
            String profile = assetText("bliss-live.cfg");
            if (new StatFs(getFilesDir().getPath()).getAvailableBytes() < required) {
                showStatus(String.format(Locale.ROOT,
                        "Free up at least %.2f GB to download Android 13.", required / 1e9), ERROR);
                return;
            }
            new AlertDialog.Builder(this).setTitle("Try Android 13")
                    .setMessage(String.format(Locale.ROOT,
                            "Download Bliss OS FOSS (%.2f GB). Keep this app open. "
                            + "The sample needs %.2f GB free, including working space. "
                            + "NNWReplace verifies the download and adds it to slot 13.",
                            size / 1e9, required / 1e9))
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Download", (dialog, which) -> startTransfer(
                            "import-sample", 13, size,
                            () -> SampleImage.open(sample.optString("url"), size), metadata, profile))
                    .show();
        } catch (IOException | JSONException | IllegalArgumentException error) {
            showStatus("Could not read the Android 13 sample details.", ERROR);
        }
    }

    private static boolean isTransfer(String action) {
        return "import-stream".equals(action) || "import-sample".equals(action);
    }

    private void startTransfer(String action, int slot, long size, ImageTransfer.Source source,
                               String... extra) {
        if (pending() && !"inspect".equals(state.getString("action", ""))) return;
        imageSize = size;
        transferred = 0;
        transferError = "";
        try {
            ImageTransfer current = new ImageTransfer();
            transfer = current;
            current.start(source, bytes -> runOnUiThread(() -> {
                if (transfer != current || console != null) return;
                transferred = bytes;
                updateFeedback();
            }), error -> runOnUiThread(() -> {
                if (transfer != current || !"import-sample".equals(action)) return;
                String detail = error.getMessage();
                transferError = "The download stopped"
                        + (detail == null || detail.isBlank() ? "." : ": " + detail);
            }));
            String[] args = new String[4 + extra.length];
            args[0] = Integer.toString(slot);
            args[1] = Integer.toString(current.port());
            args[2] = current.token();
            args[3] = Long.toString(imageSize);
            System.arraycopy(extra, 0, args, 4, extra.length);
            int minutes = "import-sample".equals(action) ? 120 : 30;
            if (!run(action, minutes * 60 * 1000, args)) releaseTransfer();
        } catch (IOException error) {
            showStatus("Could not open the local image transfer. Try again.", ERROR);
        }
    }

    private void cancelImport() {
        boolean sample = "import-sample".equals(state.getString("action", ""));
        finishTransfer(sample ? "Download canceled." : "Import canceled.", true);
        refresh();
    }

    private void finishTransfer(String message, boolean ok) {
        releaseTransfer();
        state.edit().putInt("sequence", state.getInt("sequence", 0) + 1)
                .putString("result", message).putBoolean("resultOk", ok)
                .putBoolean("pending", false).apply();
    }

    private void releaseTransfer() {
        if (transfer != null) {
            transfer.close();
            transfer = null;
        }
    }

    private void confirmRemove(int slot) {
        new AlertDialog.Builder(this).setTitle("Remove Android " + slot + " image?")
                .setMessage("This deletes the copy stored in the emulator.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) ->
                        run("remove", 20000, Integer.toString(slot))).show();
    }

    private String assetText(String path) throws IOException {
        try (var input = getAssets().open(path)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private boolean run(String action, int timeout, String... args) {
        if (pending()) {
            String current = state.getString("action", "");
            if (!("inspect".equals(current) && !"inspect".equals(action))
                    && !("diagnostics".equals(current) && "stop".equals(action))) return false;
            if ("diagnostics".equals(current)) diagnosticsRequested = false;
        }
        if (!termuxInstalled() || !granted()) {
            showDashboard();
            return false;
        }
        int sequence = state.getInt("sequence", 0) + 1;
        try {
            boolean setup = "setup".equals(action);
            String asset = setup ? "setup.sh" : "nnwreplace.py";
            String stdin = assetText(asset);
            var reply = new Intent(this, TermuxResult.class).putExtra("sequence", sequence);
            var callback = PendingIntent.getBroadcast(this, sequence, reply,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
            String[] command = new String[args.length + 2];
            command[0] = "-";
            command[1] = action;
            System.arraycopy(args, 0, command, 2, args.length);
            Intent request = new Intent(TERMUX + ".RUN_COMMAND")
                    .setClassName(TERMUX, TERMUX + ".app.RunCommandService")
                    .putExtra(TERMUX + ".RUN_COMMAND_PATH", PREFIX + (setup ? "bash" : "python"))
                    .putExtra(TERMUX + ".RUN_COMMAND_ARGUMENTS", setup ? new String[]{"-s"} : command)
                    .putExtra(TERMUX + ".RUN_COMMAND_STDIN", stdin)
                    .putExtra(TERMUX + ".RUN_COMMAND_RUNNER", "app-shell")
                    .putExtra(TERMUX + ".RUN_COMMAND_BACKGROUND", true)
                    .putExtra(TERMUX + ".RUN_COMMAND_COMMAND_LABEL", "NNWReplace")
                    .putExtra(TERMUX + ".RUN_COMMAND_PENDING_INTENT", callback);
            long deadline = System.currentTimeMillis() + timeout;
            var edit = state.edit().putInt("sequence", sequence).putString("action", action)
                    .putBoolean("pending", true).putLong("deadline", deadline);
            if ("start".equals(action)) edit.putString("nextPassword", args[3]);
            edit.apply();
            if (console == null) showDashboard();
            else if ("stop".equals(action)) showStatus("Stopping the virtual machine…", READY);
            if (startForegroundService(request) == null) throw new IOException("Termux service unavailable");
            scheduleTimeout(sequence, deadline);
            return true;
        } catch (IOException | RuntimeException error) {
            String message = "Could not connect to Termux. Open it once and check app permissions.";
            var failure = state.edit().putInt("sequence", sequence).putString("action", action);
            if ("diagnostics".equals(action)) {
                failure.putString("diagnostics", message).putBoolean("diagnosticsOk", false);
            } else {
                failure.putString("result", message).putBoolean("resultOk", false);
                if ("start".equals(action)) failure.putString("startError", message);
            }
            failure.putBoolean("pending", false).apply();
            showStatus(state.getString("result", ""), ERROR);
            return false;
        }
    }

    private void scheduleTimeout(int sequence, long deadline) {
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            if (isDestroyed() || sequence != state.getInt("sequence", 0) || !pending()) return;
            String action = state.getString("action", "");
            String message = isTransfer(action) ? "The image transfer timed out. Try again."
                    : "Termux did not respond. Open it and check the emulator setup.";
            var failure = state.edit().putInt("sequence", sequence + 1);
            if ("diagnostics".equals(action)) {
                failure.putString("diagnostics", message).putBoolean("diagnosticsOk", false);
            } else {
                failure.putString("result", message).putBoolean("resultOk", false);
                if ("start".equals(action)) failure.putString("startError", message);
            }
            failure.putBoolean("pending", false).apply();
        }, Math.max(0, deadline - System.currentTimeMillis()));
    }

    private void openConsole() {
        openConsole(state.getString("password", ""), false);
    }

    private void openConsole(String password, boolean manual) {
        if (console != null || password.isEmpty()) return;
        manualConsole = manual;
        ConsoleExit.begin(state);
        dashboard = null;
        layout();
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            view.setPadding(dp(12) + bars.left, dp(12) + bars.top,
                    dp(12) + bars.right, dp(12) + bars.bottom);
            return insets;
        });
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showHeader(root, manual ? "MANUAL CONSOLE" : "QEMU STARTED", !manual);
        space(root, 6);
        displayStage = caption(root, "CONNECTING DISPLAY", AMBER);
        space(root, 8);
        displayConnected = false;
        displayTimedOut = false;
        displayError = "";
        console = new VmConsole(this, password, this::onDisplayFrame, this::onDisplayStage,
                this::onDisplayError);
        var screen = new android.widget.FrameLayout(this);
        screen.setPadding(dp(2), dp(2), dp(2), dp(2));
        screen.setBackground(shape(STROKE, 8));
        screen.addView(console, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(screen, new LinearLayout.LayoutParams(-1, 0, 1f));
        var controls = row(root);
        button(controls, "Lab", false, true, this::leaveConsole);
        button(controls, "Back", false, true, () -> console.key(0xff1b));
        button(controls, "Type", false, true, this::typeInGuest);
        if (manual) {
            button(controls, "Stop VM", true, true, this::copyManualStop);
        } else {
            button(controls, "Stop VM", true, true, () -> run("stop", 20000));
        }
        var bootActions = row(root);
        markReady = button(bootActions, "Mark Android ready", false, true, this::confirmGuestReady);
        markReady.setVisibility(View.GONE);
        retryDisplay = button(bootActions, "Retry display", false, true, () -> {
            if (console != null) console.close();
            console = null;
            openConsole(password, manual);
        });
        retryDisplay.setVisibility(View.GONE);
        button(bootActions, "Boot diagnostics", false, true, this::showDiagnostics);
        space(root, 6);
        status = label(root, "Waiting for the first display frame…", 13, MUTED, false);
        console.connect();
    }

    private String readyKey() {
        return manualConsole ? "manualAndroidReady" : "androidReady";
    }

    private void onDisplayFrame() {
        displayConnected = true;
        ConsoleExit.firstFrame(state);
        if (state.getBoolean(readyKey(), false)) {
            displayStage.setText("ANDROID READY · CONFIRMED");
            displayStage.setTextColor(READY);
            showStatus("", MUTED);
        } else {
            displayStage.setText("DISPLAY CONNECTED");
            displayStage.setTextColor(READY);
            showStatus("When you see Android's home screen, mark it ready.", MUTED);
            markReady.setVisibility(View.VISIBLE);
            VmConsole current = console;
            root.postDelayed(() -> {
                if (console == current && displayConnected
                        && !state.getBoolean(readyKey(), false)
                        && !(pending() && "stop".equals(state.getString("action", "")))) {
                    displayTimedOut = true;
                    showStatus("Android has not been confirmed yet. Watch the display or open Boot diagnostics.",
                            AMBER);
                }
            }, 3 * 60 * 1000);
        }
    }

    private void confirmGuestReady() {
        if (!displayConnected) return;
        new AlertDialog.Builder(this).setTitle("Is Android ready?")
                .setMessage("Confirm when you can use the Android home screen.")
                .setNegativeButton("Keep waiting", null)
                .setPositiveButton("Confirm", (dialog, which) -> {
                    if (!displayConnected) return;
                    state.edit().putBoolean(readyKey(), true).apply();
                    markReady.setVisibility(View.GONE);
                    displayStage.setText("ANDROID READY · CONFIRMED");
                    showStatus("", MUTED);
                }).show();
    }

    private void onDisplayStage(String message) {
        if (!(pending() && "stop".equals(state.getString("action", "")))) {
            showStatus(message, MUTED);
        }
    }

    private void onDisplayError(String reason) {
        displayConnected = false;
        displayError = reason;
        if (pending() && "stop".equals(state.getString("action", ""))) return;
        markReady.setVisibility(View.GONE);
        retryDisplay.setVisibility(View.VISIBLE);
        displayStage.setText("DISPLAY UNAVAILABLE");
        displayStage.setTextColor(ERROR);
        showStatus(reason, ERROR);
        if (!manualConsole && resumed && !pending()) run("diagnostics", 20000);
    }

    private void showExitReport() {
        String report = state.getString(ConsoleExit.REPORT, "");
        if (report.isEmpty()) return;
        new AlertDialog.Builder(this).setTitle("Previous app exit")
                .setMessage(report)
                .setNegativeButton("Close", null)
                .setPositiveButton("Copy report", (dialog, which) ->
                        getSystemService(ClipboardManager.class).setPrimaryClip(
                                ClipData.newPlainText("NNWReplace app exit", report)))
                .show();
    }

    private void showDiagnostics() {
        if (console != null && manualConsole) {
            new AlertDialog.Builder(this).setTitle("Boot diagnostics")
                    .setMessage((displayError.isEmpty() ? "" : displayError + "\n\n")
                            + "Open a new Termux session and paste the copied command to see the VM state, "
                            + "local display response, and recent log.")
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Copy diagnostics command", (dialog, which) -> copyIntoTermux(
                            "NNWReplace manual diagnostics",
                            manualCommand("diagnostics --probe", "diagnostics")))
                    .show();
            return;
        }
        if (pending() && "diagnostics".equals(state.getString("action", ""))) {
            diagnosticsRequested = true;
            return;
        }
        diagnosticsRequested = true;
        if (!run("diagnostics", 20000)) diagnosticsRequested = false;
    }

    private void onDiagnostics() {
        String raw = state.getString("diagnostics", "");
        boolean ok = state.getBoolean("diagnosticsOk", false);
        String log = "", vm = "unknown", vnc = "unknown";
        if (ok) {
            try {
                var report = new JSONObject(raw);
                vm = report.getString("vm");
                vnc = report.getString("display");
                log = report.getString("log");
            } catch (JSONException error) {
                raw = "Could not read the QEMU diagnostics.";
                ok = false;
            }
        }
        if (diagnosticsRequested && resumed) {
            String guestStatus = displayConnected ? "Display connected." : displayError;
            String startError = state.getString("startError", "");
            String report = (guestStatus.isEmpty() ? "" : guestStatus + "\n")
                    + (displayTimedOut && !state.getBoolean(readyKey(), false)
                            ? "Android boot has not been confirmed.\n" : "")
                    + (startError.isEmpty() ? "" : startError + "\n")
                    + (ok ? "QEMU: " + vm + "\nLocal display: " + vnc + "\n\n"
                        + (log.isEmpty() ? "The QEMU host log is empty." : log) : raw);
            new AlertDialog.Builder(this).setTitle("Boot diagnostics").setMessage(report.strip())
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Copy diagnostics", (dialog, which) ->
                            getSystemService(ClipboardManager.class).setPrimaryClip(
                                    ClipData.newPlainText("NNWReplace boot diagnostics", report.strip())))
                    .show();
        } else if (console != null && !displayError.isEmpty() && !log.isEmpty()) {
            String lastLine = log.substring(log.lastIndexOf('\n') + 1);
            if (lastLine.length() > 160) lastLine = lastLine.substring(0, 160) + "…";
            showStatus(displayError + "\n" + lastLine, ERROR);
        }
        diagnosticsRequested = false;
        if (console == null) showDashboard();
    }

    private void leaveConsole() {
        showDashboard();
        refresh();
    }

    private void typeInGuest() {
        var field = new EditText(this);
        field.setSingleLine();
        field.setHint("Text in the Latin alphabet");
        var dialog = new AlertDialog.Builder(this).setTitle("Type in the guest")
                .setView(field).setPositiveButton("Send", (d, w) -> {
                    if (console != null) console.type(field.getText().toString());
                }).setNegativeButton("Cancel", null).create();
        field.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (console != null && event.getKeyCode() != KeyEvent.KEYCODE_BACK
                && console.keyboard(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (console != null) leaveConsole();
        else super.onBackPressed();
    }
}
