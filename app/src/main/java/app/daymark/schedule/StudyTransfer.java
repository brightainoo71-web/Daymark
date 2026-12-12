package app.daymark.schedule;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

final class StudyTransfer {
    private static final int BACKUP = 4100;
    private static final int RESTORE = 4101;
    private static final int CALENDAR = 4102;
    private static final int PLAN = 4103;
    private static final int MAX_BACKUP_CHARS = 16 * 1024 * 1024;
    private static final DateTimeFormatter ICAL_TIME = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT);
    private static final String[] ICAL_DAYS = {"MO", "TU", "WE", "TH", "FR", "SA", "SU"};
    private static final String[] DAY_LABELS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private StudyTransfer() {}

    static void backup(MainActivity activity) {
        save(activity, BACKUP, "application/json", "Daymark backup", "json");
    }

    static void restore(MainActivity activity) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        openPicker(activity, pick, RESTORE);
    }

    static void exportCalendar(MainActivity activity) {
        save(activity, CALENDAR, "text/calendar", "Daymark calendar", "ics");
    }

    static void exportPlan(MainActivity activity) {
        save(activity, PLAN, "text/plain", "Daymark study plan", "txt");
    }

    private static void save(MainActivity activity, int request, String mime, String name, String extension) {
        Intent pick = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)
                .putExtra(Intent.EXTRA_TITLE, name + " " + LocalDate.now() + "." + extension);
        openPicker(activity, pick, request);
    }

    @SuppressWarnings("deprecation")
    private static void openPicker(MainActivity activity, Intent pick, int request) {
        try {
            activity.startActivityForResult(pick, request);
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "The Android file picker is unavailable", Toast.LENGTH_LONG).show();
        }
    }

    static boolean onResult(MainActivity activity, int request, int result, Intent data) {
        if (request != BACKUP && request != RESTORE && request != CALENDAR && request != PLAN) {
            return false;
        }
        if (result == Activity.RESULT_OK && data != null && data.getData() != null) {
            Uri document = data.getData();
            new Thread(() -> transfer(activity, request, document), "Daymark file transfer").start();
        }
        return true;
    }

    private static void transfer(MainActivity activity, int request, Uri document) {
        Context context = activity.getApplicationContext();
        ReminderStore store = new ReminderStore(context);
        try {
            if (request == RESTORE) {
                int added = store.importBackup(read(context, document));
                activity.runOnUiThread(() -> {
                    ReminderScheduler.reconcile(context);
                    context.sendBroadcast(new Intent(ReminderScheduler.ACTION_CHANGED).setPackage(context.getPackageName()));
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        Toast.makeText(activity, added == 0 ? "Backup restored" : added == 1
                                ? "Restored 1 reminder" : "Restored " + added + " reminders", Toast.LENGTH_SHORT).show();
                    }
                });
            } else {
                String content = request == BACKUP ? store.exportBackup() : request == CALENDAR ? calendar(store) : plan(store);
                write(context, document, content);
                notifyResult(activity, request == BACKUP ? "Backup saved" : "Export saved", Toast.LENGTH_SHORT);
            }
        } catch (IllegalArgumentException invalid) {
            Log.w("Daymark", "Invalid study transfer", invalid);
            notifyResult(activity, request == RESTORE ? "Choose a valid Daymark backup file" : "Could not export your plan",
                    Toast.LENGTH_LONG);
        } catch (IOException | IllegalStateException | SecurityException failure) {
            Log.w("Daymark", "Study file transfer failed", failure);
            notifyResult(activity, request == RESTORE ? "Could not read this backup" : "Could not save the file", Toast.LENGTH_LONG);
        }
    }

    private static void notifyResult(MainActivity activity, String message, int length) {
        activity.runOnUiThread(() -> Toast.makeText(activity.getApplicationContext(), message, length).show());
    }

    private static String read(Context context, Uri document) throws IOException {
        InputStream input = context.getContentResolver().openInputStream(document);
        if (input == null) {
            throw new IOException("No content stream for backup");
        }
        try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            StringBuilder content = new StringBuilder();
            char[] buffer = new char[8192];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                if (content.length() + count > MAX_BACKUP_CHARS) {
                    throw new IOException("Backup is too large to open");
                }
                content.append(buffer, 0, count);
            }
            return content.length() > 0 && content.charAt(0) == '\uFEFF' ? content.substring(1) : content.toString();
        }
    }

    private static void write(Context context, Uri document, String content) throws IOException {
        OutputStream output = context.getContentResolver().openOutputStream(document, "w");
        if (output == null) {
            throw new IOException("No writable content stream");
        }
        try (Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }

    private static String calendar(ReminderStore store) {
        Map<Integer, List<LocalDate>> moved = movedDates(store);
        String timestamp = ICAL_TIME.withZone(ZoneOffset.UTC).format(Instant.now()) + "Z";
        StringBuilder output = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Daymark//Study plan//EN\r\nCALSCALE:GREGORIAN\r\n");
        for (Reminder reminder : store.all()) {
            LocalDate first = firstRegularDay(reminder);
            List<LocalDate> exceptions = moved.get(reminder.id);
            if (first == null || (reminder.repeat == Reminder.Repeat.ONCE && exceptions != null && exceptions.contains(first))) {
                continue;
            }
            LocalDateTime start = first.atTime(reminder.time);
            line(output, "BEGIN:VEVENT");
            line(output, "UID:" + reminder.id + "-" + reminder.date + "@daymark.local");
            line(output, "DTSTAMP:" + timestamp);
            line(output, "DTSTART:" + ICAL_TIME.format(start));
            if (reminder.durationMinutes > 0) {
                line(output, "DTEND:" + ICAL_TIME.format(start.plusMinutes(reminder.durationMinutes)));
            }
            line(output, "SUMMARY:" + escape(reminder.title));
            if (!reminder.subject.isEmpty()) {
                line(output, "CATEGORIES:" + escape(reminder.subject));
            }
            String detail = description(reminder);
            if (!detail.isEmpty()) {
                line(output, "DESCRIPTION:" + escape(detail));
            }
            recurrence(output, reminder, first);
            if (exceptions != null && reminder.repeats()) {
                for (LocalDate day : exceptions) {
                    if (reminder.isRegularDay(day)) {
                        line(output, "EXDATE:" + ICAL_TIME.format(day.atTime(reminder.time)));
                    }
                }
            }
            line(output, "END:VEVENT");
        }
        line(output, "END:VCALENDAR");
        return output.toString();
    }

    private static Map<Integer, List<LocalDate>> movedDates(ReminderStore store) {
        Map<Integer, List<LocalDate>> moved = new HashMap<>();
        for (ReminderStore.Occurrence occurrence : store.dismissedOccurrences()) {
            moved.computeIfAbsent(occurrence.id, ignored -> new ArrayList<>()).add(occurrence.day);
        }
        return moved;
    }

    private static LocalDate firstRegularDay(Reminder reminder) {
        LocalDate day = reminder.date;
        int searchDays = reminder.repeat == Reminder.Repeat.WEEKDAYS ? 7 * reminder.weekInterval : 1;
        for (int index = 0; index < searchDays; index++) {
            if (reminder.isRegularDay(day)) {
                return day;
            }
            day = day.plusDays(1);
        }
        return null;
    }

    private static void recurrence(StringBuilder output, Reminder reminder, LocalDate first) {
        if (reminder.repeat == Reminder.Repeat.SPACED) {
            LocalDate day = reminder.nextOccurrenceAfter(first);
            while (day != null) {
                if (reminder.isRegularDay(day)) {
                    line(output, "RDATE:" + ICAL_TIME.format(day.atTime(reminder.time)));
                }
                day = reminder.nextOccurrenceAfter(day);
            }
        } else if (reminder.repeat == Reminder.Repeat.DAILY || reminder.repeat == Reminder.Repeat.WEEKDAYS) {
            String rule = reminder.repeat == Reminder.Repeat.DAILY ? "FREQ=DAILY"
                    : "FREQ=WEEKLY;INTERVAL=" + reminder.weekInterval + ";WKST=MO;BYDAY=" + weekdays(reminder, ICAL_DAYS, ",");
            if (reminder.endDate != null) {
                rule += ";UNTIL=" + ICAL_TIME.format(reminder.endDate.atTime(reminder.time));
            }
            line(output, "RRULE:" + rule);
        }
    }

    private static String weekdays(Reminder reminder, String[] labels, String delimiter) {
        StringJoiner days = new StringJoiner(delimiter);
        for (int index = 0; index < labels.length; index++) {
            if ((reminder.weekdaysMask & (1 << index)) != 0) {
                days.add(labels[index]);
            }
        }
        return days.toString();
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\r\n", "\n").replace("\r", "\n")
                .replace("\n", "\\n").replace(";", "\\;").replace(",", "\\,");
    }

    private static void line(StringBuilder output, String value) {
        int bytes = 0;
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            int size = codePoint <= 0x7f ? 1 : codePoint <= 0x7ff ? 2 : codePoint <= 0xffff ? 3 : 4;
            if (bytes + size > 75) {
                output.append("\r\n ");
                bytes = 1;
            }
            output.appendCodePoint(codePoint);
            bytes += size;
            index += Character.charCount(codePoint);
        }
        output.append("\r\n");
    }

    private static String plan(ReminderStore store) {
        Map<Integer, List<LocalDate>> moved = movedDates(store);
        StringBuilder output = new StringBuilder("Daymark study plan\n");
        DateTimeFormatter date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
        DateTimeFormatter time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT);
        for (Reminder reminder : store.all()) {
            LocalDate first = firstRegularDay(reminder);
            List<LocalDate> exceptions = moved.get(reminder.id);
            if (first == null || (reminder.repeat == Reminder.Repeat.ONCE && exceptions != null && exceptions.contains(first))) {
                continue;
            }
            output.append('\n').append(first.format(date)).append(" at ").append(reminder.time.format(time))
                    .append(" — ").append(reminder.title).append('\n');
            String detail = description(reminder);
            if (!detail.isEmpty()) {
                output.append(detail).append('\n');
            }
            if (reminder.durationMinutes > 0) {
                output.append(reminder.durationMinutes).append(" minutes\n");
            }
            if (reminder.repeat == Reminder.Repeat.DAILY) {
                output.append("Repeats daily\n");
            } else if (reminder.repeat == Reminder.Repeat.WEEKDAYS) {
                output.append(reminder.weekInterval == 2 ? "Repeats every two weeks on " : "Repeats weekly on ")
                        .append(weekdays(reminder, DAY_LABELS, ", ")).append('\n');
            } else if (reminder.repeat == Reminder.Repeat.SPACED) {
                output.append("Spaced review\n");
            }
            if (reminder.endDate != null) {
                output.append("Ends ").append(reminder.endDate.format(date)).append('\n');
            }
            if (exceptions != null && reminder.repeats()) {
                exceptions.sort(LocalDate::compareTo);
                StringJoiner dates = new StringJoiner(", ");
                for (LocalDate day : exceptions) {
                    if (reminder.isRegularDay(day)) {
                        dates.add(day.format(date));
                    }
                }
                if (dates.length() > 0) {
                    output.append("Moved occurrences: ").append(dates).append('\n');
                }
            }
        }
        return output.toString();
    }

    private static String description(Reminder reminder) {
        StringJoiner lines = new StringJoiner("\n");
        if (!reminder.subject.isEmpty()) {
            lines.add("Subject: " + reminder.subject);
        }
        if (reminder.deadline) {
            lines.add(reminder.prepReminders ? "Deadline · preparation alerts 7, 3 and 1 day before" : "Deadline");
        }
        if (!reminder.note.isEmpty()) {
            lines.add(reminder.note);
        }
        for (Reminder.ChecklistItem item : reminder.checklist) {
            lines.add((item.checked ? "[x] " : "[ ] ") + item.text);
        }
        return lines.toString();
    }
}
