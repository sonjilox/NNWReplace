package dev.nnwreplace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import org.json.JSONException;
import org.json.JSONObject;

public final class TermuxResult extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        var state = context.getSharedPreferences("vm", Context.MODE_PRIVATE);
        if (!state.getBoolean("pending", false)
                || intent.getIntExtra("sequence", -1) != state.getInt("sequence", 0)) return;
        Bundle result = intent.getBundleExtra("result");
        if (result == null) return;

        String action = state.getString("action", "");
        boolean ok = result.getInt("exitCode", -1) == 0 && result.getInt("err", 0) == 0;
        String message = (ok ? result.getString("stdout", "") :
                result.getString("stderr", "") + " " + result.getString("errmsg", "")).strip();
        var edit = state.edit();
        if (ok && "inspect".equals(action)) {
            try {
                JSONObject report = new JSONObject(message);
                JSONObject slots = report.getJSONObject("slots");
                for (int slot = 13; slot <= 17; slot++) {
                    edit.putString("image" + slot, slots.optString(Integer.toString(slot)));
                }
                boolean running = report.getBoolean("running");
                edit.putBoolean("running", running);
                if (!running) edit.remove("password").remove("androidReady");
            } catch (JSONException error) {
                ok = false;
                message = "The emulator returned an invalid status. Check the Termux connection.";
            }
        }
        if (ok && "setup".equals(action)) edit.putBoolean("ready", true);
        if (ok && "start".equals(action)) {
            edit.putString("password", state.getString("nextPassword", ""))
                    .putBoolean("running", true).remove("androidReady").remove("diagnostics");
        }
        if (ok && "stop".equals(action)) {
            edit.remove("password").putBoolean("running", false).remove("androidReady");
        }
        if ("diagnostics".equals(action)) {
            edit.putString("diagnostics", message).putBoolean("diagnosticsOk", ok);
        } else if (!ok || !"inspect".equals(action)) {
            edit.putString("result", message.length() > 1400 ? message.substring(0, 1400) : message)
                    .putBoolean("resultOk", ok);
        }
        if ("start".equals(action)) edit.putString("startError", ok ? "" : message);
        if (ok && "import-sample".equals(action)) edit.putString("image13", "iso");
        edit.remove("nextPassword").putBoolean("pending", false).apply();
    }
}
