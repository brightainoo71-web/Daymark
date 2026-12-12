package app.daymark.schedule;

import android.app.AlertDialog;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class StudyProgressPanel {
    private StudyProgressPanel() {}

    static void show(MainActivity activity, List<ReminderStore.Completion> completions) {
        DaymarkTheme.Palette colors = DaymarkTheme.palette(activity);
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Set<LocalDate> completedDays = new HashSet<>();
        Set<LocalDate> daysThisWeek = new HashSet<>();
        Map<String, Integer> minutesBySubject = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int completedThisWeek = 0;
        int minutesThisWeek = 0;

        for (ReminderStore.Completion completion : completions) {
            LocalDate day = Instant.ofEpochMilli(completion.millis).atZone(zone).toLocalDate();
            if (day.isAfter(today)) {
                continue;
            }
            completedDays.add(day);
            if (!day.isBefore(monday)) {
                completedThisWeek++;
                daysThisWeek.add(day);
                minutesThisWeek += completion.minutes;
                if (completion.minutes > 0) {
                    String name = completion.subject.isEmpty() ? "Other" : completion.subject;
                    minutesBySubject.merge(name, completion.minutes, Integer::sum);
                }
            }
        }

        int streak = 0;
        LocalDate day = completedDays.contains(today) ? today : today.minusDays(1);
        while (completedDays.contains(day)) {
            streak++;
            day = day.minusDays(1);
        }

        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int inset = DaymarkTheme.dp(activity, 22);
        content.setPadding(inset, inset, inset, inset);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        add(activity, content, "This week", 19, 700, colors.ink, 0);
        add(activity, content, count(completedThisWeek, "reminder completed", "reminders completed"),
                15, 600, colors.ink, 10);
        add(activity, content, count(daysThisWeek.size(), "day studied", "days studied"), 14, 400, colors.muted, 6);
        add(activity, content, count(streak, "day streak", "day streak"), 14, 700, colors.accent, 6);
        if (minutesThisWeek > 0) {
            add(activity, content, "Completed time blocks", 16, 700, colors.ink, 18);
            add(activity, content, duration(minutesThisWeek) + " of planned study time", 14, 400, colors.muted, 6);
            for (Map.Entry<String, Integer> subject : minutesBySubject.entrySet()) {
                add(activity, content, subject.getKey() + "  ·  " + duration(subject.getValue()),
                        14, 600, colors.ink, 7);
            }
        }
        activity.showHomeDialog(new AlertDialog.Builder(activity).setTitle("Study progress").setView(scroll)
                .setPositiveButton("Close", null).create());
    }

    private static void add(MainActivity activity, LinearLayout parent, String value, int size,
            int weight, int color, int margin) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTypeface(DaymarkTheme.body(activity, weight));
        text.setTextColor(color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = DaymarkTheme.dp(activity, margin);
        parent.addView(text, params);
    }

    private static String count(int count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    private static String duration(int minutes) {
        if (minutes < 60) {
            return minutes + " min";
        }
        return minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
    }
}
