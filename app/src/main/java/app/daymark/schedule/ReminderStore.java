package app.daymark.schedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ReminderStore {
    private static final Object LOCK = new Object();
    private static final String REMINDER = "reminder_";
    private static final String ARMED = "armed_";
    private static final String DELIVERED = "delivered_";
    private static final String PENDING = "pending_";
    private static final String DONE = "done_";
    private static final String DISMISSED = "dismissed_";
    private static final String SNOOZE = "snooze_";
    private static final String NEXT_ID = "next_id";

    private final SharedPreferences preferences;

    ReminderStore(Context context) {
        preferences = context.getSharedPreferences("daymark_schedule", Context.MODE_PRIVATE);
    }

    List<Reminder> all() {
        List<Reminder> reminders = new ArrayList<>();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (entry.getKey().startsWith(REMINDER) && entry.getValue() instanceof String) {
                Reminder reminder = parse((String) entry.getValue());
                if (reminder != null) {
                    reminders.add(reminder);
                }
            }
        }
        reminders.sort(Comparator.comparing((Reminder reminder) -> reminder.date)
                .thenComparing(reminder -> reminder.time)
                .thenComparingInt(reminder -> reminder.id));
        return reminders;
    }

    Reminder find(int id) {
        return parse(preferences.getString(REMINDER + id, null));
    }

    Reminder save(Reminder reminder) {
        synchronized (LOCK) {
            SharedPreferences.Editor changes = preferences.edit();
            int id = reminder.id;
            if (id == 0) {
                id = preferences.getInt(NEXT_ID, 1);
                changes.putInt(NEXT_ID, Math.incrementExact(id));
            }
            Reminder saved = reminder.withId(id);
            Reminder previous = find(id);
            if (previous != null && !previous.sameTiming(saved)) {
                changes.remove(ARMED + id).remove(DELIVERED + id);
                removeOccurrenceKeys(changes, SNOOZE, id);
                removeOccurrenceKeys(changes, PENDING, id);
            }
            commit(changes.putString(REMINDER + id, encode(saved)));
            return saved;
        }
    }

    void delete(int id) {
        synchronized (LOCK) {
            SharedPreferences.Editor changes = preferences.edit().remove(REMINDER + id)
                    .remove(ARMED + id).remove(DELIVERED + id);
            removeOccurrenceKeys(changes, SNOOZE, id);
            removeOccurrenceKeys(changes, DISMISSED, id);
            removeOccurrenceKeys(changes, PENDING, id);
            commit(changes);
        }
    }

    private void removeOccurrenceKeys(SharedPreferences.Editor changes, String prefix, int id) {
        String beginning = prefix + id + "/";
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(beginning)) {
                changes.remove(key);
            }
        }
    }

    Alarm armed(int id) {
        String value = preferences.getString(ARMED + id, "");
        String[] parts = value.split("/", 2);
        if (parts.length != 2) {
            return null;
        }
        try {
            return new Alarm(LocalDate.parse(parts[0]), Long.parseLong(parts[1]));
        } catch (DateTimeException | NumberFormatException invalid) {
            return null;
        }
    }

    void arm(int id, Alarm alarm) {
        synchronized (LOCK) {
            commit(preferences.edit().putString(ARMED + id, alarm.day + "/" + alarm.millis));
        }
    }

    void disarm(int id) {
        synchronized (LOCK) {
            if (preferences.contains(ARMED + id)) {
                commit(preferences.edit().remove(ARMED + id));
            }
        }
    }

    LocalDate lastDelivered(int id) {
        long day = preferences.getLong(DELIVERED + id, Long.MIN_VALUE);
        return day == Long.MIN_VALUE ? null : LocalDate.ofEpochDay(day);
    }

    boolean claim(int id, Alarm alarm) {
        synchronized (LOCK) {
            if (!alarm.matches(armed(id))) {
                return false;
            }
            SharedPreferences.Editor changes = preferences.edit().remove(ARMED + id)
                    .putLong(DELIVERED + id, alarm.day.toEpochDay());
            Reminder reminder = find(id);
            if (reminder != null && reminder.isRegularDay(alarm.day) && !resolved(id, alarm.day)) {
                changes.putBoolean(key(PENDING, id, alarm.day), true);
            }
            commit(changes);
            return true;
        }
    }

    private static String encode(Reminder reminder) {
        try {
            return ReminderCodec.encode(reminder).toString();
        } catch (JSONException failure) {
            throw new IllegalStateException("Unable to encode reminder", failure);
        }
    }

    private static Reminder parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return ReminderCodec.decode(new JSONObject(value));
        } catch (JSONException | DateTimeException | IllegalArgumentException invalid) {
            Log.w("Daymark", "A saved reminder could not be read", invalid);
            return null;
        }
    }

    boolean resolved(int id, LocalDate day) {
        return isDone(id, day) || isDismissed(id, day);
    }

    boolean isDone(int id, LocalDate day) {
        return preferences.contains(key(DONE, id, day));
    }

    boolean isDismissed(int id, LocalDate day) {
        return preferences.getBoolean(key(DISMISSED, id, day), false);
    }

    void markDone(int id, LocalDate day) {
        synchronized (LOCK) {
            Reminder reminder = find(id);
            if (reminder == null || !reminder.isRegularDay(day) || resolved(id, day)) {
                return;
            }
            Completion completion = new Completion(id, day, System.currentTimeMillis(),
                    reminder.subject, reminder.durationMinutes);
            commit(clearPending(preferences.edit(), id, day)
                    .putString(key(DONE, id, day), encodeCompletion(completion)));
        }
    }

    void markDismissed(int id, LocalDate day) {
        synchronized (LOCK) {
            if (!resolved(id, day)) {
                commit(clearPending(preferences.edit(), id, day).putBoolean(key(DISMISSED, id, day), true));
            }
        }
    }

    Reminder moveOccurrence(int id, LocalDate day, LocalDate newDate, LocalTime newTime) {
        synchronized (LOCK) {
            Reminder reminder = find(id);
            if (reminder == null || !reminder.isRegularDay(day) || resolved(id, day)) {
                return null;
            }
            int nextId = preferences.getInt(NEXT_ID, 1);
            Reminder moved = reminder.movedCopy(newDate, newTime).withId(nextId);
            SharedPreferences.Editor change = clearPending(preferences.edit(), id, day)
                    .putInt(NEXT_ID, Math.incrementExact(nextId))
                    .putString(REMINDER + nextId, encode(moved))
                    .putBoolean(key(DISMISSED, id, day), true);
            commit(change);
            return moved;
        }
    }

    private SharedPreferences.Editor clearPending(SharedPreferences.Editor editor, int id, LocalDate day) {
        return editor.remove(key(PENDING, id, day)).remove(key(SNOOZE, id, day));
    }

    void setSnooze(int id, LocalDate day, long millis) {
        synchronized (LOCK) {
            if (!resolved(id, day) && find(id) != null) {
                commit(preferences.edit().putLong(key(SNOOZE, id, day), millis));
            }
        }
    }

    List<Snooze> snoozes() {
        List<Snooze> snoozes = new ArrayList<>();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (entry.getKey().startsWith(SNOOZE) && entry.getValue() instanceof Long) {
                Occurrence occurrence = parseKey(entry.getKey(), SNOOZE);
                if (occurrence != null) {
                    snoozes.add(new Snooze(occurrence.id, occurrence.day, (Long) entry.getValue()));
                }
            }
        }
        return snoozes;
    }

    boolean claimSnooze(int id, LocalDate day, long millis) {
        synchronized (LOCK) {
            String key = key(SNOOZE, id, day);
            if (preferences.getLong(key, Long.MIN_VALUE) != millis) {
                return false;
            }
            commit(preferences.edit().remove(key));
            return !resolved(id, day);
        }
    }

    List<Occurrence> overdue(List<Reminder> reminders, Instant now, ZoneId zone) {
        Map<Integer, Reminder> byId = new HashMap<>();
        Map<String, Occurrence> result = new HashMap<>();
        LocalDate today = now.atZone(zone).toLocalDate();
        for (Reminder reminder : reminders) {
            byId.put(reminder.id, reminder);
            addOverdue(result, reminder, reminder.previousRegularDay(now, zone), now, zone);
            addOverdue(result, reminder, reminder.previousRegularDay(today.atStartOfDay(zone).toInstant(), zone), now, zone);
        }
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(PENDING)) {
                Occurrence occurrence = parseKey(key, PENDING);
                if (occurrence != null) {
                    addOverdue(result, byId.get(occurrence.id), occurrence.day, now, zone);
                }
            }
        }
        List<Occurrence> pending = new ArrayList<>(result.values());
        pending.sort(Comparator.comparing((Occurrence occurrence) -> occurrence.day)
                .thenComparingInt(occurrence -> occurrence.id));
        return pending;
    }

    private void addOverdue(Map<String, Occurrence> result, Reminder reminder, LocalDate day,
            Instant now, ZoneId zone) {
        if (reminder == null || day == null || !reminder.isRegularDay(day) || resolved(reminder.id, day)) {
            return;
        }
        Instant due = reminder.occurrenceFor(day, zone).plusSeconds(reminder.durationMinutes * 60L);
        if (due.isBefore(now) && preferences.getLong(key(SNOOZE, reminder.id, day), 0L) <= now.toEpochMilli()) {
            result.put(key(PENDING, reminder.id, day), new Occurrence(reminder.id, day));
        }
    }

    List<Completion> completions() {
        List<Completion> result = new ArrayList<>();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (entry.getKey().startsWith(DONE) && entry.getValue() instanceof String) {
                Occurrence occurrence = parseKey(entry.getKey(), DONE);
                if (occurrence != null) {
                    try {
                        result.add(decodeCompletion(occurrence, new JSONObject((String) entry.getValue())));
                    } catch (JSONException invalid) {
                        Log.w("Daymark", "A completion could not be read", invalid);
                    }
                }
            }
        }
        return result;
    }

    List<Occurrence> dismissedOccurrences() {
        List<Occurrence> results = new ArrayList<>();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            if (entry.getKey().startsWith(DISMISSED) && Boolean.TRUE.equals(entry.getValue())) {
                Occurrence occurrence = parseKey(entry.getKey(), DISMISSED);
                if (occurrence != null) {
                    results.add(occurrence);
                }
            }
        }
        return results;
    }

    private static String encodeCompletion(Completion completion) {
        try {
            return new JSONObject().put("millis", completion.millis).put("subject", completion.subject)
                    .put("minutes", completion.minutes).toString();
        } catch (JSONException failure) {
            throw new IllegalStateException("Unable to record completion", failure);
        }
    }

    private static Completion decodeCompletion(Occurrence occurrence, JSONObject value) throws JSONException {
        int minutes = value.optInt("minutes");
        if (minutes < 0 || minutes > 1440) {
            throw new JSONException("Invalid completion duration");
        }
        return new Completion(occurrence.id, occurrence.day, value.getLong("millis"),
                value.optString("subject"), minutes);
    }

    private static String key(String prefix, int id, LocalDate day) {
        return prefix + id + "/" + day;
    }

    private static Occurrence parseKey(String key, String prefix) {
        String[] parts = key.substring(prefix.length()).split("/", 2);
        if (parts.length != 2) {
            return null;
        }
        try {
            return new Occurrence(Integer.parseInt(parts[0]), LocalDate.parse(parts[1]));
        } catch (DateTimeException | NumberFormatException invalid) {
            return null;
        }
    }

    String exportBackup() {
        synchronized (LOCK) {
            try {
                JSONArray reminders = new JSONArray();
                for (Reminder reminder : all()) {
                    reminders.put(ReminderCodec.encode(reminder));
                }
                JSONArray completed = new JSONArray();
                for (Completion item : completions()) {
                    completed.put(new JSONObject(encodeCompletion(item)).put("id", item.id)
                            .put("day", item.day.toString()));
                }
                JSONArray dismissed = new JSONArray();
                for (Occurrence occurrence : dismissedOccurrences()) {
                    dismissed.put(new JSONObject().put("id", occurrence.id).put("day", occurrence.day.toString()));
                }
                return new JSONObject().put("format", "daymark-backup").put("version", 1)
                        .put("reminders", reminders).put("completed", completed).put("moved", dismissed).toString(2);
            } catch (JSONException failure) {
                throw new IllegalStateException("Unable to create backup", failure);
            }
        }
    }

    int importBackup(String content) {
        synchronized (LOCK) {
            try {
                JSONObject backup = new JSONObject(content);
                if (!"daymark-backup".equals(backup.getString("format")) || backup.getInt("version") != 1) {
                    throw new JSONException("Unsupported backup format");
                }
                return mergeBackup(backup);
            } catch (JSONException | DateTimeException | IllegalArgumentException failure) {
                throw new IllegalArgumentException("This is not a valid Daymark backup", failure);
            }
        }
    }

    private int mergeBackup(JSONObject backup) throws JSONException {
        JSONArray imported = backup.getJSONArray("reminders");
        Map<String, ArrayDeque<Integer>> existing = new HashMap<>();
        Set<Integer> activeIds = new HashSet<>();
        for (Reminder reminder : all()) {
            existing.computeIfAbsent(encode(reminder.withId(0)), ignored -> new ArrayDeque<>()).add(reminder.id);
            activeIds.add(reminder.id);
        }
        Map<String, Integer> archivedCopies = new HashMap<>();
        for (Completion completion : completions()) {
            if (!activeIds.contains(completion.id)) {
                archivedCopies.merge(completionFingerprint(completion), 1, Integer::sum);
            }
        }
        Map<Integer, Integer> ids = new HashMap<>();
        SharedPreferences.Editor changes = preferences.edit();
        int nextId = preferences.getInt(NEXT_ID, 1);
        int added = 0;
        for (int index = 0; index < imported.length(); index++) {
            Reminder reminder = ReminderCodec.decode(imported.getJSONObject(index));
            if (ids.containsKey(reminder.id)) {
                throw new JSONException("Duplicate reminder ID in backup");
            }
            String contents = encode(reminder.withId(0));
            ArrayDeque<Integer> matches = existing.get(contents);
            Integer id = matches == null ? null : matches.poll();
            if (id == null) {
                id = nextId;
                nextId = Math.incrementExact(nextId);
                changes.putString(REMINDER + id, encode(reminder.withId(id)));
                added++;
            }
            ids.put(reminder.id, id);
        }

        Set<String> importedDone = new HashSet<>();
        Map<Integer, Integer> archivedIds = new HashMap<>();
        JSONArray done = backup.has("completed") ? backup.getJSONArray("completed") : null;
        if (done != null) {
            for (int index = 0; index < done.length(); index++) {
                JSONObject entry = done.getJSONObject(index);
                int originalId = entry.getInt("id");
                if (originalId <= 0) {
                    throw new JSONException("Invalid completion identity");
                }
                LocalDate day = ReminderCodec.date(entry.getString("day"));
                Completion item = decodeCompletion(new Occurrence(originalId, day), entry);
                Integer id = ids.get(originalId);
                if (id == null) {
                    String signature = completionFingerprint(item);
                    int copies = archivedCopies.getOrDefault(signature, 0);
                    if (copies > 0) {
                        archivedCopies.put(signature, copies - 1);
                        continue;
                    }
                    id = archivedIds.get(originalId);
                    if (id == null) {
                        id = nextId;
                        nextId = Math.incrementExact(nextId);
                        archivedIds.put(originalId, id);
                    }
                }
                String key = key(DONE, id, day);
                if (!resolved(id, day) && importedDone.add(key)) {
                    clearPending(changes, id, day).putString(key, encodeCompletion(item));
                }
            }
        }

        JSONArray moved = backup.has("moved") ? backup.getJSONArray("moved") : null;
        if (moved != null) {
            for (int index = 0; index < moved.length(); index++) {
                JSONObject entry = moved.getJSONObject(index);
                Integer id = ids.get(entry.getInt("id"));
                if (id != null) {
                    LocalDate day = ReminderCodec.date(entry.getString("day"));
                    if (!resolved(id, day) && !importedDone.contains(key(DONE, id, day))) {
                        clearPending(changes, id, day).putBoolean(key(DISMISSED, id, day), true);
                    }
                }
            }
        }
        commit(changes.putInt(NEXT_ID, nextId));
        return added;
    }

    private static String completionFingerprint(Completion item) {
        return item.day + "/" + encodeCompletion(item);
    }

    private static void commit(SharedPreferences.Editor changes) {
        if (!changes.commit()) {
            throw new IllegalStateException("Unable to save the schedule");
        }
    }

    static final class Alarm {
        final LocalDate day;
        final long millis;

        Alarm(LocalDate day, long millis) {
            this.day = day;
            this.millis = millis;
        }

        boolean matches(Alarm other) {
            return other != null && millis == other.millis && day.equals(other.day);
        }
    }

    static class Occurrence {
        final int id;
        final LocalDate day;

        Occurrence(int id, LocalDate day) {
            this.id = id;
            this.day = day;
        }
    }

    static final class Snooze extends Occurrence {
        final long millis;

        Snooze(int id, LocalDate day, long millis) {
            super(id, day);
            this.millis = millis;
        }
    }

    static final class Completion extends Occurrence {
        final long millis;
        final String subject;
        final int minutes;

        Completion(int id, LocalDate day, long millis, String subject, int minutes) {
            super(id, day);
            this.millis = millis;
            this.subject = subject;
            this.minutes = minutes;
        }
    }
}
