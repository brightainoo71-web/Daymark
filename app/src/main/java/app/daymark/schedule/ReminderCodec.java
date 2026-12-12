package app.daymark.schedule;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

final class ReminderCodec {
    private ReminderCodec() {}

    static JSONObject encode(Reminder reminder) throws JSONException {
        JSONArray checklist = new JSONArray();
        for (Reminder.ChecklistItem item : reminder.checklist) {
            checklist.put(new JSONObject().put("text", item.text).put("checked", item.checked));
        }
        JSONObject result = new JSONObject()
                .put("id", reminder.id)
                .put("title", reminder.title)
                .put("note", reminder.note)
                .put("date", reminder.date.toString())
                .put("time", reminder.time.toString())
                .put("daily", reminder.daily)
                .put("repeat", reminder.repeat.name())
                .put("weekdays", reminder.weekdaysMask)
                .put("week_interval", reminder.weekInterval)
                .put("subject", reminder.subject)
                .put("duration_minutes", reminder.durationMinutes)
                .put("deadline", reminder.deadline)
                .put("prep_reminders", reminder.prepReminders)
                .put("alert", reminder.alert.name())
                .put("checklist", checklist);
        if (reminder.endDate != null) {
            result.put("end_date", reminder.endDate.toString());
        }
        return result;
    }

    static Reminder decode(JSONObject json) throws JSONException {
        int id = json.getInt("id");
        String title = json.getString("title");
        if (id <= 0 || title.trim().isEmpty()) {
            throw new JSONException("Invalid reminder identity");
        }
        LocalDate start = date(json.getString("date"));
        String endText = json.optString("end_date", "");
        LocalDate end = endText.isEmpty() ? null : date(endText);
        if (end != null && end.isBefore(start)) {
            throw new JSONException("The end date is before the start date");
        }
        Reminder.Repeat defaultRepeat = json.optBoolean("daily") ? Reminder.Repeat.DAILY : Reminder.Repeat.ONCE;
        Reminder.Repeat repeat = Reminder.Repeat.valueOf(json.optString("repeat", defaultRepeat.name()));
        int weekdays = json.optInt("weekdays");
        if (repeat == Reminder.Repeat.WEEKDAYS && (weekdays & 0x7f) == 0) {
            throw new JSONException("A selected-weekdays reminder needs a day");
        }

        List<Reminder.ChecklistItem> checklist = new ArrayList<>();
        JSONArray items = json.optJSONArray("checklist");
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                String text = item.getString("text");
                if (!text.trim().isEmpty()) {
                    checklist.add(new Reminder.ChecklistItem(text, item.optBoolean("checked")));
                }
            }
        }

        return new Reminder(id, title, json.optString("note"), start, LocalTime.parse(json.getString("time")),
                repeat, weekdays, json.optInt("week_interval", 1), end, json.optString("subject"),
                json.optInt("duration_minutes"), json.optBoolean("deadline"), json.optBoolean("prep_reminders"),
                Reminder.Alert.valueOf(json.optString("alert", Reminder.Alert.NORMAL.name())), checklist);
    }

    static LocalDate date(String value) throws JSONException {
        LocalDate date = LocalDate.parse(value);
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new JSONException("Date outside the supported calendar");
        }
        return date;
    }
}
