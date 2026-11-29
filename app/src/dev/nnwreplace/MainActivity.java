package dev.nnwreplace;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final String RUN_PERMISSION = "com.termux.permission.RUN_COMMAND";
    private static final int BG = Color.rgb(16, 25, 22);
    private static final int PANEL = Color.rgb(27, 43, 37);
    private static final int MINT = Color.rgb(132, 240, 193);
    private static final int MUTED = Color.rgb(176, 193, 185);
    private static final int[] BUDGETS = {35, 50, 70, 80};
    private static final long MIB = 1024L * 1024L;

    private SharedPreferences state;
    private LinearLayout root, panel;
    private TextView status, resources;
    private Spinner version, budget;
    private VmConsole console;
    private String script;
    private final SharedPreferences.OnSharedPreferenceChangeListener resultListener =
            (preferences, key) -> {
                if (!"pending".equals(key) || preferences.getBoolean("pending", false)) return;
                String action = preferences.getString("action", "");
                boolean ok = preferences.getBoolean("resultOk", false);
                displayResult();
                if ("start".equals(action) && ok && console == null) openConsole();
                if ("stop".equals(action) && ok) showDashboard();
            };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("vm", MODE_PRIVATE);
        state.registerOnSharedPreferenceChangeListener(resultListener);
        showDashboard();
    }

    @Override
    protected void onDestroy() {
        if (console != null) console.close();
        state.unregisterOnSharedPreferenceChangeListener(resultListener);
        super.onDestroy();
    }

    private int dp(int size) {
        return Math.round(getResources().getDisplayMetrics().density * size);
    }

    private void layout() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(20), dp(12), dp(20), dp(16));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            view.setPadding(dp(20) + bars.left, dp(12) + bars.top,
                    dp(20) + bars.right, dp(16) + bars.bottom);
            return insets;
        });
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(root);
    }

    private TextView text(LinearLayout parent, String title, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setPadding(0, dp(5), 0, dp(5));
        parent.addView(label);
        return label;
    }

    private void button(LinearLayout parent, String title, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(primary ? BG : Color.WHITE);
        button.setBackgroundTintList(ColorStateList.valueOf(primary ? MINT : PANEL));
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        parent.addView(row);
        return row;
    }

    private Spinner picker(String[] values, int selection) {
        Spinner spinner = new Spinner(this);
        var adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selection);
        panel.addView(spinner, new LinearLayout.LayoutParams(-1, dp(52)));
        return spinner;
    }

    private void showDashboard() {
        if (console != null) {
            console.close();
            console = null;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        layout();
        var scroll = new ScrollView(this);
        root.addView(scroll);
        var content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        text(content, "NNWReplace", 36, Color.WHITE, true);
        text(content, "Локальная виртуальная машина", 18, MINT, true);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(10), dp(16), dp(14));
        var shape = new GradientDrawable();
        shape.setCornerRadius(dp(18));
        shape.setColor(PANEL);
        panel.setBackground(shape);
        var panelLayout = new LinearLayout.LayoutParams(-1, -2);
        panelLayout.topMargin = dp(18);
        content.addView(panel, panelLayout);

        text(panel, "Слот гостевой системы", 15, MUTED, true);
        version = picker(new String[]{"Android 13", "Android 14", "Android 15",
                "Android 16", "Android 17"}, state.getInt("version", 0));
        text(panel, "Профиль ресурсов", 15, MUTED, true);
        budget = picker(new String[]{"35% · Экономный", "50% · Обычный",
                "70% · Высокий", "80% · Максимальный"}, state.getInt("budget", 1));
        resources = text(panel, "", 14, MUTED, false);
        budget.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> view,
                    View item, int position, long id) {
                updateResources();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> view) {}
        });
        updateResources();

        button(content, "Запустить", true, this::start);
        button(content, "Открыть экран ВМ", false, this::openConsole);
        LinearLayout controls = row(content);
        button(controls, "Остановить", false, () -> run("stop"));
        button(controls, "Список образов", false, () -> run("slots"));
        status = text(content, "", 15, MINT, false);
        displayResult();
        button(content, "Настроить Termux", false, this::showSetup);
    }

    private int[] resourceLimits() {
        var info = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(info);
        int percent = BUDGETS[budget.getSelectedItemPosition()];
        long reserve = Math.max(1536, info.threshold / MIB + 512);
        long ram = Math.min(Math.min(info.totalMem / MIB * percent / 100, 8192),
                info.availMem / MIB - reserve);
        int vcpus = Runtime.getRuntime().availableProcessors() * percent / 100;
        return new int[]{info.lowMemory ? 0 : (int) Math.max(0, ram / 128 * 128),
                Math.min(6, Math.max(1, vcpus))};
    }

    private void updateResources() {
        int[] limits = resourceLimits();
        resources.setText(limits[0] < 1536 ? "Свободной памяти для запуска сейчас мало." :
                String.format(Locale.ROOT, "Сейчас доступно для ВМ %d МиБ · %d vCPU",
                        limits[0], limits[1]));
    }

    private void displayResult() {
        if (status == null) return;
        String message = state.getString("result", "");
        if (message.startsWith("Installed Android slots:")) {
            message = message.replace("Installed Android slots:", "Образы в слотах:")
                    .replace("none", "пока нет");
        } else if (message.equals("VM stopped.")) {
            message = "Виртуальная машина остановлена.";
        } else if (message.startsWith("VM started")) {
            message = "Виртуальная машина запущена.";
        }
        status.setText(state.getBoolean("pending", false) ? "Ожидаю ответ Termux…" : message);
        status.setVisibility(status.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void start() {
        if (getSystemService(PowerManager.class).getCurrentThermalStatus()
                >= PowerManager.THERMAL_STATUS_SEVERE) {
            showStatus("Телефон перегрет. Повторите запуск после охлаждения.");
            return;
        }
        int[] limits = resourceLimits();
        updateResources();
        if (limits[0] < 1536) {
            showStatus("Закройте тяжёлые приложения и повторите запуск.");
            return;
        }
        int slot = version.getSelectedItemPosition();
        String password = String.format(Locale.ROOT, "%08x", new SecureRandom().nextInt());
        state.edit().putInt("version", slot).putInt("budget", budget.getSelectedItemPosition())
                .apply();
        run("start", Integer.toString(13 + slot), Integer.toString(limits[0]),
                Integer.toString(limits[1]), password);
    }

    private void showSetup() {
        new android.app.AlertDialog.Builder(this).setTitle("Настройка Termux")
                .setMessage("Установите обычный Termux и откройте его один раз.\n\n"
                        + "Установите пакеты:\npkg install python qemu-system-x86-64-headless coreutils\n\n"
                        + "В ~/.termux/termux.properties задайте allow-external-apps=true "
                        + "и выполните termux-reload-settings. Выдайте NNWReplace разрешение "
                        + "«Выполнять команды Termux» в настройках приложения.\n\n"
                        + "Импорт образов описан в README проекта.")
                .setNeutralButton("Скачать Termux", (d, w) -> startActivity(new Intent(
                        Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/"))))
                .setPositiveButton("Разрешения", (d, w) -> startActivity(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))))
                .setNegativeButton("Закрыть", null).show();
    }

    private void showStatus(String message) {
        if (status != null) {
            status.setVisibility(View.VISIBLE);
            status.setText(message);
        }
    }

    private void run(String... args) {
        if (state.getBoolean("pending", false)) {
            showStatus("Ожидаю завершения предыдущей команды.");
            return;
        }
        try {
            getPackageManager().getPackageInfo("com.termux", 0);
        } catch (PackageManager.NameNotFoundException error) {
            showSetup();
            return;
        }
        if (checkSelfPermission(RUN_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{RUN_PERMISSION}, 1);
            showStatus("Разрешите выполнение команд Termux и повторите действие.");
            return;
        }
        try {
            if (script == null) {
                try (var input = getAssets().open("nnwreplace.py")) {
                    script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            int sequence = state.getInt("sequence", 0) + 1;
            var reply = new Intent(this, TermuxResult.class).putExtra("sequence", sequence);
            var callback = PendingIntent.getBroadcast(this, sequence, reply,
                    PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
            String[] command = new String[args.length + 1];
            command[0] = "-";
            System.arraycopy(args, 0, command, 1, args.length);
            Intent intent = new Intent("com.termux.RUN_COMMAND")
                    .setClassName("com.termux", "com.termux.app.RunCommandService")
                    .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/python")
                    .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", command)
                    .putExtra("com.termux.RUN_COMMAND_STDIN", script)
                    .putExtra("com.termux.RUN_COMMAND_RUNNER", "app-shell")
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", callback);
            var edit = state.edit().putInt("sequence", sequence).putString("action", args[0])
                    .putBoolean("pending", true).putLong("sent", System.currentTimeMillis());
            if ("start".equals(args[0])) edit.putString("nextPassword", args[4]);
            edit.apply();
            displayResult();
            if (startService(intent) == null) throw new IOException("Termux service unavailable");
            getWindow().getDecorView().postDelayed(() -> {
                if (sequence == state.getInt("sequence", 0) && state.getBoolean("pending", false)) {
                    resetPending();
                }
            }, 18000);
        } catch (IOException | RuntimeException error) {
            state.edit().putString("result", "Ошибка Termux. Проверьте настройку.")
                    .putBoolean("resultOk", false).putBoolean("pending", false).apply();
            displayResult();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (state.getBoolean("pending", false)) {
            long remaining = 18000 - (System.currentTimeMillis() - state.getLong("sent", 0));
            if (remaining <= 0) resetPending();
            else {
                int sequence = state.getInt("sequence", 0);
                getWindow().getDecorView().postDelayed(() -> {
                    if (sequence == state.getInt("sequence", 0)
                            && state.getBoolean("pending", false)) resetPending();
                }, remaining);
            }
        }
    }

    private void resetPending() {
        state.edit().putInt("sequence", state.getInt("sequence", 0) + 1)
                .putString("result", "Termux не ответил. Проверьте разрешение и пакеты.")
                .putBoolean("resultOk", false).putBoolean("pending", false).apply();
    }

    private void openConsole() {
        if (console != null) return;
        String password = state.getString("password", "");
        if (password.isEmpty()) {
            showStatus("Сначала запустите виртуальную машину.");
            return;
        }
        layout();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        text(root, "Экран ВМ", 22, Color.WHITE, true);
        console = new VmConsole(this, password, message -> showStatus(message));
        root.addView(console, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout controls = row(root);
        button(controls, "Меню", false, this::showDashboard);
        button(controls, "Назад", false, () -> console.key(0xff1b));
        button(controls, "Ввод", false, this::typeInGuest);
        button(controls, "Выкл. ВМ", false, () -> run("stop"));
        status = text(root, "Подключение к экрану…", 14, MUTED, false);
        console.connect();
    }

    private void typeInGuest() {
        var field = new android.widget.EditText(this);
        field.setSingleLine();
        field.setHint("Текст латиницей");
        var dialog = new android.app.AlertDialog.Builder(this).setTitle("Ввод в гостевой системе")
                .setView(field).setPositiveButton("Отправить", (d, w) -> {
                    if (console != null) console.type(field.getText().toString());
                }).setNegativeButton("Отмена", null).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        field.requestFocus();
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
        if (console != null) showDashboard();
        else super.onBackPressed();
    }
}
