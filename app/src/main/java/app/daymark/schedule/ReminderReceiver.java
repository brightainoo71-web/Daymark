package app.daymark.schedule;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) {
            return;
        }
        switch (action) {
            case ReminderScheduler.ACTION_REMIND:
                ReminderScheduler.deliver(context, intent);
                break;
            case ReminderScheduler.ACTION_DONE:
                ReminderScheduler.completeFromNotification(context, intent);
                break;
            case ReminderScheduler.ACTION_SNOOZE:
                ReminderScheduler.snooze(context, intent);
                break;
            case ReminderScheduler.ACTION_SNOOZED_REMINDER:
                ReminderScheduler.deliverSnooze(context, intent);
                break;
            case Intent.ACTION_BOOT_COMPLETED:
            case Intent.ACTION_MY_PACKAGE_REPLACED:
            case Intent.ACTION_TIME_CHANGED:
            case Intent.ACTION_TIMEZONE_CHANGED:
            case AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED:
                ReminderScheduler.reconcile(context);
                break;
            default:
                break;
        }
    }
}
