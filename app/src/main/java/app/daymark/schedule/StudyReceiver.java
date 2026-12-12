package app.daymark.schedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class StudyReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        StudyTools.receive(context, intent);
    }
}
