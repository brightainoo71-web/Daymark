package app.daymark.schedule;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.text.format.DateFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Date;

final class ReminderScheduler {
    static final String ACTION_REMIND = "app.daymark.schedule.REMIND";
    static final String ACTION_DONE = "app.daymark.schedule.REMINDER_DONE";
    static final String ACTION_SNOOZE = "app.daymark.schedule.REMINDER_SNOOZE";
    static final String ACTION_SNOOZED_REMINDER = "app.daymark.schedule.SNOOZED_REMINDER";
    static final String ACTION_CHANGED = "app.daymark.schedule.SCHEDULE_CHANGED";
    static final String CHANNEL_ID = "schedule_reminders";
    private static final String GENTLE_CHANNEL_ID = "schedule_reminders_gentle";
    private static final String URGENT_CHANNEL_ID = "schedule_reminders_urgent";
    static final String EXTRA_DAY = "reminder_day";
    private static final String EXTRA_ID = "reminder_id";
    private static final String EXTRA_MILLIS = "reminder_millis";
    private static final long SNOOZE_MILLIS = 15 * 60_000L;

    private ReminderScheduler() {}

    static boolean exactAllowed(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static void reconcile(Context context) {
        ensureChannels(context);
        ReminderStore store = new ReminderStore(context);
        for (Reminder reminder : store.all()) {
            schedule(context, store, reminder);
        }
        for (ReminderStore.Snooze snooze : store.snoozes()) {
            Reminder reminder = store.find(snooze.id);
            if (canSnooze(store, reminder, snooze.day)) {
                scheduleSnooze(context, snooze.id, snooze.day, snooze.millis);
            } else {
                store.claimSnooze(snooze.id, snooze.day, snooze.millis);
                cancelSnooze(context, snooze.id, snooze.day);
            }
        }
        StudyTools.reconcile(context);
    }

    static void schedule(Context context, Reminder reminder) {
        schedule(context, new ReminderStore(context), reminder);
    }

    static void cancel(Context context, int id) {
        ReminderStore store = new ReminderStore(context);
        cancelAlarm(context, store, id);
        for (ReminderStore.Snooze snooze : store.snoozes()) {
            if (snooze.id == id) {
                cancelSnooze(context, id, snooze.day);
            }
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() == id) {
                String tag = active.getTag();
                if (isLegacyReminder(active) || (tag != null && tag.startsWith(notificationPrefix(id)))) {
                    manager.cancel(tag, id);
                }
            }
        }
    }

