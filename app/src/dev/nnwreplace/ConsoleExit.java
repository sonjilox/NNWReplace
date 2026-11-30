package dev.nnwreplace;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

final class ConsoleExit {
    private static final String ACTIVE = "consoleOpenedAt";
    private static final String PHASE = "consolePhase";
    static final String REPORT = "consoleExitReport";

    static void begin(SharedPreferences state) {
        state.edit().putLong(ACTIVE, System.currentTimeMillis())
                .putString(PHASE, "Connecting to the guest display").apply();
    }

    static void firstFrame(SharedPreferences state) {
        state.edit().putString(PHASE, "Rendering the guest display").apply();
    }

    static void finish(SharedPreferences state) {
        state.edit().remove(ACTIVE).remove(PHASE).apply();
    }

    static void recover(Context context, SharedPreferences state) {
        long started = state.getLong(ACTIVE, 0);
        if (started == 0) return;

        var edit = state.edit().remove(ACTIVE).remove(PHASE);
        try {
            var activity = context.getSystemService(ActivityManager.class);
            var exits = activity.getHistoricalProcessExitReasons(context.getPackageName(), 0, 4);
            for (var exit : exits) {
                if (exit.getTimestamp() < started || !context.getPackageName().equals(exit.getProcessName())) {
                    continue;
                }
                String reason = describeReason(exit.getReason());
                if (reason != null) {
                    String report = "Android closed NNWReplace while the console was open."
                            + "\nReason: " + reason
                            + "\nLast step: " + state.getString(PHASE, "Guest console")
                            + "\nAndroid API: " + Build.VERSION.SDK_INT
                            + "\nProcess status: " + exit.getStatus()
                            + "\nProcess memory: " + exit.getPss() + " KiB (last recorded)";
                    edit.putString(REPORT, report);
                }
                break;
            }
        } catch (RuntimeException ignored) {
            // Some Android builds may not expose application exit history.
        }
        edit.apply();
    }

    private static String describeReason(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH:
                return "App crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE:
                return "Native crash";
            case ApplicationExitInfo.REASON_LOW_MEMORY:
                return "Low memory";
            case ApplicationExitInfo.REASON_ANR:
                return "App stopped responding";
            case ApplicationExitInfo.REASON_SIGNALED:
                return "Android terminated the process";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                return "Excessive resource use";
            case ApplicationExitInfo.REASON_OTHER:
                return "Other process exit reported by Android";
            default:
                return null;
        }
    }
}
