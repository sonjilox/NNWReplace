package dev.nnwreplace;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.security.SecureRandom;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int BACKGROUND = 0xff141522;
    private static final int SURFACE = 0xff202233;
    private static final int BLUE = 0xffc5bcff;
    private static final int TEXT = 0xfff5f2ff;
    private static final int MUTED = 0xffbdb9d0;
    private static final int LINE = 0xff303248;
    private static final int ERROR = 0xffffb5aa;
    private static final int[] BUDGETS = {35, 50, 70, 80};
    private static final long MIB = 1024L * 1024;
    private static final String TERMUX = "com.termux";
    private static final String TERMUX_DOWNLOAD = "https://f-droid.org/packages/com.termux/";
    private static final String RELEASE = "v0.7.0";
    private static final String RUNTIME = "$HOME/.nnwreplace/" + RELEASE;
    private static final String CLI = "python \"" + RUNTIME + "/nnwreplace.py\" ";
    private static final String RAW = "https://raw.githubusercontent.com/sonjilox/NNWReplace/"
            + RELEASE + "/guest/";

    private SharedPreferences state;
    private LinearLayout root;
    private LinearLayout body;
    private VmConsole console;
    private TextView displayStatus;
    private TextView displayHint;
    private Button retry;
    private boolean showPhoneCatalog;
    private long displayOpenedAt;
    private String displayError = "";
    private String page = "session";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("vm", MODE_PRIVATE);
        ConsoleExit.recover(this, state);
        if (saved != null) {
            page = saved.getString("page", "session");
            showPhoneCatalog = saved.getBoolean("showPhoneCatalog");
        }
        if ("catalog".equals(page)) showCatalog();
        else showSession();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putString("page", page);
        out.putBoolean("showPhoneCatalog", showPhoneCatalog);
        super.onSaveInstanceState(out);
    }

    @Override
    protected void onDestroy() {
        closeDisplay();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (console != null || !"session".equals(page)) showSession();
        else super.onBackPressed();
    }

    private void screen(String title, boolean back, boolean scroll) {
        root = column();
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(dp(16) + safe.left, dp(12) + safe.top,
                    dp(16) + safe.right, dp(12) + safe.bottom);
            return insets;
        });
        setContentView(root);
        var header = row(root);
        if (back) {
            var backButton = button(header, "‹", false, this::showSession);
            var backParams = new LinearLayout.LayoutParams(dp(48), dp(48));
            backParams.setMarginEnd(dp(12));
            backButton.setLayoutParams(backParams);
            backButton.setContentDescription("Back to session");
        }
        var heading = text(header, title, back ? 24 : 29, TEXT, true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        gap(root, 12);
        body = column();
        if (scroll) {
            var scroller = new ScrollView(this);
            scroller.setFillViewport(true);
            scroller.setVerticalScrollBarEnabled(false);
            scroller.addView(body);
            root.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        }
    }

    private void showSession() {
        closeDisplay();
        page = "session";
        screen("NNWReplace", false, true);
        boolean prepared = state.contains("manualPassword");
        var session = card(body);
        var hero = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff393262, 0xff242238, 0xff222337});
        hero.setCornerRadius(dp(24));
        session.setBackground(hero);
        var badge = text(session, "TERMUX  /  MANUAL", 12, BLUE, true);
        badge.setLetterSpacing(0.08f);
        gap(session, 8);
        text(session, state.getString("lastImage", prepared ? "Guest session" : "Start a virtual machine"),
                26, TEXT, true);
        gap(session, 4);
        text(session, prepared ? "When Termux shows VM started, open the guest display here."
                : "Choose a bootable image to prepare a launch command for Termux.", 15, MUTED, false);
        gap(session, 10);
        if (prepared) button(session, "Open guest display", true, this::openDisplay);
        button(session, "Choose an image", !prepared, this::showImageCatalog);
        button(session, "Open Termux", false, this::openTermux);
        gap(body, 16);

        var resources = card(body);
        text(resources, "Performance", 19, TEXT, true);
        int index = budget();
        int[] limits = resourceLimits();
        text(resources, String.format(Locale.ROOT, "Up to %.1f GiB · %d vCPU for local images",
                limits[0] / 1024.0, limits[1]), 15, MUTED, false);
        var profiles = row(resources);
        for (int p = 0; p < BUDGETS.length; p++) {
            int selected = p;
            var profile = button(profiles, BUDGETS[p] + "%", index == p, () -> {
                state.edit().putInt("budget", selected).apply();
                showSession();
            });
            profile.setSelected(index == p);
        }
        gap(body, 12);

        var tools = row(body);
        button(tools, "Boot diagnostics", false, this::showDiagnostics);
        button(tools, "Stop VM", false, this::showStop);
        String report = state.getString(ConsoleExit.REPORT, "");
        if (!report.isEmpty()) {
            button(body, "Previous app exit report", false, () -> message("Previous app exit report", report));
        }
        gap(body, 10);
        addNav(false);
    }

    private void addNav(boolean catalog) {
        gap(root, 6);
        var nav = row(root);
        nav.setPadding(dp(5), 0, dp(5), dp(5));
        nav.setBackground(shape(SURFACE, 18));
        var session = button(nav, "Session", !catalog, this::showSession);
        session.setSelected(!catalog);
        var library = button(nav, "Catalog", catalog, this::showCatalog);
        library.setSelected(catalog);
    }

    private void showImageCatalog() {
        showPhoneCatalog = false;
        showCatalog();
    }

    private void showCatalog() {
        page = "catalog";
        screen("Firmware catalog", false, true);
        var filters = row(body);
        button(filters, "VM images", !showPhoneCatalog, this::showImageCatalog)
                .setSelected(!showPhoneCatalog);
        button(filters, "Xiaomi phones", showPhoneCatalog, () -> {
            showPhoneCatalog = true;
            showCatalog();
        }).setSelected(showPhoneCatalog);
        gap(body, 15);
        if (showPhoneCatalog) {
            text(body, "Stock firmware", 20, TEXT, true);
            text(body, "Official packages for the matching physical phone and region.",
                    14, MUTED, false);
            gap(body, 10);
            for (var device : FirmwareCatalog.DEVICES) {
                catalogEntry(body, device.model, "Xiaomi " + device.model, device.system,
                        device.color, () -> showFirmware(device));
            }
        } else {
            text(body, "Launch in QEMU", 20, TEXT, true);
            gap(body, 10);
            catalogEntry(body, "13", "Bliss OS 16.9.7", "Android 13 · x86-64 · 2.34 GB",
                    0xff494078, () -> confirmLaunch(13, true));
            catalogEntry(body, "PC", "Local images", "Slots 13–17 · BIOS ISO or QCOW2",
                    0xff354a70, this::showLocalImages);
        }
        addNav(true);
    }

    private void showFirmware(FirmwareCatalog.Device device) {
        new AlertDialog.Builder(this).setTitle("Xiaomi " + device.model)
                .setMessage("Launch software: " + device.system + ".\n\n"
                        + "Xiaomi Recovery and Fastboot packages belong to the physical phone. "
                        + "Choose your exact model and region in Xiaomi's official ROM catalog.")
                .setPositiveButton("Official ROM catalog", (d, w) -> openLink(FirmwareCatalog.ROM_INDEX))
                .setNeutralButton("Device details", (d, w) -> openLink(device.details))
                .setNegativeButton("Close", null).show();
    }

    private void showLocalImages() {
        var slots = new String[5];
        for (int i = 0; i < slots.length; i++) slots[i] = "Android " + (13 + i);
        new AlertDialog.Builder(this).setTitle("Choose an Android slot")
                .setItems(slots, (picker, i) -> {
                    int slot = 13 + i;
                    new AlertDialog.Builder(this).setTitle(slots[i])
                            .setItems(new String[]{"Launch existing image", "Import from Downloads"},
                                    (d, action) -> {
                                        if (action == 0) confirmLaunch(slot, false);
                                        else confirmImport(slot);
                                    })
                            .setNegativeButton("Close", null).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private void confirmImport(int slot) {
        new AlertDialog.Builder(this).setTitle("Import from Downloads")
                .setMessage("Place your bootable BIOS x86-64 ISO or standalone QCOW2 in Downloads. "
                        + "In Termux, run termux-setup-storage once and allow file access. "
                        + "Paste the import command and enter the exact file name when asked. "
                        + "An occupied slot is preserved.")
                .setPositiveButton("Copy import command", (d, w) -> copyAndOpen(setupCommand()
                        + " && (printf 'File name in Downloads: '; IFS= read -r image && "
                        + CLI + "import " + slot + " \"$HOME/storage/downloads/$image\")"))
                .setNegativeButton("Cancel", null).show();
    }

    private void confirmLaunch(int slot, boolean sample) {
        int[] limits = resourceLimits();
        if (sample) {
            limits[0] = Math.min(limits[0], 3072);
            limits[1] = Math.min(limits[1], 2);
        }
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE || limits[0] < 1536) {
            message("Phone resources", "Free up memory or let the phone cool down before launching.");
            return;
        }
        String requirement = sample
                ? "\n\nThe first download is 2.34 GB and requires 2.88 GB of free space. An existing sample is reused."
                : "\n\nImport a BIOS x86-64 ISO or QCOW2 into this slot before launching.";
        new AlertDialog.Builder(this).setTitle(sample ? "Launch Bliss OS" : "Launch Android slot " + slot)
                .setMessage(limits[0] + " MiB · " + limits[1] + " vCPU" + requirement
                        + "\n\nPaste the command in Termux. When it says VM started, return to Session "
                        + "and tap Open guest display. Keep the terminal session open.")
                .setPositiveButton("Copy and open Termux", (d, w) -> {
                    String password = state.getString("manualPassword", "");
                    if (!password.matches("[a-f0-9]{8}")) {
                        password = String.format(Locale.ROOT, "%08x", new SecureRandom().nextInt());
                        state.edit().putString("manualPassword", password).apply();
                    }
                    String command = setupCommand() + (sample ? " && " + CLI + "sample" : "")
                            + " && " + CLI + "start " + slot + " " + limits[0] + " " + limits[1]
                            + " " + password + " --watch" + (sample ? " --sample" : "");
                    state.edit().putString("lastImage", sample ? "Bliss OS 16.9.7"
                            : "Android slot " + slot).apply();
                    showSession();
                    copyAndOpen(command, true);
                }).setNegativeButton("Cancel", null).show();
    }

    private String setupCommand() {
        var command = new StringBuilder("(command -v python >/dev/null && "
                + "command -v qemu-system-x86_64 >/dev/null && command -v timeout >/dev/null && "
                + "command -v curl >/dev/null || pkg install -y python qemu-system-x86-64-headless coreutils curl)")
                .append(" && mkdir -p \"").append(RUNTIME).append("\"");
        for (String file : new String[]{"nnwreplace.py", "bliss-live.json", "bliss-live.cfg"}) {
            String path = "\"" + RUNTIME + "/" + file;
            command.append(" && ([ -s ").append(path).append("\" ] || (curl -fLsS --retry 2 --proto '=https' --proto-redir '=https' ")
                    .append(RAW).append(file).append(" -o ").append(path).append(".tmp\"")
                    .append(" && mv ").append(path).append(".tmp\" ").append(path).append("\"))");
        }
        return command.toString();
    }

    private String helperCommand(String action) {
        StringBuilder script = new StringBuilder();
        for (String version : new String[]{RELEASE, "v0.6.0", "v0.5.2", "v0.5.1", "v0.5.0"}) {
            String path = "\"$HOME/.nnwreplace/" + version + "/nnwreplace.py\"";
            script.append(script.length() == 0 ? "if" : "elif")
                    .append(" [ -f ").append(path).append(" ]; then python ").append(path).append(" ")
                    .append(action);
            if ("diagnostics".equals(action) && !"v0.5.0".equals(version)) script.append(" --probe");
            script.append("; ");
        }
        return script.append("else printf 'Run a launch command first.\\n'; fi").toString();
    }

    private void showStop() {
        new AlertDialog.Builder(this).setTitle("Stop VM in Termux")
                .setMessage("Press Ctrl+C in the terminal session running QEMU, or paste the stop command in a new session.")
                .setNeutralButton("Open Termux", (d, w) -> openTermux())
                .setPositiveButton("Copy stop command", (d, w) -> copyAndOpen(helperCommand("stop")))
                .setNegativeButton("Close", null).show();
    }

    private void showDiagnostics() {
        String error = displayError.isEmpty() ? "" : displayError + "\n\n";
        new AlertDialog.Builder(this).setTitle("Boot diagnostics")
                .setMessage(error + "Paste the copied command in a new Termux session while the VM is running. "
                        + "It reports QEMU's state, the local VNC greeting, and recent host and guest serial output, when available. "
                        + "A VNC greeting only confirms that the display server responded.")
                .setPositiveButton("Copy diagnostics command", (d, w) -> copyAndOpen(helperCommand("diagnostics")))
                .setNegativeButton("Close", null).show();
    }

    private void openDisplay() {
        String password = state.getString("manualPassword", "");
        if (password.isEmpty()) return;
        closeDisplay();
        screen("Guest display", true, false);
        displayError = "";
        displayStatus = text(body, "Connecting to Termux display…", 16, BLUE, true);
        gap(body, 8);
        displayOpenedAt = android.os.SystemClock.elapsedRealtime();
        ConsoleExit.begin(state);
        console = new VmConsole(this, password, () -> {
            ConsoleExit.firstFrame(state);
            displayStatus.setText("Display connected");
            displayHint.setText("Guest boot status is unknown. Wait for the Android home screen.");
        }, displayStatus::setText, error -> {
            displayError = error;
            displayStatus.setText("Display disconnected");
            displayHint.setText(error);
            displayHint.setTextColor(ERROR);
            retry.setVisibility(android.view.View.VISIBLE);
        });
        console.setBackgroundColor(Color.BLACK);
        body.addView(console, new LinearLayout.LayoutParams(-1, 0, 1));
        var controls = row(body);
        button(controls, "Back key", false, () -> console.key(0xff1b));
        button(controls, "Type", false, this::typeInGuest);
        button(controls, "Stop VM", false, this::showStop);
        var actions = row(body);
        button(actions, "Boot diagnostics", false, this::showDiagnostics);
        retry = button(actions, "Retry display", true, this::openDisplay);
        retry.setVisibility(android.view.View.GONE);
        displayHint = text(body, "Keep the Termux session open while QEMU runs.", 13, MUTED, false);
        var active = console;
        active.postDelayed(() -> {
            if (console == active && displayStatus.getText().toString().equals("Display connected")) {
                long minutes = (android.os.SystemClock.elapsedRealtime() - displayOpenedAt) / 60000;
                displayHint.setText("Still seeing the boot logo after " + minutes + " min? Open Boot diagnostics.");
            }
        }, 180000);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        console.connect();
    }

    private void closeDisplay() {
        if (console == null) return;
        console.close();
        console = null;
        displayError = "";
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ConsoleExit.finish(state);
    }

    private void typeInGuest() {
        var field = new EditText(this);
        field.setSingleLine();
        field.setHint("Guest text");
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
        if (console != null && event.getKeyCode() != KeyEvent.KEYCODE_BACK && console.keyboard(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private int budget() {
        return Math.max(0, Math.min(BUDGETS.length - 1, state.getInt("budget", 1)));
    }

    private int[] resourceLimits() {
        var info = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(info);
        int percent = BUDGETS[budget()];
        long reserve = Math.max(1536, info.threshold / MIB + 512);
        long ram = Math.min(Math.min(info.totalMem / MIB * percent / 100, 8192), info.availMem / MIB - reserve);
        int vcpus = Runtime.getRuntime().availableProcessors() * percent / 100;
        return new int[]{info.lowMemory ? 0 : (int) Math.max(0, ram / 128 * 128),
                Math.min(6, Math.max(1, vcpus))};
    }

    private void copyAndOpen(String command) {
        copyAndOpen(command, false);
    }

    private void copyAndOpen(String command, boolean containsPassword) {
        var clip = ClipData.newPlainText("NNWReplace", command);
        if (containsPassword) {
            var extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        openTermux();
    }

    private void openTermux() {
        Intent terminal = getPackageManager().getLaunchIntentForPackage(TERMUX);
        if (terminal != null) {
            startActivity(terminal);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Install Termux")
                .setMessage("Install and open Termux once to initialize its terminal.")
                .setPositiveButton("Get Termux", (d, w) -> openLink(TERMUX_DOWNLOAD))
                .setNegativeButton("Close", null).show();
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException error) {
            message("Open in a browser", url);
        }
    }

    private void message(String title, String detail) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(detail)
                .setPositiveButton("Close", null).show();
    }

    private void catalogEntry(LinearLayout parent, String icon, String title, String subtitle,
                              int color, Runnable open) {
        var entry = row(parent);
        entry.setPadding(dp(12), dp(10), dp(12), dp(10));
        entry.setMinimumHeight(dp(70));
        entry.setBackground(ripple(SURFACE, 15));
        entry.setContentDescription(title + ", " + subtitle);
        entry.setFocusable(true);
        entry.setOnClickListener(v -> open.run());
        var badge = text(entry, icon, 17, Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(shape(color, 22));
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        var detail = column();
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(dp(14));
        entry.addView(detail, params);
        text(detail, title, 17, TEXT, true);
        text(detail, subtitle, 13, MUTED, false);
        text(entry, "›", 24, BLUE, false).setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        gap(parent, 6);
    }

    private LinearLayout card(LinearLayout parent) {
        var card = column();
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(shape(SURFACE, 18));
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private LinearLayout row(LinearLayout parent) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private LinearLayout column() {
        var layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(LinearLayout parent, String value, int size, int color, boolean bold) {
        var text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        parent.addView(text, new LinearLayout.LayoutParams(-2, -2));
        return text;
    }

    private Button button(LinearLayout parent, String value, boolean primary, Runnable action) {
        var button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setMinHeight(dp(48));
        button.setMinimumWidth(0);
        button.setPadding(dp(8), dp(6), dp(8), dp(6));
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{0xff96a8bb, primary ? BACKGROUND : TEXT}));
        button.setBackground(ripple(primary ? BLUE : LINE, 12));
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        var params = new LinearLayout.LayoutParams(horizontal ? 0 : -1, -2, horizontal ? 1 : 0);
        if (horizontal && parent.getChildCount() > 0) params.setMarginStart(dp(6));
        params.topMargin = dp(6);
        parent.addView(button, params);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void gap(LinearLayout parent, int height) {
        parent.addView(new android.view.View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }

    private GradientDrawable shape(int color, int radius) {
        var drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x30c5bcff), shape(color, radius), null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