    private static void schedule(Context context, ReminderStore store, Reminder reminder) {
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate delivered = store.lastDelivered(reminder.id);
        ReminderStore.Alarm previous = store.armed(reminder.id);
        ReminderStore.Alarm alarm;

        if (isOutstanding(store, reminder, previous, delivered, now, zone)) {
            alarm = previous;
        } else {
            LocalDate day = reminder.nextDay(now, zone);
            if (day != null && delivered != null && !day.isAfter(delivered)) {
                day = reminder.nextOccurrenceAfter(delivered);
            }
            while (day != null && isResolved(store, reminder, day)) {
                day = reminder.nextOccurrenceAfter(day);
            }
            if (day == null) {
                cancelAlarm(context, store, reminder.id);
                return;
            }
            alarm = new ReminderStore.Alarm(day, reminder.occurrenceFor(day, zone).toEpochMilli());
        }

        if (!alarm.matches(previous)) {
            store.arm(reminder.id, alarm);
        }
        Intent intent = alarmIntent(context, reminder.id)
                .putExtra(EXTRA_DAY, alarm.day.toEpochDay())
                .putExtra(EXTRA_MILLIS, alarm.millis);
        PendingIntent pending = PendingIntent.getBroadcast(context, reminder.id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(context, alarm.millis, pending);
    }

    static void setAlarm(Context context, long millis, PendingIntent pending) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        if (exactAllowed(context)) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending);
                return;
            } catch (SecurityException accessChanged) {
                // The user can change alarm access as a reminder is being scheduled.
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending);
    }

    private static boolean isOutstanding(ReminderStore store, Reminder reminder, ReminderStore.Alarm alarm,
            LocalDate delivered, Instant now, ZoneId zone) {
        if (alarm == null || alarm.millis > now.toEpochMilli()
                || (delivered != null && !alarm.day.isAfter(delivered))
                || isResolved(store, reminder, alarm.day)) {
            return false;
        }
        Instant occurrence = reminder.occurrenceFor(alarm.day, zone);
        if (occurrence == null || occurrence.toEpochMilli() != alarm.millis) {
            return false;
        }
        // A late alarm can still be shown until the next occurrence is due.
        LocalDate following = reminder.nextOccurrenceAfter(alarm.day);
        return following == null || reminder.occurrenceFor(following, zone).isAfter(now);
    }

    private static boolean isResolved(ReminderStore store, Reminder reminder, LocalDate day) {
        if (store.resolved(reminder.id, day)) {
            return true;
        }
        LocalDate deadline = reminder.isPrepDay(day) ? reminder.deadlineFor(day) : null;
        return deadline != null && store.resolved(reminder.id, deadline);
    }

    private static Intent alarmIntent(Context context, int id) {
        return new Intent(context, ReminderReceiver.class)
                .setAction(ACTION_REMIND)
                .setData(Uri.parse("daymark://reminders/" + id))
                .putExtra(EXTRA_ID, id);
    }

    private static void cancelAlarm(Context context, ReminderStore store, int id) {
        cancelPendingAlarm(context, id, alarmIntent(context, id));
        store.disarm(id);
    }

    private static void cancelPendingAlarm(Context context, int id, Intent intent) {
        PendingIntent pending = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
            pending.cancel();
        }
    }

    static void deliver(Context context, Intent intent) {
        int id = intent.getIntExtra(EXTRA_ID, 0);
        LocalDate day = intentDay(intent);
        long millis = intent.getLongExtra(EXTRA_MILLIS, Long.MIN_VALUE);
        Instant now = Instant.now();
        if (id <= 0 || day == null || millis == Long.MIN_VALUE || millis > now.toEpochMilli()) {
            return;
        }
        ReminderStore store = new ReminderStore(context);
        Reminder reminder = store.find(id);
        if (reminder == null) {
            return;
        }
        ReminderStore.Alarm alarm = new ReminderStore.Alarm(day, millis);
        if (!alarm.matches(store.armed(id))) {
            return;
        }
        if (!isOutstanding(store, reminder, alarm, store.lastDelivered(id), now, ZoneId.systemDefault())) {
            schedule(context, store, reminder);
            return;
        }
        if (store.claim(id, alarm)) {
            schedule(context, store, reminder);
            showNotification(context, reminder, day, millis);
            notifyChanged(context);
        }
    }

    static void completeFromNotification(Context context, Intent intent) {
        LocalDate day = intentDay(intent);
        if (day != null) {
            complete(context, intent.getIntExtra(EXTRA_ID, 0), day);
        }
    }

    static void complete(Context context, int id, LocalDate day) {
        ReminderStore store = new ReminderStore(context);
        Reminder reminder = store.find(id);
        if (reminder == null || reminder.isPrepDay(day)) {
            return;
        }
        if (!store.resolved(id, day)) {
            store.markDone(id, day);
        }
        finishOccurrence(context, store, reminder, day);
    }

    static void dismissOccurrence(Context context, int id, LocalDate day) {
        ReminderStore store = new ReminderStore(context);
        Reminder reminder = store.find(id);
        if (reminder == null) {
            return;
        }
        if (!store.resolved(id, day)) {
            store.markDismissed(id, day);
        }
        finishOccurrence(context, store, reminder, day);
    }

    private static void finishOccurrence(Context context, ReminderStore store, Reminder reminder, LocalDate day) {
        cancelSnooze(context, reminder.id, day);
        cancelOccurrenceNotification(context, reminder.id, day);
        schedule(context, store, reminder);
        notifyChanged(context);
    }

    static void snooze(Context context, Intent intent) {
        int id = intent.getIntExtra(EXTRA_ID, 0);
        LocalDate day = intentDay(intent);
        ReminderStore store = new ReminderStore(context);
        if (!canSnooze(store, store.find(id), day)) {
            return;
        }
        long millis = System.currentTimeMillis() + SNOOZE_MILLIS;
        store.setSnooze(id, day, millis);
        scheduleSnooze(context, id, day, millis);
        cancelOccurrenceNotification(context, id, day);
        notifyChanged(context);
    }

    static void deliverSnooze(Context context, Intent intent) {
        int id = intent.getIntExtra(EXTRA_ID, 0);
        LocalDate day = intentDay(intent);
        long millis = intent.getLongExtra(EXTRA_MILLIS, Long.MIN_VALUE);
        if (id <= 0 || day == null || millis == Long.MIN_VALUE || millis > System.currentTimeMillis()) {
            return;
        }
        ReminderStore store = new ReminderStore(context);
        if (!store.claimSnooze(id, day, millis)) {
            return;
        }
        Reminder reminder = store.find(id);
        if (canSnooze(store, reminder, day)) {
            showNotification(context, reminder, day, millis);
            notifyChanged(context);
        }
    }

    private static boolean canSnooze(ReminderStore store, Reminder reminder, LocalDate day) {
        return day != null && reminder != null && reminder.occursOn(day) && !isResolved(store, reminder, day);
    }

    private static void scheduleSnooze(Context context, int id, LocalDate day, long millis) {
        Intent intent = snoozeIntent(context, id, day).putExtra(EXTRA_MILLIS, millis);
        PendingIntent pending = PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(context, millis, pending);
    }

    private static void cancelSnooze(Context context, int id, LocalDate day) {
        cancelPendingAlarm(context, id, snoozeIntent(context, id, day));
    }

    private static Intent snoozeIntent(Context context, int id, LocalDate day) {
        return new Intent(context, ReminderReceiver.class)
                .setAction(ACTION_SNOOZED_REMINDER)
                .setData(Uri.parse("daymark://snoozes/" + id + "/" + day.toEpochDay()))
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_DAY, day.toEpochDay());
    }

    private static LocalDate intentDay(Intent intent) {
        long value = intent.getLongExtra(EXTRA_DAY, Long.MIN_VALUE);
        return value >= LocalDate.MIN.toEpochDay() && value <= LocalDate.MAX.toEpochDay()
                ? LocalDate.ofEpochDay(value) : null;
    }

    private static void notifyChanged(Context context) {
        context.sendBroadcast(new Intent(ACTION_CHANGED).setPackage(context.getPackageName()));
    }

    static String channelId(Reminder reminder) {
        switch (reminder.alert) {
            case GENTLE:
                return GENTLE_CHANNEL_ID;
            case URGENT:
                return URGENT_CHANNEL_ID;
            default:
                return CHANNEL_ID;
        }
    }

    private static void ensureChannels(Context context) {
        NotificationChannel normal = new NotificationChannel(CHANNEL_ID, "Normal reminders",
                NotificationManager.IMPORTANCE_DEFAULT);
        normal.setDescription("Standard alerts for activities in your schedule");
        NotificationChannel gentle = new NotificationChannel(GENTLE_CHANNEL_ID, "Gentle reminders",
                NotificationManager.IMPORTANCE_LOW);
        gentle.setDescription("Quiet notifications without a sound or vibration");
        gentle.setSound(null, null);
        NotificationChannel urgent = new NotificationChannel(URGENT_CHANNEL_ID, "Urgent reminders",
                NotificationManager.IMPORTANCE_HIGH);
        urgent.setDescription("Heads-up alerts for high-priority activities");
        urgent.enableVibration(true);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannels(Arrays.asList(normal, gentle, urgent));
    }

    private static void showNotification(Context context, Reminder reminder, LocalDate day, long millis) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) {
            return;
        }
        ensureChannels(context);
        Intent intent = new Intent(context, MainActivity.class)
                .setData(Uri.parse("daymark://activity/" + reminder.id + "/" + day.toEpochDay()))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_ID, reminder.id)
                .putExtra(EXTRA_DAY, day.toEpochDay());
        PendingIntent open = PendingIntent.getActivity(context, reminder.id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean prep = reminder.isPrepDay(day);
        String title = prep ? "Prepare for " + reminder.title : reminder.title;
        String message = notificationMessage(context, reminder, day, millis, prep);
        Notification.Builder notification = new Notification.Builder(context, channelId(reminder))
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setWhen(millis)
                .setShowWhen(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true);
        if (!prep) {
            notification.addAction(action("Done", actionIntent(context, ACTION_DONE, reminder.id, day, millis)));
        }
        notification.addAction(action("Snooze 15 min", actionIntent(context, ACTION_SNOOZE, reminder.id, day, millis)));
        if (!prep && reminder.durationMinutes > 0) {
            PendingIntent focus = StudyTools.focusAction(context, reminder, day);
            if (focus != null) {
                notification.addAction(action("Start focus", focus));
            }
        }
        manager.notify(notificationTag(reminder.id, day), reminder.id, notification.build());
    }

    private static String notificationMessage(Context context, Reminder reminder, LocalDate day, long millis,
            boolean prep) {
        if (prep) {
            LocalDate deadline = reminder.deadlineFor(day);
            if (deadline != null) {
                long days = ChronoUnit.DAYS.between(day, deadline);
                String due = "Due in " + days + (days == 1 ? " day" : " days");
                return reminder.note.isEmpty() ? due : due + "\n" + reminder.note;
            }
        }
        String time = DateFormat.getTimeFormat(context).format(new Date(millis));
        return reminder.note.isEmpty() ? "Scheduled for " + time : reminder.note;
    }

    private static PendingIntent actionIntent(Context context, String action, int id, LocalDate day, long millis) {
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setAction(action)
                .setData(Uri.parse("daymark://reminder-actions/" + id + "/" + day.toEpochDay() + "/" + millis))
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_DAY, day.toEpochDay());
        return PendingIntent.getBroadcast(context, id, intent,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static Notification.Action action(String label, PendingIntent intent) {
        return new Notification.Action.Builder((Icon) null, label, intent).build();
    }

    private static String notificationPrefix(int id) {
        return "reminder/" + id + "/";
    }

    private static String notificationTag(int id, LocalDate day) {
        return notificationPrefix(id) + day.toEpochDay();
    }

    private static void cancelOccurrenceNotification(Context context, int id, LocalDate day) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.cancel(notificationTag(id, day), id);
        for (StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() == id && isLegacyReminder(active)
                    && Instant.ofEpochMilli(active.getNotification().when).atZone(ZoneId.systemDefault())
                            .toLocalDate().equals(day)) {
                manager.cancel(id);
            }
        }
    }

    private static boolean isLegacyReminder(StatusBarNotification notification) {
        return notification.getTag() == null && CHANNEL_ID.equals(notification.getNotification().getChannelId());
    }
}
