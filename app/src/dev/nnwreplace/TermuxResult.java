package dev.nnwreplace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public final class TermuxResult extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        var state = context.getSharedPreferences("vm", Context.MODE_PRIVATE);
        if (intent.getIntExtra("sequence", -1) != state.getInt("sequence", 0)) return;
        Bundle result = intent.getBundleExtra("result");
        if (result == null) return;

        boolean ok = result.getInt("exitCode", -1) == 0 && result.getInt("err", 0) == 0;
        String message = ok ? result.getString("stdout", "") :
                result.getString("stderr", "") + " " + result.getString("errmsg", "");
        var edit = state.edit().putString("result", message.strip())
                .putBoolean("resultOk", ok).putBoolean("pending", false);
        if (ok && "start".equals(state.getString("action", ""))) {
            edit.putString("password", state.getString("nextPassword", ""));
        }
        if (ok && "stop".equals(state.getString("action", ""))) edit.remove("password");
        edit.remove("nextPassword").apply();
    }
}
