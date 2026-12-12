package app.daymark.schedule;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

public final class MainActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 10;
    private static final String PERMISSION_PREFS = "reminder_permissions";
    private static final String ASKED_NOTIFICATIONS = "asked_notifications";
    private static final String MONTH_MODE = "month_mode";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            LocalDate today = LocalDate.now();
            if (!today.equals(lastToday) || (previewTime != null && !previewTime.isAfter(Instant.now()))) {
                syncToday();
                render(false);
            }
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
        }
    };

    private ReminderStore store;
    private LocalDate selectedDate;
    private LocalDate lastToday;
    private Instant previewTime;
    private ScrollView scroll;
    private ReminderEditor reminderEditor;
    private Dialog homeDialog;
    private DaymarkTheme.Palette colors;
    private boolean monthMode;
    private boolean showUpcoming;
    private String subjectFilter = "";
    private boolean expandCatchUp;
    private final BroadcastReceiver reminderUpdates = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ReminderScheduler.ACTION_CHANGED.equals(intent.getAction())) {
                render(false);
            }
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(DaymarkTheme.contextForAppearance(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        colors = DaymarkTheme.palette(this);
        store = new ReminderStore(this);
        lastToday = LocalDate.now();
        String savedDate = state == null ? null : state.getString("selected_date");
        selectedDate = savedDate == null ? lastToday : LocalDate.parse(savedDate);
        monthMode = getSharedPreferences(DaymarkTheme.DISPLAY_PREFS, MODE_PRIVATE).getBoolean(MONTH_MODE, true);
        showUpcoming = state != null && state.getBoolean("show_upcoming");
        subjectFilter = state == null ? "" : state.getString("subject_filter", "");
        expandCatchUp = state != null && state.getBoolean("expand_catch_up");
        configureWindow();
        render(true);
        routeLaunch(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        routeLaunch(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(ReminderScheduler.ACTION_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(reminderUpdates, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(reminderUpdates, filter);
        }
    }

    @Override
    protected void onStop() {
        unregisterReceiver(reminderUpdates);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncToday();
        ReminderScheduler.reconcile(this);
        render(false);
        handler.postDelayed(clockTick, 60_000 - System.currentTimeMillis() % 60_000);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(clockTick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        dismissHomeDialog();
        if (reminderEditor != null) {
            reminderEditor.dismiss();
        }
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("selected_date", selectedDate.toString());
        state.putBoolean("show_upcoming", showUpcoming);
        state.putString("subject_filter", subjectFilter);
        state.putBoolean("expand_catch_up", expandCatchUp);
        super.onSaveInstanceState(state);
    }

    void saveReminder(Reminder reminder) {
        Reminder previous = reminder.id == 0 ? null : store.find(reminder.id);
        if (previous != null && !previous.sameTiming(reminder)) {
            ReminderScheduler.cancel(this, reminder.id);
        }
        Reminder saved = store.save(reminder);
        ReminderScheduler.schedule(this, saved);
        LocalDate destination = reminder.id != 0 && saved.occursOn(selectedDate)
                ? selectedDate : saved.date;
        boolean dateChanged = !selectedDate.equals(destination);
        selectedDate = destination;
        if (reminder.id == 0) {
            showUpcoming = false;
        }
        render(dateChanged);

        if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed()
                && !getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE).getBoolean(ASKED_NOTIFICATIONS, false)) {
            getWindow().getDecorView().post(this::enableNotifications);
        }
    }

    void deleteReminder(int id) {
        ReminderScheduler.cancel(this, id);
        store.delete(id);
        render(false);
        Toast.makeText(this, "Reminder deleted", Toast.LENGTH_SHORT).show();
    }

    private void syncToday() {
        LocalDate now = LocalDate.now();
        if (selectedDate.equals(lastToday)) {
            selectedDate = now;
        }
        lastToday = now;
    }

    private void routeLaunch(Intent intent) {
        if (intent != null && intent.getBooleanExtra("quick_add", false)) {
            intent.removeExtra("quick_add");
            if (reminderEditor != null) {
                reminderEditor.dismiss();
            }
            QuickCapture.show(this);
            return;
        }
        if (intent == null || !intent.hasExtra("reminder_id")) {
            return;
        }
        int id = intent.getIntExtra("reminder_id", 0);
        long alarmDay = intent.getLongExtra(ReminderScheduler.EXTRA_DAY, Long.MIN_VALUE);
        intent.removeExtra("reminder_id");
        intent.removeExtra(ReminderScheduler.EXTRA_DAY);
        Reminder reminder = store.find(id);
        if (reminder != null) {
            dismissHomeDialog();
            LocalDate today = LocalDate.now();
            LocalDate date = reminder.repeats() && reminder.occursOn(today) ? today : reminder.date;
            if (alarmDay >= reminder.date.minusDays(7).toEpochDay() && alarmDay <= today.toEpochDay()) {
                LocalDate occurrence = LocalDate.ofEpochDay(alarmDay);
                if (reminder.occursOn(occurrence)) {
                    date = occurrence;
                }
            }
            selectDate(date);
            openEditor(reminder);
        }
    }

    private void openEditor(Reminder reminder) {
        int id = reminder == null ? 0 : reminder.id;
        if (reminderEditor != null) {
            if (reminderEditor.reminderId() == id) {
                return;
            }
            reminderEditor.dismiss();
        }
        reminderEditor = ReminderEditor.show(this, reminder, selectedDate);
    }

    void onReminderEditorDismissed(ReminderEditor editor) {
        if (reminderEditor == editor) {
            reminderEditor = null;
        }
    }

    void onDuplicateReminder(Reminder existing) {
        if (reminderEditor != null && reminderEditor.reminderId() == existing.id) {
            reminderEditor.dismiss();
            reminderEditor = ReminderEditor.showDuplicate(this, existing, selectedDate);
        }
    }

    void showStudyProgress() {
        StudyProgressPanel.show(this, store.completions());
    }

    void showHomeDialog(Dialog dialog) {
        dismissHomeDialog();
        homeDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (homeDialog == dialog) {
                homeDialog = null;
            }
        });
        dialog.show();
    }

    private void dismissHomeDialog() {
        if (homeDialog != null) {
            homeDialog.dismiss();
            homeDialog = null;
        }
    }

    private void configureWindow() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!colors.dark) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void render(boolean resetScroll) {
        int previousScroll = scroll == null || resetScroll ? 0 : scroll.getScrollY();
        LocalDate today = LocalDate.now();
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        List<Reminder> all = store.all();
        List<AgendaEntry> upcoming = agendaEntries(all, now, zone, true);
        if (!subjectFilter.isEmpty() && upcoming.stream().noneMatch(entry ->
                subjectFilter.equalsIgnoreCase(entry.reminder.subject))) {
            subjectFilter = "";
        }
        List<AgendaEntry> visible = showUpcoming ? upcoming : agendaEntries(all, now, zone, false);
        if (showUpcoming && !subjectFilter.isEmpty()) {
            List<AgendaEntry> matching = new ArrayList<>();
            for (AgendaEntry entry : upcoming) {
                if (subjectFilter.equalsIgnoreCase(entry.reminder.subject)) {
                    matching.add(entry);
                }
            }
            visible = matching;
        }
        AgendaEntry next = null;
        if (showUpcoming || selectedDate.equals(today)) {
            for (AgendaEntry entry : visible) {
                if (entry.at.isAfter(now)) {
                    next = entry;
                    break;
                }
            }
        }
        previewTime = next == null ? null : next.at;
        if (showUpcoming || selectedDate.equals(today)) {
            for (Reminder reminder : all) {
                Instant start = reminder.isRegularDay(today) ? reminder.occurrenceFor(today, zone) : null;
                if (start != null && reminder.durationMinutes > 0 && !store.resolved(reminder.id, today)) {
                    Instant end = start.plusSeconds(reminder.durationMinutes * 60L);
                    if (end.isAfter(now) && (previewTime == null || end.isBefore(previewTime))) {
                        previewTime = end;
                    }
                }
            }
        }

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(colors.paper);
        frame.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        LinearLayout screen = column();
        int maxWidth = getResources().getConfiguration().screenWidthDp >= 650 ? dp(600) : -1;
        frame.addView(screen, new FrameLayout.LayoutParams(maxWidth, -1, Gravity.CENTER_HORIZONTAL));
        screen.addView(appBar(), new LinearLayout.LayoutParams(-1, -2));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout content = column();
        content.setPadding(dp(20), dp(9), dp(20), dp(18));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        content.addView(dateHeading(today));
        addBelow(content, CalendarPanel.create(this, selectedDate, today, monthMode, all,
                this::selectDate, this::setMonthMode), 16);

        if (!upcoming.isEmpty() && !notificationsAllowed()) {
            addBelow(content, permissionCard("Enable notifications", "Daymark needs permission to show your reminders.",
                    "Allow notifications", this::enableNotifications), 16);
        } else if (!upcoming.isEmpty() && !ReminderScheduler.exactAllowed(this)) {
            addBelow(content, permissionCard("Enable exact reminders", "Android may delay reminders until you allow exact timing.",
                    "Open reminder settings", this::enableExactReminders), 16);
        }

        addBelow(content, scheduleHeading(), 14);
        if (showUpcoming) {
            View filters = subjectFilters(upcoming);
            if (filters != null) {
                addBelow(content, filters, 5);
            }
        }
        if (showUpcoming || selectedDate.equals(today)) {
            addCatchUp(content, all, today, now, zone);
        }
        addAgenda(content, visible, next, today, now);

        LinearLayout actions = column();
        actions.setPadding(dp(20), dp(8), dp(20), dp(12));
        actions.addView(addButton(), new LinearLayout.LayoutParams(-1, -2));
        screen.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        setContentView(frame);
        frame.requestApplyInsets();
        if (previousScroll != 0) {
            ScrollView currentScroll = scroll;
            currentScroll.post(() -> currentScroll.scrollTo(0, previousScroll));
        }
    }

    private View appBar() {
        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(6), dp(20), dp(5));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(surface(colors.green, 12, 0));
        placeIcon(badge, "calendar", colors.lime, 20);
        bar.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));

        TextView wordmark = displayText("Daymark", 22, colors.ink);
        wordmark.setMaxLines(1);
        wordmark.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams wordmarkLayout = new LinearLayout.LayoutParams(0, -2, 1);
        wordmarkLayout.setMarginStart(dp(10));
        bar.addView(wordmark, wordmarkLayout);
        LinearLayout.LayoutParams studySize = new LinearLayout.LayoutParams(dp(48), dp(48));
        studySize.setMarginEnd(dp(6));
        bar.addView(appBarButton("study", "Study tools", () -> StudyTools.show(this)), studySize);
        FrameLayout appearance = appBarButton(colors.dark ? "sun" : "moon", "Appearance", this::showAppearance);
        LinearLayout.LayoutParams appearanceSize = new LinearLayout.LayoutParams(dp(48), dp(48));
        appearanceSize.setMarginEnd(dp(6));
        bar.addView(appearance, appearanceSize);
        bar.addView(appBarButton("bell", "Notification settings", this::openReminderSettings),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        return bar;
    }

    private FrameLayout appBarButton(String icon, String description, Runnable action) {
        FrameLayout button = new FrameLayout(this);
        button.setContentDescription(description);
        button.setTooltipText(description);
        placeIcon(button, icon, colors.accent, 19);
        clickable(button, colors.surface, 24, colors.line, action);
        return button;
    }

    private void showAppearance() {
        String current = DaymarkTheme.appearance(this);
        String[] modes = {DaymarkTheme.MODE_LIGHT, DaymarkTheme.MODE_DARK, DaymarkTheme.MODE_SYSTEM};
        String[] labels = {"Light", "Dark", "System default"};
        int selected = DaymarkTheme.MODE_LIGHT.equals(current) ? 0
                : DaymarkTheme.MODE_DARK.equals(current) ? 1 : 2;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Appearance")
                .setSingleChoiceItems(labels, selected, (window, choice) -> {
                    window.dismiss();
                    String mode = modes[choice];
                    if (!mode.equals(current)) {
                        DaymarkTheme.setAppearance(this, mode);
                        recreate();
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();
        showHomeDialog(dialog);
    }

    private View dateHeading(LocalDate today) {
        LinearLayout header = row(Gravity.CENTER_VERTICAL);
        LinearLayout heading = column();
        boolean isToday = selectedDate.equals(today);
        String title = isToday ? "Today" : selectedDate.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault());
        TextView titleView = displayText(title, 41, colors.ink);
        markHeading(titleView);
        heading.addView(titleView);

        String pattern = isToday ? "EEEE, d MMMM uuuu" : "d MMMM uuuu";
        String date = selectedDate.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()));
        addBelow(heading, text(date, 14, colors.muted, 500), 4);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        if (!isToday) {
            TextView todayButton = text("Today", 13, colors.accent, 700);
            todayButton.setGravity(Gravity.CENTER);
            todayButton.setMinHeight(dp(48));
            todayButton.setPadding(dp(15), 0, dp(15), 0);
            todayButton.setContentDescription("Jump to today");
            clickable(todayButton, colors.mint, 24, 0, () -> selectDate(today));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(dp(6));
            header.addView(todayButton, layout);
        }
        return header;
    }

    private List<AgendaEntry> agendaEntries(List<Reminder> reminders, Instant now, ZoneId zone, boolean future) {
        List<AgendaEntry> entries = new ArrayList<>();
        for (Reminder reminder : reminders) {
            LocalDate day = future ? reminder.nextDay(now, zone) : selectedDate;
            if (future) {
                while (day != null && store.resolved(reminder.id, day)) {
                    day = reminder.nextOccurrenceAfter(day);
                }
            }
            if (day != null && !store.isDismissed(reminder.id, day)) {
                Instant at = reminder.occurrenceFor(day, zone);
                if (at != null) {
                    entries.add(new AgendaEntry(reminder, at, day));
                }
            }
        }
        entries.sort(Comparator.comparing((AgendaEntry entry) -> entry.at)
                .thenComparingInt(entry -> entry.reminder.id));
        return entries;
    }

    private View subjectFilters(List<AgendaEntry> entries) {
        Set<String> subjects = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (AgendaEntry entry : entries) {
            if (!entry.reminder.subject.isEmpty()) {
                subjects.add(entry.reminder.subject);
            }
        }
        if (subjects.isEmpty()) {
            return null;
        }
        HorizontalScrollView filters = new HorizontalScrollView(this);
        filters.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = row(Gravity.CENTER_VERTICAL);
        filters.addView(chips, new HorizontalScrollView.LayoutParams(-2, -2));
        addSubjectChip(chips, "All subjects", "");
        for (String subject : subjects) {
            addSubjectChip(chips, subject, subject);
        }
        return filters;
    }

    private void addSubjectChip(LinearLayout chips, String title, String subject) {
        boolean chosen = subjectFilter.equalsIgnoreCase(subject);
        LinearLayout chip = row(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setMinimumHeight(dp(44));
        chip.setSelected(chosen);
        if (!subject.isEmpty()) {
            chip.addView(subjectDot(subject, false), new LinearLayout.LayoutParams(dp(8), dp(8)));
        }
        LinearLayout.LayoutParams labelSize = new LinearLayout.LayoutParams(-2, -2);
        if (!subject.isEmpty()) {
            labelSize.setMarginStart(dp(7));
        }
        chip.addView(text(title, 13, colors.accent, 700), labelSize);
        clickable(chip, chosen ? colors.mint : colors.surface, 20, chosen ? 0 : colors.line, () -> {
            subjectFilter = subject;
            render(false);
        });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.setMarginEnd(dp(7));
        chips.addView(chip, size);
    }

    private View subjectDot(String subject, boolean selected) {
        View dot = new View(this);
        dot.setBackground(surface(SubjectColors.color(subject, colors, selected), 5, 0));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }

    private View scheduleHeading() {
        LinearLayout heading = row(Gravity.CENTER_VERTICAL);
        TextView title = displayText(showUpcoming ? "Upcoming" : "Schedule", 25, colors.ink);
        markHeading(title);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        TextView scope = text(showUpcoming ? "Selected day" : "Upcoming", 13, colors.accent, 700);
        scope.setGravity(Gravity.CENTER);
        scope.setMinHeight(dp(46));
        scope.setPadding(dp(14), 0, dp(14), 0);
        clickable(scope, colors.mint, 23, 0, () -> {
            showUpcoming = !showUpcoming;
            render(false);
        });
        heading.addView(scope, new LinearLayout.LayoutParams(-2, -2));
        return heading;
    }

    private void addAgenda(LinearLayout content, List<AgendaEntry> entries, AgendaEntry next,
            LocalDate today, Instant now) {
        if (entries.isEmpty()) {
            addBelow(content, emptySchedule(today), 5);
            return;
        }
        LocalDate group = null;
        for (AgendaEntry entry : entries) {
            if (showUpcoming && !entry.day.equals(group)) {
                group = entry.day;
                TextView date = text(agendaDate(group, today), 13, colors.muted, 700);
                markHeading(date);
                addBelow(content, date, 10);
            }
            addBelow(content, reminderRow(entry, entry == next, entry.at.isBefore(now), today), 8);
        }
    }

    private void addCatchUp(LinearLayout content, List<Reminder> reminders, LocalDate today, Instant now, ZoneId zone) {
        List<ReminderStore.Occurrence> items = store.overdue(reminders, now, zone);
        if (items.isEmpty()) {
            return;
        }
        LinearLayout section = column();
        section.setPadding(dp(14), dp(12), dp(14), dp(14));
        section.setBackground(surface(colors.warning, 20, 0));
        TextView heading = text("Catch up", 16, colors.ink, 700);
        markHeading(heading);
        section.addView(heading);
        int visible = expandCatchUp ? items.size() : 1;
        for (int index = 0; index < visible; index++) {
            ReminderStore.Occurrence item = items.get(index);
            Reminder reminder = store.find(item.id);
            if (reminder != null) {
                addBelow(section, catchUpRow(reminder, item.day, today), 10);
            }
        }
        if (items.size() > 1) {
            addBelow(section, actionChip(expandCatchUp ? "Show less" : "See all " + items.size() + " overdue",
                    false, () -> {
                        expandCatchUp = !expandCatchUp;
                        render(false);
                    }), 7);
        }
        addBelow(content, section, 8);
    }

    private View catchUpRow(Reminder reminder, LocalDate day, LocalDate today) {
        LinearLayout item = column();
        item.setPadding(dp(11), dp(10), dp(11), dp(5));
        item.setBackground(surface(colors.surface, 14, colors.line));
        item.addView(text(reminder.title, 15, colors.ink, 700));
        addBelow(item, text(agendaDate(day, today) + " · " + formatTime(reminder.time), 13, colors.muted, 400), 4);

        LocalDateTime nextMinute = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
        String moveLabel = nextMinute.toLocalDate().equals(today) ? "Move to today" : "Move to tomorrow";
        LinearLayout actions = row(Gravity.CENTER_VERTICAL);
        actions.addView(actionChip(moveLabel, true, () -> {
            LocalDateTime next = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
            moveOccurrence(reminder, day, next.toLocalDate(), next.toLocalTime());
        }), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(actionChip("Reschedule", false, () -> chooseReschedule(reminder, day)),
                new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(actionChip("Done", false, () -> complete(reminder, day)),
                new LinearLayout.LayoutParams(-2, -2));
        addBelow(item, actions, 4);
        return item;
    }

    private void chooseReschedule(Reminder reminder, LocalDate day) {
        LocalDate today = LocalDate.now();
        DatePickerDialog dates = new DatePickerDialog(this, (view, year, month, date) -> {
            LocalDate newDate = LocalDate.of(year, month + 1, date);
            TimePickerDialog times = new TimePickerDialog(this, (clock, hour, minute) ->
                    moveOccurrence(reminder, day, newDate, LocalTime.of(hour, minute)),
                    reminder.time.getHour(), reminder.time.getMinute(), DateFormat.is24HourFormat(this));
            showHomeDialog(times);
        }, today.getYear(), today.getMonthValue() - 1, today.getDayOfMonth());
        dates.getDatePicker().setMinDate(today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        showHomeDialog(dates);
    }

    private void moveOccurrence(Reminder reminder, LocalDate day, LocalDate date, LocalTime time) {
        if (!date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().isAfter(Instant.now())) {
            Toast.makeText(this, "Choose a time in the future", Toast.LENGTH_SHORT).show();
            return;
        }
        Reminder moved = store.moveOccurrence(reminder.id, day, date, time);
        if (moved != null) {
            ReminderScheduler.dismissOccurrence(this, reminder.id, day);
            ReminderScheduler.schedule(this, moved);
            selectDate(date);
        }
    }

    private void complete(Reminder reminder, LocalDate day) {
        ReminderScheduler.complete(this, reminder.id, day);
        render(false);
    }

    private String agendaDate(LocalDate date, LocalDate today) {
        if (date.equals(today)) {
            return "Today";
        }
        if (date.equals(today.plusDays(1))) {
            return "Tomorrow";
        }
        String pattern = date.getYear() == today.getYear() ? "EEE, d MMM" : "EEE, d MMM uuuu";
        return date.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()));
    }

    private View emptySchedule(LocalDate today) {
        LinearLayout card = row(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(surface(colors.surface, 20, colors.line));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(surface(colors.mint, 14, 0));
        placeIcon(badge, "calendar", colors.accent, 22);
        card.addView(badge, new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout details = column();
        details.addView(text(showUpcoming ? "No upcoming reminders" : "Nothing scheduled", 15, colors.ink, 700));
        String message = !showUpcoming && selectedDate.isBefore(today) ? "This day had no reminders."
                : "Add a reminder to plan ahead.";
        addBelow(details, text(message, 13, colors.muted, 400), 3);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
        layout.setMarginStart(dp(12));
        card.addView(details, layout);
        return card;
    }

    private View reminderRow(AgendaEntry entry, boolean next, boolean passed, LocalDate today) {
        Reminder reminder = entry.reminder;
        boolean prep = reminder.isPrepDay(entry.day);
        boolean done = store.isDone(reminder.id, entry.day);
        LinearLayout wrapper = column();
        boolean actionable = !prep && !done;
        LinearLayout card = row(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(13), dp(13), dp(12), dp(13));
        card.setMinimumHeight(dp(72));
        LinearLayout time = column();
        time.setGravity(Gravity.CENTER);
        time.setPadding(dp(7), dp(7), dp(7), dp(7));
        time.setMinimumWidth(dp(67));
        time.setBackground(surface(next ? colors.nextTime : passed ? colors.past : colors.mint, 13, 0));
        TextView hour = text(formatTime(reminder.time), 13, next ? colors.onGreen : passed ? colors.muted : colors.accent, 700);
        hour.setGravity(Gravity.CENTER);
        time.addView(hour);
        if (!prep && reminder.durationMinutes > 0) {
            LocalDateTime end = entry.day.atTime(reminder.time).plusMinutes(reminder.durationMinutes);
            String endTime = formatTime(end.toLocalTime()) + (end.toLocalDate().equals(entry.day) ? "" : " +1d");
            TextView until = text(endTime, 11, next ? colors.lightOnGreen : colors.muted, 500);
            until.setGravity(Gravity.CENTER);
            addBelow(time, until, 3);
        }
        card.addView(time, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout details = column();
        if (next) {
            TextView status = text("NEXT UP", 10, colors.lime, 700);
            status.setLetterSpacing(0.11f);
            details.addView(status);
        }
        TextView title = text(reminder.title, 16, next ? colors.onGreen : colors.ink, 700);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        addBelow(details, title, next ? 3 : 0);
        if (!reminder.subject.isEmpty()) {
            LinearLayout subject = row(Gravity.CENTER_VERTICAL);
            subject.addView(subjectDot(reminder.subject, next), new LinearLayout.LayoutParams(dp(8), dp(8)));
            LinearLayout.LayoutParams subjectSize = new LinearLayout.LayoutParams(-2, -2);
            subjectSize.setMarginStart(dp(6));
            subject.addView(text(reminder.subject, 12, next ? colors.lightOnGreen : colors.accent, 700), subjectSize);
            addBelow(details, subject, 4);
        }
        if (!reminder.note.isEmpty()) {
            TextView note = text(reminder.note, 13, next ? colors.lightOnGreen : colors.muted, 400);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            addBelow(details, note, 3);
        }
        LocalDate due = reminder.deadlineFor(entry.day);
        if (due != null) {
            long days = ChronoUnit.DAYS.between(today, due);
            String deadline = days == 0 ? "Due today" : days == 1 ? "1 day left"
                    : days > 1 ? days + " days left" : "Deadline passed";
            addBelow(details, text(prep ? "Prep · " + deadline : deadline, 12,
                    next ? colors.lime : colors.accent, 700), 4);
        }
        if (!prep && reminder.repeats()) {
            addBelow(details, text(repeatLabel(reminder), 12, next ? colors.lime : colors.leaf, 600), 3);
        }
        if (done) {
            addBelow(details, text("Done", 12, colors.leaf, 700), 3);
        }
        LinearLayout.LayoutParams detailsLayout = new LinearLayout.LayoutParams(0, -2, 1);
        detailsLayout.setMarginStart(dp(12));
        detailsLayout.setMarginEnd(dp(6));
        card.addView(details, detailsLayout);
        card.addView(new Icon("right", next ? colors.lime : colors.leaf), new LinearLayout.LayoutParams(dp(19), dp(19)));
        clickable(card, next ? colors.green : colors.surface, 20, next ? 0 : colors.line, () -> openEditor(reminder));
        wrapper.addView(card);
        if (actionable && (!showUpcoming || reminder.durationMinutes > 0)) {
            LinearLayout actions = row(Gravity.END | Gravity.CENTER_VERTICAL);
            if (reminder.durationMinutes > 0) {
                actions.addView(actionChip("Start focus", false, () -> startFocus(reminder, entry.day)));
            }
            actions.addView(actionChip("Done", false, () -> complete(reminder, entry.day)));
            addBelow(wrapper, actions, 2);
        }
        return wrapper;
    }

    private String repeatLabel(Reminder reminder) {
        if (reminder.repeat == Reminder.Repeat.SPACED) {
            return "Spaced review";
        }
        if (reminder.repeat == Reminder.Repeat.DAILY) {
            return "Repeats daily";
        }
        List<String> names = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((reminder.weekdaysMask & (1 << (day.getValue() - 1))) != 0) {
                names.add(day.getDisplayName(TextStyle.SHORT, Locale.getDefault()));
            }
        }
        return (reminder.weekInterval == 2 ? "Every two weeks · " : "") + String.join(", ", names);
    }

    private void startFocus(Reminder reminder, LocalDate day) {
        try {
            StudyTools.focusAction(this, reminder, day).send();
        } catch (PendingIntent.CanceledException unavailable) {
            Toast.makeText(this, "Could not start the focus timer", Toast.LENGTH_SHORT).show();
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, StudyTools.NOTIFICATION_REQUEST);
        }
    }

    private TextView actionChip(String label, boolean filled, Runnable onTap) {
        TextView action = text(label, 13, colors.accent, 700);
        action.setMinHeight(dp(44));
        action.setPadding(dp(8), dp(5), dp(8), dp(5));
        action.setGravity(Gravity.CENTER);
        clickable(action, filled ? colors.mint : colors.surface, 13, 0, onTap);
        return action;
    }

    private View permissionCard(String title, String message, String action, Runnable onTap) {
        LinearLayout card = column();
        card.setPadding(dp(15), dp(14), dp(15), dp(7));
        card.setBackground(surface(colors.warning, 19, 0));
        card.addView(text(title, 16, colors.ink, 700));
        addBelow(card, text(message, 13, colors.ink, 400), 4);
        TextView button = text(action, 14, colors.accent, 700);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setMinHeight(dp(48));
        clickable(button, colors.warning, 12, 0, onTap);
        addBelow(card, button, 1);
        return card;
    }

    private View addButton() {
        LinearLayout button = row(Gravity.CENTER);
        button.setMinimumHeight(dp(55));
        button.setPadding(dp(14), dp(10), dp(14), dp(10));
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(surface(colors.lime, 14, 0));
        placeIcon(badge, "plus", colors.onLime, 17);
        button.addView(badge, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView label = text("New reminder", 15, colors.onGreen, 700);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.setMarginStart(dp(9));
        button.addView(label, size);
        button.setContentDescription(label.getText());
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        clickable(button, colors.green, 20, 0, () -> openEditor(null));
        return button;
    }

    private void selectDate(LocalDate date) {
        selectedDate = date;
        showUpcoming = false;
        render(true);
    }

    private void setMonthMode(boolean showMonth) {
        if (monthMode != showMonth) {
            monthMode = showMonth;
            getSharedPreferences(DaymarkTheme.DISPLAY_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(MONTH_MODE, monthMode).apply();
            render(false);
        }
    }

    private boolean notificationsAllowed() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(ReminderScheduler.CHANNEL_ID);
        return manager.areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    private void enableNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            boolean asked = getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE).getBoolean(ASKED_NOTIFICATIONS, false);
            if (!asked || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE).edit().putBoolean(ASKED_NOTIFICATIONS, true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
                return;
            }
        }
        openSettings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }

    private void enableExactReminders() {
        if (Build.VERSION.SDK_INT >= 31) {
            openSettings(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", getPackageName(), null)));
        }
    }

    private void openReminderSettings() {
        if (notificationsAllowed() && !ReminderScheduler.exactAllowed(this)) {
            enableExactReminders();
        } else {
            enableNotifications();
        }
    }

    private void openSettings(Intent settings) {
        try {
            startActivity(settings);
        } catch (ActivityNotFoundException unavailable) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NOTIFICATION_REQUEST) {
            render(false);
        } else if (requestCode == StudyTools.NOTIFICATION_REQUEST) {
            StudyTools.reconcile(this);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (StudyTransfer.onResult(this, requestCode, resultCode, data)) {
            render(false);
        }
    }

    private String formatTime(LocalTime time) {
        String format = DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm a";
        return time.format(DateTimeFormatter.ofPattern(format, Locale.getDefault()));
    }

    private TextView text(String value, int size, int color, int weight) {
        return label(value, size, color, DaymarkTheme.body(this, weight));
    }

    private TextView displayText(String value, int size, int color) {
        return label(value, size, color, DaymarkTheme.display(this));
    }

    private TextView label(String value, int size, int color, Typeface typeface) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(typeface);
        text.setIncludeFontPadding(false);
        text.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        return text;
    }

    private void markHeading(TextView view) {
        if (Build.VERSION.SDK_INT >= 28) {
            view.setAccessibilityHeading(true);
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row(int gravity) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(gravity);
        return layout;
    }

    private void addBelow(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, -2);
        layout.topMargin = dp(margin);
        parent.addView(view, layout);
    }

    private GradientDrawable surface(int color, int radius, int stroke) {
        return DaymarkTheme.surface(this, color, radius, stroke);
    }

    private void clickable(View view, int background, int radius, int stroke, Runnable action) {
        DaymarkTheme.clickable(view, background, radius, stroke, action);
    }

    private void placeIcon(FrameLayout holder, String name, int color, int size) {
        holder.addView(new Icon(name, color), new FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER));
    }

    private int dp(int value) {
        return DaymarkTheme.dp(this, value);
    }

    private static final class AgendaEntry {
        final Reminder reminder;
        final Instant at;
        final LocalDate day;

        AgendaEntry(Reminder reminder, Instant at, LocalDate day) {
            this.reminder = reminder;
            this.at = at;
            this.day = day;
        }
    }

    private final class Icon extends View {
        private final String name;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Icon(String name, int color) {
            super(MainActivity.this);
            this.name = name;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.75f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.scale(getWidth() / 24f, getHeight() / 24f);
            switch (name) {
                case "calendar":
                    canvas.drawRoundRect(3, 5, 21, 21, 3, 3, paint);
                    canvas.drawLine(7, 3, 7, 7, paint);
                    canvas.drawLine(17, 3, 17, 7, paint);
                    lines(canvas, 8, 13, 11, 16, 16, 11);
                    break;
                case "bell":
                    path.reset();
                    path.moveTo(5, 17);
                    path.lineTo(6.5f, 14.5f);
                    path.lineTo(6.5f, 9.5f);
                    path.cubicTo(6.5f, 2, 17.5f, 2, 17.5f, 9.5f);
                    path.lineTo(17.5f, 14.5f);
                    path.lineTo(19, 17);
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawLine(10.5f, 20, 13.5f, 20, paint);
                    break;
                case "study":
                    lines(canvas, 4, 5, 4, 17, 12, 20);
                    lines(canvas, 12, 20, 20, 17, 20, 5);
                    lines(canvas, 4, 5, 12, 8, 20, 5);
                    canvas.drawLine(12, 8, 12, 20, paint);
                    break;
                case "moon":
                    path.reset();
                    path.moveTo(20.7f, 15.5f);
                    path.cubicTo(17.8f, 21.3f, 9.6f, 22.0f, 5.5f, 16.6f);
                    path.cubicTo(1.7f, 11.5f, 4.8f, 4.6f, 10.9f, 3.3f);
                    path.cubicTo(9.4f, 7.2f, 10.5f, 11.4f, 14f, 13.8f);
                    path.cubicTo(16.1f, 15.3f, 18.4f, 15.8f, 20.7f, 15.5f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case "sun":
                    canvas.drawCircle(12, 12, 4, paint);
                    canvas.drawLine(12, 2, 12, 5, paint);
                    canvas.drawLine(12, 19, 12, 22, paint);
                    canvas.drawLine(2, 12, 5, 12, paint);
                    canvas.drawLine(19, 12, 22, 12, paint);
                    canvas.drawLine(5, 5, 7, 7, paint);
                    canvas.drawLine(17, 17, 19, 19, paint);
                    canvas.drawLine(5, 19, 7, 17, paint);
                    canvas.drawLine(17, 7, 19, 5, paint);
                    break;
                case "plus":
                    canvas.drawLine(5, 12, 19, 12, paint);
                    canvas.drawLine(12, 5, 12, 19, paint);
                    break;
                case "right":
                    lines(canvas, 9, 6, 15, 12, 9, 18);
                    break;
                default:
                    break;
            }
            canvas.restore();
        }

        private void lines(Canvas canvas, float x1, float y1, float x2, float y2, float x3, float y3) {
            path.reset();
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            path.lineTo(x3, y3);
            canvas.drawPath(path, paint);
        }
    }
}
