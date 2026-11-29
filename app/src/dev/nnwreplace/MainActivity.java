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
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final String TERMUX = "com.termux";
    private static final String RUN_PERMISSION = TERMUX + ".permission.RUN_COMMAND";
    private static final String PREFIX = "/data/data/com.termux/files/usr/bin/";
    private static final String HELP = "https://github.com/sonjilox/NNWReplace#quick-start";
    private static final String SAMPLE = "https://sourceforge.net/projects/blissos-x86/files/"
            + "Official/BlissOS16/FOSS/Generic/Bliss-v16.9.7-x86_64-OFFICIAL-foss-20241011.iso/download";
    private static final String CONNECT_COMMAND = "mkdir -p ~/.termux && "
            + "touch ~/.termux/termux.properties && "
            + "sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' "
            + "~/.termux/termux.properties && "
            + "printf '\\nallow-external-apps=true\\n' >> ~/.termux/termux.properties && "
            + "termux-reload-settings";
    private static final int PICK_IMAGE = 40;
    private static final int GRANT_TERMUX = 41;
    private static final int BG = Color.rgb(13, 19, 24);
    private static final int PANEL = Color.rgb(24, 34, 41);
    private static final int STROKE = Color.rgb(47, 63, 72);
    private static final int TEXT = Color.rgb(241, 248, 249);
    private static final int MUTED = Color.rgb(173, 192, 200);
    private static final int MINT = Color.rgb(149, 246, 207);
    private static final int ERROR = Color.rgb(255, 186, 165);
    private static final int[] BUDGETS = {35, 50, 70, 80};
    private static final long MIB = 1024L * 1024L;

    private SharedPreferences state;
    private LinearLayout root;
    private TextView status;
    private ProgressBar progress;
    private VmConsole console;
    private ImageTransfer transfer;
    private long transferred, imageSize;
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
                if ("import-stream".equals(action)) releaseTransfer();
                if (ok && "start".equals(action) && resumed) {
                    openConsole();
                } else if (console == null || ("stop".equals(action) && ok)) {
                    showDashboard();
                } else {
                    showStatus(preferences.getString("result", ""), ok ? MINT : ERROR);
                }
                if (ok && ("setup".equals(action) || "import-stream".equals(action)
                        || "remove".equals(action))) {
                    refreshNeeded = true;
                    if (resumed) refresh();
                }
            };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("vm", MODE_PRIVATE);
        pickSlot = saved == null ? 13 : saved.getInt("pickSlot", 13);
        state.registerOnSharedPreferenceChangeListener(resultListener);
        showDashboard();
        if (state.getBoolean("pending", false)) {
            scheduleTimeout(state.getInt("sequence", 0), state.getLong("deadline", 0));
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
        if (console != null) console.close();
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
        text.setLineSpacing(dp(3), 1);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(7);
        parent.addView(text, params);
        return text;
    }

    private LinearLayout card(LinearLayout parent) {
        var panel = column();
        panel.setPadding(dp(16), dp(16), dp(16), dp(12));
        var background = shape(PANEL, 20);
        background.setStroke(dp(1), STROKE);
        panel.setBackground(background);
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(14);
        parent.addView(panel, params);
        return panel;
    }

    private Button button(LinearLayout parent, String title, boolean primary,
                          boolean enabled, Runnable action) {
        var button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(enabled ? (primary ? BG : TEXT) : MUTED);
        button.setMinHeight(dp(48));
        button.setMinimumWidth(0);
        button.setPadding(dp(7), dp(8), dp(7), dp(8));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30487a70),
                shape(enabled && primary ? MINT : STROKE, 13), null));
        button.setEnabled(enabled);
        button.setOnClickListener(view -> action.run());
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        var params = new LinearLayout.LayoutParams(horizontal ? 0 : -1, -2, horizontal ? 1 : 0);
        params.topMargin = dp(7);
        if (horizontal && parent.getChildCount() > 0) params.leftMargin = dp(6);
        parent.addView(button, params);
        return button;
    }

    private LinearLayout row(LinearLayout parent) {
        var controls = new LinearLayout(this);
        parent.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        return controls;
    }

    private void showDashboard() {
        if (dashboard != null) scrollY = dashboard.getScrollY();
        if (console != null) {
            console.close();
            console = null;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        layout();
        dashboard = new ScrollView(this);
        dashboard.setFillViewport(true);
        dashboard.setClipToPadding(false);
        root.addView(dashboard, new LinearLayout.LayoutParams(-1, -1));
        var content = column();
        content.setPadding(dp(20), dp(18), dp(20), dp(24));
        var viewport = new android.widget.FrameLayout.LayoutParams(
                Math.min(getResources().getDisplayMetrics().widthPixels, dp(580)),
                -2, Gravity.CENTER_HORIZONTAL);
        dashboard.addView(content, viewport);

        label(content, "NNWReplace", 15, MINT, true);
        label(content, "Android lab", 34, TEXT, true);
        label(content, "Boot a guest system on this phone.", 16, MUTED, false);

        var feedback = column();
        content.addView(feedback);
        status = label(feedback, "", 14, MINT, false);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        feedback.addView(progress, new LinearLayout.LayoutParams(-1, dp(8)));
        updateFeedback();
        if (pending() && "import-stream".equals(state.getString("action", ""))) {
            button(feedback, "Cancel import", false, true, this::cancelImport);
        }
        if (ready()) showLab(content);
        else showSetup(content);
        button(content, "Help and supported images", false, true, () -> openLink(HELP));
        ScrollView current = dashboard;
        current.post(() -> current.scrollTo(0, scrollY));
    }

    private void showSetup(LinearLayout content) {
        var panel = card(content);
        label(panel, "Set up the emulator", 22, TEXT, true);
        if (!termuxInstalled()) {
            label(panel, "Install Termux", 16, TEXT, true);
            label(panel, "Termux provides the QEMU engine. Install it from F-Droid, "
                    + "then return here to connect it.", 14, MUTED, false);
            button(panel, "Get Termux", true, true,
                    () -> openLink("https://f-droid.org/packages/com.termux/"));
            return;
        }
        label(panel, "Connect Termux", 16, TEXT, true);
        label(panel, "Copy the connection command. Paste it into Termux and press Enter. "
                + "Return here to grant access and install QEMU.", 14, MUTED, false);
        button(panel, "Copy command and open Termux", false, !pending(), this::copyAndOpen);
        button(panel, "Connect and install", true, !pending(), this::install);
        if (!granted()) {
            button(panel, "Open app permissions", false, true, this::openPermissions);
        }
    }

    private void showLab(LinearLayout content) {
        boolean busy = pending() && !"inspect".equals(state.getString("action", ""));
        boolean running = state.getBoolean("running", false);
        if (running) {
            var session = card(content);
            label(session, "Guest session running", 21, MINT, true);
            label(session, "Stop the session to launch another image.", 14, MUTED, false);
            LinearLayout actions = row(session);
            button(actions, "Open console", true, !busy && state.contains("password"),
                    this::openConsole);
            button(actions, "Stop VM", false, !busy, () -> run("stop", 20000));
        }

        int slot = state.getInt("slot", 13);
        var image = card(content);
        label(image, "Guest image", 21, TEXT, true);
        var versions = new String[5];
        for (int i = 0; i < versions.length; i++) {
            String format = state.getString("image" + (13 + i), "");
            versions[i] = "Android " + (13 + i) + (format.isEmpty() ? "  ·  Empty"
                    : "  ·  " + format.toUpperCase(Locale.ROOT) + " ready");
        }
        image.addView(picker(versions, slot - 13, !busy, next -> {
            if (next + 13 == state.getInt("slot", 13)) return;
            state.edit().putInt("slot", next + 13).apply();
            showDashboard();
        }));
        boolean hasImage = !state.getString("image" + slot, "").isEmpty();
        if (hasImage) {
            button(image, "Remove image", false, !busy && !running, () -> confirmRemove(slot));
        } else {
            label(image, "Choose a bootable x86-64 ISO or QCOW2 image.", 14, MUTED, false);
            button(image, "Import image", true, !busy && !running, () -> chooseImage(slot));
            if (slot == 13) button(image, "Get Android 13 sample", false, !busy,
                    () -> openLink(SAMPLE));
        }

        if (hasImage && !running) {
            var launch = card(content);
            label(launch, "Performance", 21, TEXT, true);
            var estimate = new TextView(this);
            launch.addView(picker(new String[]{"35%  ·  Light", "50%  ·  Balanced",
                    "70%  ·  High", "80%  ·  Maximum"}, state.getInt("budget", 1),
                    !busy, position -> {
                        state.edit().putInt("budget", position).apply();
                        updateEstimate(estimate);
                    }));
            estimate.setTextColor(MUTED);
            estimate.setTextSize(14);
            launch.addView(estimate);
            updateEstimate(estimate);
            button(launch, "Start Android " + slot, true, !busy, () -> startVm(slot));
        }
        button(content, "Check emulator setup", false, !busy && !running, this::install);
    }

    private Spinner picker(String[] values, int selection, boolean enabled,
                           java.util.function.IntConsumer selected) {
        var spinner = new Spinner(this);
        var adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(dp(50));
        spinner.setSelection(selection);
        spinner.setEnabled(enabled);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> view,
                    View item, int position, long id) {
                if (view.isAttachedToWindow()) selected.accept(position);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> view) {}
        });
        return spinner;
    }

    private void updateEstimate(TextView estimate) {
        int[] limits = resourceLimits();
        estimate.setText(limits[0] < 1536 ? "Not enough free memory to start a guest."
                : String.format(Locale.ROOT, "%.1f GiB guest memory  ·  %d virtual CPUs",
                        limits[0] / 1024.0, limits[1]));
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
            boolean measuring = "import-stream".equals(action) && imageSize > 0;
            progress.setIndeterminate(!measuring);
            if (measuring) progress.setProgress((int) Math.min(100, transferred * 100 / imageSize));
            switch (action) {
                case "setup":
                    showStatus("Checking Termux and installing missing packages…", MINT);
                    break;
                case "import-stream":
                    showStatus(String.format(Locale.ROOT, "Importing image · %d MiB copied",
                            transferred / MIB), MINT);
                    break;
                case "start":
                    showStatus("Starting the virtual machine…", MINT);
                    break;
                default:
                    showStatus("Updating the virtual machine…", MINT);
            }
            return;
        }

        String message = state.getString("result", "");
        if (message.contains("allow-external-apps")) {
            message = "Run the connection command in Termux, then tap Connect and install again.";
        }
        showStatus(message, state.getBoolean("resultOk", false) ? MINT : ERROR);
    }

    private void showStatus(String message, int color) {
        if (status == null) return;
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        status.setTextColor(color);
        status.setText(message);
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
            showStatus("Enable the Termux command permission under App permissions.", ERROR);
        }
    }

    private void openPermissions() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    private void copyAndOpen() {
        var clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("NNWReplace connection", CONNECT_COMMAND));
        Intent terminal = getPackageManager().getLaunchIntentForPackage(TERMUX);
        if (terminal != null) startActivity(terminal);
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
        imageSize = -1;
        transferred = 0;
        try (var metadata = getContentResolver().query(image,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (metadata != null && metadata.moveToFirst() && !metadata.isNull(0)) {
                imageSize = metadata.getLong(0);
            }
        } catch (RuntimeException ignored) {
            // Some document providers do not expose the byte count.
        }

        try {
            ImageTransfer current = new ImageTransfer();
            transfer = current;
            current.start(getContentResolver(), image, bytes -> runOnUiThread(() -> {
                if (transfer != current || console != null) return;
                transferred = bytes;
                updateFeedback();
            }));
            if (!run("import-stream", 30 * 60 * 1000, Integer.toString(pickSlot),
                    Integer.toString(current.port()), current.token(), Long.toString(imageSize))) {
                releaseTransfer();
            }
        } catch (IOException error) {
            showStatus("Could not open the local image transfer. Try again.", ERROR);
        }
    }

    private void cancelImport() {
        releaseTransfer();
        state.edit().putInt("sequence", state.getInt("sequence", 0) + 1)
                .putString("result", "Import canceled.").putBoolean("resultOk", true)
                .putBoolean("pending", false).apply();
        refresh();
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

    private boolean run(String action, int timeout, String... args) {
        if (pending()) {
            if (!"inspect".equals(state.getString("action", "")) || "inspect".equals(action)) {
                return false;
            }
            // User actions may replace a status refresh, which never mutates the VM.
        }
        if (!termuxInstalled() || !granted()) {
            showDashboard();
            return false;
        }
        int sequence = state.getInt("sequence", 0) + 1;
        try {
            boolean setup = "setup".equals(action);
            String asset = setup ? "setup.sh" : "nnwreplace.py";
            String stdin;
            try (var input = getAssets().open(asset)) {
                stdin = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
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
            else showStatus("Stopping the virtual machine…", MINT);
            if (startService(request) == null) throw new IOException("Termux service unavailable");
            scheduleTimeout(sequence, deadline);
            return true;
        } catch (IOException | RuntimeException error) {
            state.edit().putInt("sequence", sequence).putString("action", action)
                    .putString("result", "Could not connect to Termux. Open it once and check app permissions.")
                    .putBoolean("resultOk", false).putBoolean("pending", false).apply();
            showStatus(state.getString("result", ""), ERROR);
            return false;
        }
    }

    private void scheduleTimeout(int sequence, long deadline) {
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            if (isDestroyed() || sequence != state.getInt("sequence", 0) || !pending()) return;
            state.edit().putInt("sequence", sequence + 1)
                    .putString("result", "Termux did not respond. Open it and check the emulator setup.")
                    .putBoolean("resultOk", false).putBoolean("pending", false).apply();
        }, Math.max(0, deadline - System.currentTimeMillis()));
    }

    private void openConsole() {
        if (console != null) return;
        String password = state.getString("password", "");
        if (password.isEmpty()) return;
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
        label(root, "Guest console", 23, TEXT, true);
        console = new VmConsole(this, password, message -> showStatus(message, MUTED));
        root.addView(console, new LinearLayout.LayoutParams(-1, 0, 1f));
        var controls = row(root);
        button(controls, "Lab", false, true, this::leaveConsole);
        button(controls, "Back", false, true, () -> console.key(0xff1b));
        button(controls, "Type", false, true, this::typeInGuest);
        button(controls, "Stop VM", true, true, () -> run("stop", 20000));
        status = label(root, "Connecting to the guest display…", 14, MUTED, false);
        console.connect();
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
