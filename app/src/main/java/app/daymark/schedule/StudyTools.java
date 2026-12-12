package app.daymark.schedule;

import android.Manifest;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.widget.Toast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class StudyTools {
    static final int NOTIFICATION_REQUEST = 4190;
    private static final String PREFS = "study_tools";
    private static final String FOCUS_CHANNEL = "study_focus";
    private static final String RECAP_CHANNEL = "study_recap";
    private static final String FOCUS_TAG = "daymark.focus";
    private static final String RECAP_TAG = "daymark.recap";
    private static final int NOTIFICATION_ID = 1;
    private static final String START = "app.daymark.schedule.study.START";
    private static final String PAUSE = "app.daymark.schedule.study.PAUSE";
    private static final String RESUME = "app.daymark.schedule.study.RESUME";
    private static final String SKIP = "app.daymark.schedule.study.SKIP";
    private static final String FOCUS_ALARM = "app.daymark.schedule.study.FOCUS_ALARM";
    private static final String RECAP_ALARM = "app.daymark.schedule.study.RECAP_ALARM";
    private static final String TOKEN = "focus_token";
    private static final String PHASE = "focus_phase";
    private static final String TITLE = "focus_title";
    private static final String END = "focus_end";
    private static final String REMAINING = "focus_remaining";
    private static final String ELAPSED_END = "focus_elapsed_end";
    private static final String BOOT = "focus_boot";
    private static final String RECAP_ENABLED = "recap_enabled";
    private static final String RECAP_MINUTE = "recap_minute";
    private static final String LAST_RECAP = "recap_last_day";
    private static final int DEFAULT_RECAP_MINUTE = 20 * 60 + 30;
    private static final int FOCUS = 1;
    private static final int BREAK = 2;
    private static final long FOCUS_MILLIS = 25 * 60_000L;
    private static final long BREAK_MILLIS = 5 * 60_000L;

    private StudyTools() {}

    static void show(MainActivity activity) {
        Focus focus = refreshFocus(activity);
        SharedPreferences settings = preferences(activity);
        String recap = settings.getBoolean(RECAP_ENABLED, false)
                ? "Evening recap · " + recapTimeLabel(activity, recapTime(settings)) : "Evening recap · Off";
        String[] options = {
                focus == null ? "Start a 25-minute focus" : focusLabel(focus), recap,
                "Study progress", "Back up Daymark", "Restore backup", "Export calendar (.ics)", "Export plan (.txt)"
        };
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Study tools")
                .setItems(options, (ignored, selected) -> {
                    switch (selected) {
                        case 0:
                            openFocus(activity);
                            break;
                        case 1:
                            openRecap(activity);
                            break;
                        case 2:
                            activity.showStudyProgress();
                            break;
                        case 3:
                            StudyTransfer.backup(activity);
                            break;
                        case 4:
                            StudyTransfer.restore(activity);
                            break;
                        case 5:
                            StudyTransfer.exportCalendar(activity);
                            break;
                        case 6:
                            StudyTransfer.exportPlan(activity);
                            break;
                        default:
                            break;
                    }
                }).setNegativeButton("Close", null).create();
        activity.showHomeDialog(dialog);
    }

    static PendingIntent focusAction(Context context, Reminder reminder, LocalDate day) {
        Intent intent = new Intent(context, StudyReceiver.class).setAction(START)
                .setData(new Uri.Builder().scheme("daymark").authority("study").appendPath("start")
                        .appendPath(String.valueOf(reminder.id)).appendPath(day.toString()).build())
                .putExtra("reminder_id", reminder.id);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void reconcile(Context context) {
        refreshFocus(context);
        scheduleRecap(context);
    }

    static void receive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        switch (intent.getAction()) {
            case START:
                Reminder reminder = new ReminderStore(context).find(intent.getIntExtra("reminder_id", 0));
                if (reminder != null) {
                    startFocus(context, reminder.title);
                }
                break;
            case FOCUS_ALARM:
                refreshFocus(context);
                break;
            case PAUSE:
            case RESUME:
            case SKIP:
                changeFocus(context, intent.getAction(), intent.getStringExtra(TOKEN));
                break;
            case RECAP_ALARM:
                deliverRecap(context);
                break;
            default:
                break;
        }
    }

    private static void openFocus(MainActivity activity) {
        Focus focus = refreshFocus(activity);
        if (focus == null) {
            startFocus(activity, "");
            requestNotifications(activity);
            Toast.makeText(activity, "Focus started", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean paused = focus.end == 0;
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(focusLabel(focus))
                .setItems(new String[]{paused ? "Resume" : "Pause", "Skip"}, (ignored, selected) -> {
                    changeFocus(activity, selected == 1 ? SKIP : paused ? RESUME : PAUSE, focus.token);
                    if (selected == 0 && paused) {
                        requestNotifications(activity);
                    }
                }).setNegativeButton("Close", null).create();
        activity.showHomeDialog(dialog);
    }

    private static void startFocus(Context context, String title) {
        if (refreshFocus(context) == null) {
            saveFocus(context, Focus.running(context, FOCUS, title, System.currentTimeMillis() + FOCUS_MILLIS));
            refreshFocus(context);
        }
    }

    private static void changeFocus(Context context, String action, String token) {
        Focus focus = refreshFocus(context);
        if (focus == null || !focus.token.equals(token)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (PAUSE.equals(action) && focus.end > 0) {
            saveFocus(context, new Focus(focus.phase, focus.title, focus.token, 0,
                    Math.max(1, focus.end - now), 0, -1));
        } else if (RESUME.equals(action) && focus.end == 0) {
            saveFocus(context, new Focus(focus.phase, focus.title, focus.token, now + focus.remaining, 0,
                    SystemClock.elapsedRealtime() + focus.remaining, bootCount(context)));
        } else if (SKIP.equals(action)) {
            saveFocus(context, focus.phase == FOCUS ? Focus.running(context, BREAK, focus.title, now + BREAK_MILLIS) : null);
        }
        refreshFocus(context);
    }

    private static Focus refreshFocus(Context context) {
        Focus focus = readFocus(context);
        long now = System.currentTimeMillis();
        if (focus != null && focus.end > 0) {
            long end = focus.end;
            if (focus.boot >= 0 && focus.boot == bootCount(context) && focus.elapsedEnd > 0) {
                end = now + focus.elapsedEnd - SystemClock.elapsedRealtime();
            }
            if (end <= now) {
                long breakEnd = end + BREAK_MILLIS;
                focus = focus.phase == FOCUS && breakEnd > now
                        ? Focus.running(context, BREAK, focus.title, breakEnd) : null;
                saveFocus(context, focus);
            } else if (Math.abs(end - focus.end) > 1000) {
                focus = new Focus(focus.phase, focus.title, focus.token, end, 0, focus.elapsedEnd, focus.boot);
                saveFocus(context, focus);
            }
        }

        if (focus == null || focus.end == 0) {
            cancelAlarm(context, FOCUS_ALARM);
        } else {
            ReminderScheduler.setAlarm(context, focus.end, alarm(context, FOCUS_ALARM, PendingIntent.FLAG_UPDATE_CURRENT));
        }
        if (focus == null) {
            context.getSystemService(NotificationManager.class).cancel(FOCUS_TAG, NOTIFICATION_ID);
        } else {
            showFocusNotification(context, focus);
        }
        return focus;
    }

    private static void showFocusNotification(Context context, Focus focus) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(FOCUS_CHANNEL, "Focus timer", NotificationManager.IMPORTANCE_LOW));
        boolean paused = focus.end == 0;
        String title = focus.phase == FOCUS ? "Focus timer" : "Short break";
        String detail = paused ? countdown(focus.remaining) + " left · Paused"
                : focus.phase == BREAK ? "Take a five-minute break" : focus.title.isEmpty() ? "25-minute study session" : focus.title;
        Notification.Builder builder = new Notification.Builder(context, FOCUS_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(detail)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(Build.VERSION.SDK_INT >= 31 ? Notification.CATEGORY_STOPWATCH : Notification.CATEGORY_PROGRESS)
                .setContentIntent(openHome(context))
                .setShowWhen(!paused).setUsesChronometer(!paused)
                .addAction(new Notification.Action.Builder(null, paused ? "Resume" : "Pause",
                        focusControl(context, focus, paused ? RESUME : PAUSE)).build())
                .addAction(new Notification.Action.Builder(null, "Skip", focusControl(context, focus, SKIP)).build());
        if (!paused) {
            builder.setWhen(focus.end).setChronometerCountDown(true);
        }
        showNotification(manager, FOCUS_TAG, builder.build());
    }

    private static void openRecap(MainActivity activity) {
        SharedPreferences settings = preferences(activity);
        if (!settings.getBoolean(RECAP_ENABLED, false)) {
            chooseRecapTime(activity);
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Evening recap")
                .setItems(new String[]{"Change time", "Turn off"}, (ignored, selected) -> {
                    if (selected == 0) {
                        chooseRecapTime(activity);
                    } else {
                        settings.edit().putBoolean(RECAP_ENABLED, false).apply();
                        scheduleRecap(activity);
                        activity.getSystemService(NotificationManager.class).cancel(RECAP_TAG, NOTIFICATION_ID);
                        Toast.makeText(activity, "Evening recap turned off", Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("Close", null).create();
        activity.showHomeDialog(dialog);
    }

    private static void chooseRecapTime(MainActivity activity) {
        SharedPreferences settings = preferences(activity);
        LocalTime time = recapTime(settings);
        TimePickerDialog picker = new TimePickerDialog(activity, (ignored, hour, minute) -> {
            settings.edit().putInt(RECAP_MINUTE, hour * 60 + minute).putBoolean(RECAP_ENABLED, true).apply();
            scheduleRecap(activity);
            requestNotifications(activity);
            Toast.makeText(activity, "Evening recap set for " + recapTimeLabel(activity, LocalTime.of(hour, minute)),
                    Toast.LENGTH_SHORT).show();
        }, time.getHour(), time.getMinute(), DateFormat.is24HourFormat(activity));
        picker.setTitle("Evening recap time");
        activity.showHomeDialog(picker);
    }

    private static void scheduleRecap(Context context) {
        SharedPreferences settings = preferences(context);
        if (!settings.getBoolean(RECAP_ENABLED, false)) {
            cancelAlarm(context, RECAP_ALARM);
            return;
        }
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate date = now.atZone(zone).toLocalDate();
        LocalTime time = recapTime(settings);
        if (!date.atTime(time).atZone(zone).toInstant().isAfter(now) || settings.getLong(LAST_RECAP, Long.MIN_VALUE) == date.toEpochDay()) {
            date = date.plusDays(1);
        }
        ReminderScheduler.setAlarm(context, date.atTime(time).atZone(zone).toInstant().toEpochMilli(),
                alarm(context, RECAP_ALARM, PendingIntent.FLAG_UPDATE_CURRENT));
    }

    private static void deliverRecap(Context context) {
        SharedPreferences settings = preferences(context);
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        LocalDate today = now.atZone(zone).toLocalDate();
        if (settings.getBoolean(RECAP_ENABLED, false)
                && !today.atTime(recapTime(settings)).atZone(zone).toInstant().isAfter(now)
                && settings.getLong(LAST_RECAP, Long.MIN_VALUE) != today.toEpochDay()) {
            settings.edit().putLong(LAST_RECAP, today.toEpochDay()).apply();
            showRecapNotification(context, today);
        }
        scheduleRecap(context);
    }

    private static void showRecapNotification(Context context, LocalDate today) {
        ReminderStore store = new ReminderStore(context);
        Map<Integer, Integer> trackedMinutes = new HashMap<>();
        for (ReminderStore.Completion completion : store.completions()) {
            if (today.equals(completion.day)) {
                trackedMinutes.put(completion.id, completion.minutes);
            }
        }
        int done = 0;
        int left = 0;
        long minutes = 0;
        for (Reminder reminder : store.all()) {
            if (!reminder.isRegularDay(today) || store.isDismissed(reminder.id, today)) {
                continue;
            }
            Integer completedMinutes = trackedMinutes.get(reminder.id);
            if (completedMinutes == null) {
                left++;
            } else {
                done++;
                minutes += completedMinutes;
            }
        }
        String summary = done == 0 && left == 0 ? "No study activities planned today"
                : done + " done · " + left + " left" + (minutes == 0 ? "" : " · " + minutes + " min studied");
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(RECAP_CHANNEL, "Evening recap", NotificationManager.IMPORTANCE_DEFAULT));
        Notification notification = new Notification.Builder(context, RECAP_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Evening recap").setContentText(summary)
                .setStyle(new Notification.BigTextStyle().bigText(summary)).setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(openHome(context)).build();
        showNotification(manager, RECAP_TAG, notification);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Focus readFocus(Context context) {
        SharedPreferences prefs = preferences(context);
        int phase = prefs.getInt(PHASE, 0);
        return phase == 0 ? null : new Focus(phase, prefs.getString(TITLE, ""), prefs.getString(TOKEN, ""),
                prefs.getLong(END, 0), prefs.getLong(REMAINING, 0), prefs.getLong(ELAPSED_END, 0), prefs.getInt(BOOT, -1));
    }

    private static void saveFocus(Context context, Focus focus) {
        SharedPreferences.Editor changes = preferences(context).edit();
        if (focus == null) {
            changes.remove(PHASE).remove(TITLE).remove(TOKEN).remove(END).remove(REMAINING).remove(ELAPSED_END).remove(BOOT);
        } else {
            changes.putInt(PHASE, focus.phase).putString(TITLE, focus.title).putString(TOKEN, focus.token)
                    .putLong(END, focus.end).putLong(REMAINING, focus.remaining).putLong(ELAPSED_END, focus.elapsedEnd)
                    .putInt(BOOT, focus.boot);
        }
        changes.apply();
    }

    private static PendingIntent alarm(Context context, String action, int flags) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, StudyReceiver.class).setAction(action),
                flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void cancelAlarm(Context context, String action) {
        PendingIntent pending = alarm(context, action, PendingIntent.FLAG_NO_CREATE);
        if (pending != null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
        }
    }

    private static PendingIntent focusControl(Context context, Focus focus, String action) {
        Intent intent = new Intent(context, StudyReceiver.class).setAction(action)
                .setData(Uri.fromParts("daymark-focus", focus.token, null)).putExtra(TOKEN, focus.token);
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openHome(Context context) {
        Intent intent = new Intent(context, MainActivity.class).setAction("app.daymark.schedule.study.HOME")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void showNotification(NotificationManager manager, String tag, Notification notification) {
        try {
            if (manager.areNotificationsEnabled()) {
                manager.notify(tag, NOTIFICATION_ID, notification);
            }
        } catch (SecurityException permissionChanged) {
            // The notification permission can be revoked while a timer is running.
        }
    }

    private static void requestNotifications(MainActivity activity) {
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }
    }

    private static LocalTime recapTime(SharedPreferences settings) {
        int minute = settings.getInt(RECAP_MINUTE, DEFAULT_RECAP_MINUTE);
        return LocalTime.of(minute / 60, minute % 60);
    }

    private static String recapTimeLabel(Context context, LocalTime time) {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern(
                DateFormat.is24HourFormat(context) ? "HH:mm" : "h:mm a", Locale.getDefault());
        return time.format(formatter);
    }

    private static String focusLabel(Focus focus) {
        long remaining = focus.end == 0 ? focus.remaining : focus.end - System.currentTimeMillis();
        return (focus.phase == FOCUS ? "Focus" : "Short break") + " · " + countdown(remaining)
                + (focus.end == 0 ? " paused" : " left");
    }

    private static String countdown(long millis) {
        long seconds = (Math.max(0, millis) + 999) / 1000;
        return String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60);
    }

    private static int bootCount(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (SecurityException restricted) {
            return -1;
        }
    }

    private static final class Focus {
        final int phase;
        final String title;
        final String token;
        final long end;
        final long remaining;
        final long elapsedEnd;
        final int boot;

        Focus(int phase, String title, String token, long end, long remaining, long elapsedEnd, int boot) {
            this.phase = phase;
            this.title = title;
            this.token = token;
            this.end = end;
            this.remaining = remaining;
            this.elapsedEnd = elapsedEnd;
            this.boot = boot;
        }

        static Focus running(Context context, int phase, String title, long end) {
            return new Focus(phase, title, UUID.randomUUID().toString(), end, 0,
                    SystemClock.elapsedRealtime() + end - System.currentTimeMillis(), bootCount(context));
        }
    }
}
