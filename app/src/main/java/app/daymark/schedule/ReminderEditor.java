package app.daymark.schedule;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

final class ReminderEditor {
    private static final String[] REPEAT_LABELS = {"Once", "Daily", "Selected weekdays", "Spaced review"};
    private static final String[] ALERT_LABELS = {"Normal", "Gentle", "Urgent"};

    private final MainActivity activity;
    private final Reminder existing;
    private final Reminder initial;
    private final Dialog dialog;
    private final DaymarkTheme.Palette palette;
    private final DateTimeFormatter dateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
    private final DateTimeFormatter timeFormatter;
    private final List<ChecklistRow> checklistRows = new ArrayList<>();

    private Dialog auxiliaryDialog;
    private LocalDate date;
    private LocalTime time;
    private Reminder.Repeat repeat = Reminder.Repeat.ONCE;
    private int weekdaysMask;
    private LocalDate endDate;
    private Reminder.Alert alert = Reminder.Alert.NORMAL;
    private EditText nameField;
    private EditText noteField;
    private EditText subjectField;
    private EditText durationField;
    private LinearLayout studyOptions;
    private Button studyToggle;
    private LinearLayout checklistList;
    private TextView dateLabel;
    private Button dateButton;
    private Button timeButton;
    private Button repeatButton;
    private LinearLayout weekdayOptions;
    private CheckBox alternateWeeks;
    private TextView spacedSummary;
    private LinearLayout endDateOptions;
    private Button endDateButton;
    private Button clearEndDate;
    private CheckBox deadline;
    private CheckBox prepReminders;
    private Button alertButton;
    private TextView timeError;

    private ReminderEditor(MainActivity activity, Reminder initial, LocalDate defaultDate, boolean duplicate) {
        this.activity = activity;
        this.initial = initial;
        existing = duplicate ? null : initial;
        dialog = new Dialog(activity);
        palette = DaymarkTheme.palette(activity);
        timeFormatter = DateTimeFormatter.ofPattern(
                DateFormat.is24HourFormat(activity) ? "HH:mm" : "h:mm a", Locale.getDefault());
        if (initial == null) {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime nextHour = now.truncatedTo(ChronoUnit.HOURS).plusHours(1)
                    .atZone(ZoneId.systemDefault()).toLocalDateTime();
            if (defaultDate == null || !defaultDate.isAfter(now.toLocalDate())) {
                date = nextHour.toLocalDate();
                time = nextHour.toLocalTime();
            } else {
                date = defaultDate;
                time = LocalTime.of(9, 0);
            }
        } else {
            date = initial.date;
            time = initial.time;
            repeat = initial.repeat;
            weekdaysMask = initial.weekdaysMask;
            endDate = initial.endDate;
            alert = initial.alert;
            if (duplicate) {
                LocalDate sourceDate = date;
                date = futureCopyDate(defaultDate);
                if (endDate != null && repeat != Reminder.Repeat.ONCE) {
                    endDate = endDate.plusDays(ChronoUnit.DAYS.between(sourceDate, date));
                }
            }
        }
    }

    static ReminderEditor show(MainActivity activity, Reminder existing, LocalDate defaultDate) {
        ReminderEditor editor = new ReminderEditor(activity, existing, defaultDate, false);
        editor.open();
        return editor;
    }

    static ReminderEditor showDuplicate(MainActivity activity, Reminder source, LocalDate defaultDate) {
        ReminderEditor editor = new ReminderEditor(activity, source, defaultDate, true);
        editor.open();
        return editor;
    }

    private LocalDate futureCopyDate(LocalDate defaultDate) {
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate start = date.isBefore(today) ? today : date;
        if (defaultDate != null && defaultDate.isAfter(start)) {
            start = defaultDate;
        }
        if (repeat == Reminder.Repeat.WEEKDAYS) {
            start = start.with(TemporalAdjusters.nextOrSame(date.getDayOfWeek()));
        }
        LocalDateTime atTime = start.atTime(time);
        if (!atTime.atZone(zone).toInstant().isAfter(now) || zone.getRules().getValidOffsets(atTime).isEmpty()) {
            start = start.plusDays(repeat == Reminder.Repeat.WEEKDAYS ? 7 : 1);
        }
        return start;
    }

    int reminderId() {
        return existing == null ? 0 : existing.id;
    }

    void dismiss() {
        dismissAuxiliaryDialog();
        dialog.dismiss();
    }

    private void open() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout page = column();
        page.setBackgroundColor(palette.paper);
        page.setFocusableInTouchMode(true);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        page.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        LinearLayout form = column();
        form.setPadding(dp(24), dp(12), dp(24), dp(24));
        scroll.addView(form, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        append(form, header(), 0);
        addFields(form);
        addSecondaryActions(form);
        if (activity.getResources().getConfiguration().screenHeightDp < 440) {
            append(form, saveButton(), 20);
        } else {
            LinearLayout footer = column();
            footer.setBackgroundColor(palette.paper);
            footer.setPadding(dp(24), dp(10), dp(24), dp(14));
            append(footer, saveButton(), 0);
            append(page, footer, 0);
        }
        page.requestFocus();

        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(palette.paper));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        if (Build.VERSION.SDK_INT >= 35) {
            window.setDecorFitsSystemWindows(false);
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets margins = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(margins.left, margins.top, margins.right, margins.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            window.setStatusBarColor(palette.paper);
            window.setNavigationBarColor(palette.paper);
            int lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility() & ~lightBars;
            decor.setSystemUiVisibility(palette.dark ? flags : flags | lightBars);
        }
        dialog.setContentView(page);
        dialog.setOnDismissListener(ignored -> {
            dismissAuxiliaryDialog();
            activity.onReminderEditorDismissed(this);
        });
        dialog.show();
        window.setLayout(MATCH_PARENT, MATCH_PARENT);
        if (Build.VERSION.SDK_INT >= 35) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(palette.dark ? 0 : lightBars, lightBars);
            }
        }
        page.requestApplyInsets();
    }

    private LinearLayout header() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(11), 0, dp(9));

        String heading = existing != null ? "Edit reminder" : initial != null ? "Duplicate reminder" : "New reminder";
        TextView title = new TextView(activity);
        title.setText(heading);
        title.setTextColor(palette.ink);
        title.setTextSize(33);
        title.setTypeface(DaymarkTheme.display(activity));
        if (Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        titleLayout.setMarginEnd(dp(8));
        row.addView(title, titleLayout);

        Button cancel = action("Cancel", palette.accent);
        DaymarkTheme.clickable(cancel, palette.surface, 24, palette.line, this::dismiss);
        row.addView(cancel, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        return row;
    }

    private void addFields(LinearLayout form) {
        nameField = field("e.g. Study", 100, true);
        noteField = field("Add details", 300, false);
        nameField.setNextFocusForwardId(noteField.getId());
        if (initial != null) {
            nameField.setText(initial.title);
            noteField.setText(initial.note);
        }

        TextView nameLabel = label("Activity");
        nameLabel.setLabelFor(nameField.getId());
        append(form, nameLabel, 17);
        append(form, nameField, 8);

        TextView noteLabel = label("Note (optional)");
        noteLabel.setLabelFor(noteField.getId());
        append(form, noteLabel, 16);
        append(form, noteField, 8);
        addChecklist(form);
        addTiming(form);
        addRepeatOptions(form);
        addStudyOptions(form);
        refreshTiming();
    }

    private void addChecklist(LinearLayout form) {
        checklistList = column();
        append(form, checklistList, 0);
        if (initial != null) {
            for (Reminder.ChecklistItem item : initial.checklist) {
                addChecklistItem(item.text, item.checked);
            }
        }

        Button addItem = action("Add checklist item", palette.accent);
        addItem.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        DaymarkTheme.clickable(addItem, Color.TRANSPARENT, 18, 0, () -> {
            EditText item = addChecklistItem("", false);
            focusInput(item);
        });
        append(form, addItem, 5);
    }

    private EditText addChecklistItem(String value, boolean checked) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox complete = checkBox("", checked);
        complete.setContentDescription("Mark checklist item complete");
        row.addView(complete, new LinearLayout.LayoutParams(dp(48), WRAP_CONTENT));

        EditText item = field("Checklist item", 100, true);
        item.setText(value);
        row.addView(item, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));

        ChecklistRow entry = new ChecklistRow(complete, item);
        Button remove = action("Remove", palette.danger);
        remove.setContentDescription("Remove checklist item");
        remove.setPadding(dp(8), dp(8), dp(8), dp(8));
        DaymarkTheme.clickable(remove, Color.TRANSPARENT, 18, 0, () -> {
            checklistRows.remove(entry);
            checklistList.removeView(row);
        });
        row.addView(remove, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

        checklistRows.add(entry);
        append(checklistList, row, 8);
        return item;
    }

    private void addTiming(LinearLayout form) {
        LinearLayout timing = new LinearLayout(activity);
        timing.setBaselineAligned(false);
        dateLabel = label("Date");
        dateButton = picker(this::pickDate);
        LinearLayout dateColumn = pickerColumn(dateLabel, dateButton);
        LinearLayout.LayoutParams dateLayout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 11);
        dateLayout.setMarginEnd(dp(10));
        timing.addView(dateColumn, dateLayout);

        timeButton = picker(this::pickTime);
        timing.addView(pickerColumn(label("Time"), timeButton), new LinearLayout.LayoutParams(0, WRAP_CONTENT, 9));
        append(form, timing, 17);

        timeError = text("", 14, palette.danger, 500);
        timeError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        timeError.setVisibility(View.GONE);
        append(form, timeError, 7);
    }

    private void addRepeatOptions(LinearLayout form) {
        repeatButton = picker(() -> showChoices("Repeat", REPEAT_LABELS, repeat.ordinal(), choice -> {
            repeat = Reminder.Repeat.values()[choice];
            refreshTiming();
        }));
        append(form, pickerColumn(label("Repeat"), repeatButton), 17);

        weekdayOptions = column();
        append(weekdayOptions, label("Repeat on"), 0);
        LinearLayout earlyWeek = new LinearLayout(activity);
        LinearLayout lateWeek = new LinearLayout(activity);
        for (DayOfWeek day : DayOfWeek.values()) {
            int dayMask = 1 << (day.getValue() - 1);
            CheckBox chip = weekdayChoice(day, (weekdaysMask & dayMask) != 0);
            chip.setOnCheckedChangeListener((view, checked) -> {
                weekdaysMask = checked ? weekdaysMask | dayMask : weekdaysMask & ~dayMask;
                refreshTiming();
            });
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
            layout.setMarginEnd(dp(day.getValue() == 4 || day == DayOfWeek.SUNDAY ? 0 : 5));
            (day.getValue() <= 4 ? earlyWeek : lateWeek).addView(chip, layout);
        }
        append(weekdayOptions, earlyWeek, 7);
        append(weekdayOptions, lateWeek, 5);
        alternateWeeks = checkBox("Every two weeks", initial != null && initial.weekInterval == 2);
        alternateWeeks.setOnCheckedChangeListener((view, checked) -> refreshTiming());
        append(weekdayOptions, alternateWeeks, 6);
        append(form, weekdayOptions, 10);

        spacedSummary = text("Review on the start date, then after 1, 3, 7, 14 and 30 days.",
                14, palette.muted, 500);
        spacedSummary.setPadding(dp(12), dp(10), dp(12), dp(10));
        spacedSummary.setBackground(DaymarkTheme.surface(activity, palette.surface, 16, palette.line));
        append(form, spacedSummary, 8);

        endDateOptions = column();
        endDateButton = picker(this::pickEndDate);
        TextView endLabel = label("End date (inclusive)");
        endLabel.setLabelFor(endDateButton.getId());
        append(endDateOptions, endLabel, 0);
        LinearLayout endRow = new LinearLayout(activity);
        endRow.setGravity(Gravity.CENTER_VERTICAL);
        endRow.addView(endDateButton, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        clearEndDate = action("Clear", palette.accent);
        clearEndDate.setContentDescription("Clear end date");
        DaymarkTheme.clickable(clearEndDate, Color.TRANSPARENT, 18, 0, () -> {
            endDate = null;
            refreshTiming();
        });
        endRow.addView(clearEndDate, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        append(endDateOptions, endRow, 8);
        append(form, endDateOptions, 10);
    }

    private void addStudyOptions(LinearLayout form) {
        studyOptions = column();
        studyOptions.setPadding(dp(14), dp(12), dp(14), dp(12));
        studyOptions.setBackground(DaymarkTheme.surface(activity, palette.surface, 18, palette.line));
        boolean hasValues = initial != null && (!initial.subject.isEmpty() || initial.durationMinutes != 0
                || initial.deadline || initial.alert != Reminder.Alert.NORMAL);

        studyToggle = action("Study options", palette.accent);
        studyToggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        DaymarkTheme.clickable(studyToggle, palette.surface, 18, palette.line,
                () -> showStudyOptions(studyOptions.getVisibility() != View.VISIBLE));
        showStudyOptions(hasValues);
        append(form, studyToggle, 17);
        append(form, studyOptions, 8);

        subjectField = field("e.g. Chemistry", 40, true);
        durationField = field("No time block", 10, true);
        durationField.setInputType(InputType.TYPE_CLASS_NUMBER);
        durationField.setTypeface(DaymarkTheme.body(activity, 400));
        durationField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        subjectField.setNextFocusForwardId(durationField.getId());
        if (initial != null) {
            subjectField.setText(initial.subject);
            if (initial.durationMinutes > 0) {
                durationField.setText(Integer.toString(initial.durationMinutes));
            }
        }
        append(studyOptions, pickerColumn(label("Subject"), subjectField), 0);
        append(studyOptions, pickerColumn(label("Time block (minutes)"), durationField), 10);

        deadline = checkBox("Deadline / exam", initial != null && initial.deadline);
        prepReminders = checkBox("Remind me 7, 3 and 1 days before", initial != null && initial.prepReminders);
        deadline.setOnCheckedChangeListener((view, checked) -> refreshTiming());
        append(studyOptions, deadline, 9);
        append(studyOptions, prepReminders, 0);

        alertButton = picker(() -> showChoices("Alert profile", ALERT_LABELS, alert.ordinal(), choice -> {
            alert = Reminder.Alert.values()[choice];
            alertButton.setText(ALERT_LABELS[choice]);
        }));
        alertButton.setText(ALERT_LABELS[alert.ordinal()]);
        append(studyOptions, pickerColumn(label("Alert profile"), alertButton), 9);
    }

    private void showStudyOptions(boolean open) {
        studyToggle.setText(open ? "Hide study options" : "Study options");
        studyOptions.setVisibility(open ? View.VISIBLE : View.GONE);
    }

    private Button saveButton() {
        Button save = action("Save reminder", palette.onGreen);
        save.setTextSize(16);
        save.setTypeface(DaymarkTheme.body(activity, 700));
        save.setMinHeight(dp(56));
        DaymarkTheme.clickable(save, palette.green, 23, 0, this::save);
        return save;
    }

    private void addSecondaryActions(LinearLayout form) {
        if (existing == null) {
            return;
        }

        LinearLayout row = new LinearLayout(activity);
        row.setBaselineAligned(false);
        Button duplicate = action("Duplicate reminder", palette.accent);
        DaymarkTheme.clickable(duplicate, palette.surface, 18, palette.line,
                () -> activity.onDuplicateReminder(existing));
        LinearLayout.LayoutParams duplicateLayout = new LinearLayout.LayoutParams(0, MATCH_PARENT, 1);
        duplicateLayout.setMarginEnd(dp(8));
        row.addView(duplicate, duplicateLayout);

        Button delete = action("Delete reminder", palette.danger);
        DaymarkTheme.clickable(delete, Color.TRANSPARENT, 18, 0, this::confirmDelete);
        row.addView(delete, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        append(form, row, 23);
    }

    private void pickDate() {
        DatePickerDialog picker = new DatePickerDialog(activity, (view, year, month, day) -> {
            date = LocalDate.of(year, month + 1, day);
            refreshTiming();
        }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        showAuxiliaryDialog(picker);
    }

    private void pickEndDate() {
        LocalDate today = LocalDate.now();
        LocalDate selected = endDate == null ? (date.isAfter(today) ? date : today) : endDate;
        if (selected.isBefore(date)) {
            selected = date;
        }
        DatePickerDialog picker = new DatePickerDialog(activity, (view, year, month, day) -> {
            endDate = LocalDate.of(year, month + 1, day);
            refreshTiming();
        }, selected.getYear(), selected.getMonthValue() - 1, selected.getDayOfMonth());
        picker.getDatePicker().setMinDate(date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        showAuxiliaryDialog(picker);
    }

    private void pickTime() {
        TimePickerDialog picker = new TimePickerDialog(activity, (view, hours, minutes) -> {
            time = LocalTime.of(hours, minutes);
            refreshTiming();
        }, time.getHour(), time.getMinute(), DateFormat.is24HourFormat(activity));
        showAuxiliaryDialog(picker);
    }

    private void refreshTiming() {
        if (repeat == Reminder.Repeat.ONCE) {
            dateLabel.setText(deadline.isChecked() ? "Due date" : "Date");
        } else {
            dateLabel.setText(deadline.isChecked() ? "First due date" : "Starts on");
        }
        dateButton.setText(dateFormatter.format(date));
        timeButton.setText(timeFormatter.format(time));
        repeatButton.setText(REPEAT_LABELS[repeat.ordinal()]);
        weekdayOptions.setVisibility(repeat == Reminder.Repeat.WEEKDAYS ? View.VISIBLE : View.GONE);
        spacedSummary.setVisibility(repeat == Reminder.Repeat.SPACED ? View.VISIBLE : View.GONE);
        endDateOptions.setVisibility(repeat == Reminder.Repeat.ONCE ? View.GONE : View.VISIBLE);
        endDateButton.setText(endDate == null ? "No end date" : dateFormatter.format(endDate));
        clearEndDate.setVisibility(endDate == null ? View.GONE : View.VISIBLE);
        prepReminders.setVisibility(deadline.isChecked() ? View.VISIBLE : View.GONE);
        timeError.setVisibility(View.GONE);
    }

    private void save() {
        String title = nameField.getText().toString().trim();
        if (title.isEmpty()) {
            nameField.setError("Enter an activity name.");
            focusInput(nameField);
            return;
        }

        boolean weekly = repeat == Reminder.Repeat.WEEKDAYS;
        if (weekly && weekdaysMask == 0) {
            showTimeError("Choose at least one weekday.");
            return;
        }
        LocalDate finalEnd = repeat == Reminder.Repeat.ONCE ? null : endDate;
        if (finalEnd != null && finalEnd.isBefore(date)) {
            showTimeError("The end date must be on or after the start date.");
            return;
        }

        String durationText = durationField.getText().toString().trim();
        int duration;
        try {
            duration = durationText.isEmpty() ? 0 : Integer.parseInt(durationText);
            if (duration < 0 || duration > 1440) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException invalidDuration) {
            showStudyOptions(true);
            durationField.setError("Enter a whole number from 0 to 1,440 minutes.");
            focusInput(durationField);
            return;
        }

        String note = noteField.getText().toString().trim();
        String subject = subjectField.getText().toString().trim();
        boolean hasDeadline = deadline.isChecked();
        Reminder reminder = new Reminder(reminderId(), title, note, date, time, repeat,
                weekly ? weekdaysMask : 0, weekly && alternateWeeks.isChecked() ? 2 : 1,
                finalEnd, subject, duration, hasDeadline, hasDeadline && prepReminders.isChecked(),
                alert, readChecklist());
        boolean scheduleChanged = existing == null || !reminder.sameTiming(existing);
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        if (scheduleChanged && repeat == Reminder.Repeat.ONCE) {
            LocalDateTime dateTime = date.atTime(time);
            if (zone.getRules().getValidOffsets(dateTime).isEmpty()) {
                showTimeError("That local time is skipped on this date. Choose a different time.");
                return;
            }
            if (!dateTime.atZone(zone).toInstant().isAfter(now)) {
                showTimeError("Choose a date and time in the future.");
                return;
            }
        } else if (scheduleChanged && reminder.nextAt(now, zone) == null) {
            showTimeError("Choose dates that allow an upcoming reminder.");
            return;
        }

        dismiss();
        activity.saveReminder(reminder);
    }

    private List<Reminder.ChecklistItem> readChecklist() {
        List<Reminder.ChecklistItem> items = new ArrayList<>();
        for (ChecklistRow row : checklistRows) {
            String value = row.value.getText().toString().trim();
            if (!value.isEmpty()) {
                items.add(new Reminder.ChecklistItem(value, row.complete.isChecked()));
            }
        }
        return items;
    }

    private void focusInput(EditText input) {
        input.requestFocus();
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        if (keyboard != null) {
            keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void showTimeError(String message) {
        timeError.setVisibility(View.VISIBLE);
        timeError.setText(message);
        timeError.post(() -> timeError.requestRectangleOnScreen(
                new Rect(0, 0, timeError.getWidth(), timeError.getHeight())));
    }

    private void confirmDelete() {
        AlertDialog confirmation = new AlertDialog.Builder(activity)
                .setTitle("Delete reminder?")
                .setMessage(existing.title)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (view, choice) -> {
                    dismiss();
                    activity.deleteReminder(existing.id);
                })
                .create();
        showAuxiliaryDialog(confirmation);
    }

    private void showChoices(String title, String[] labels, int selected, IntConsumer choose) {
        AlertDialog choices = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setSingleChoiceItems(labels, selected, (child, index) -> {
                    child.dismiss();
                    choose.accept(index);
                })
                .setNegativeButton("Cancel", null)
                .create();
        showAuxiliaryDialog(choices);
    }

    private void showAuxiliaryDialog(Dialog child) {
        if (auxiliaryDialog != null && auxiliaryDialog.isShowing()) {
            return;
        }
        auxiliaryDialog = child;
        child.setOnDismissListener(ignored -> {
            if (auxiliaryDialog == child) {
                auxiliaryDialog = null;
            }
        });
        child.show();
    }

    private void dismissAuxiliaryDialog() {
        if (auxiliaryDialog != null) {
            Dialog child = auxiliaryDialog;
            auxiliaryDialog = null;
            child.dismiss();
        }
    }

    private LinearLayout pickerColumn(TextView label, View input) {
        LinearLayout column = column();
        label.setLabelFor(input.getId());
        append(column, label, 0);
        append(column, input, 8);
        return column;
    }

    private Button picker(Runnable onTap) {
        Button button = action("", palette.accent);
        button.setId(View.generateViewId());
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(54));
        button.setPadding(dp(14), dp(10), dp(14), dp(10));
        DaymarkTheme.clickable(button, palette.mint, 17, 0, onTap);
        return button;
    }

    private CheckBox checkBox(String value, boolean checked) {
        CheckBox button = new CheckBox(activity);
        button.setText(value);
        button.setTextColor(palette.ink);
        button.setTextSize(15);
        button.setTypeface(DaymarkTheme.body(activity, 500));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(48));
        button.setButtonTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
                new int[]{palette.accent, palette.muted}));
        button.setChecked(checked);
        return button;
    }

    private CheckBox weekdayChoice(DayOfWeek day, boolean checked) {
        Locale locale = Locale.getDefault();
        CheckBox button = checkBox(day.getDisplayName(TextStyle.SHORT, locale), checked);
        button.setContentDescription(day.getDisplayName(TextStyle.FULL, locale));
        button.setGravity(Gravity.CENTER);
        button.setButtonDrawable((Drawable) null);
        button.setPadding(dp(5), dp(5), dp(5), dp(5));
        button.setTextColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
                new int[]{palette.onLime, palette.muted}));
        StateListDrawable segments = new StateListDrawable();
        segments.addState(new int[]{android.R.attr.state_checked}, DaymarkTheme.surface(activity, palette.lime, 20, 0));
        segments.addState(new int[]{android.R.attr.state_pressed}, DaymarkTheme.surface(activity, palette.mint, 20, 0));
        segments.addState(new int[0], DaymarkTheme.surface(activity, palette.surface, 20, palette.line));
        button.setBackground(segments);
        return button;
    }

    private EditText field(String hint, int limit, boolean singleLine) {
        EditText input = new EditText(activity);
        input.setId(View.generateViewId());
        input.setTextColor(palette.ink);
        input.setHintTextColor(palette.muted);
        input.setHint(hint);
        input.setTextSize(16);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setPadding(dp(15), dp(11), dp(15), dp(11));
        input.setSingleLine(singleLine);
        input.setMinHeight(dp(singleLine ? 54 : 75));
        int inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        if (singleLine) {
            input.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        } else {
            inputType |= InputType.TYPE_TEXT_FLAG_MULTI_LINE;
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMaxLines(5);
        }
        input.setInputType(inputType);
        input.setTypeface(DaymarkTheme.body(activity, 400));
        StateListDrawable outline = new StateListDrawable();
        outline.addState(new int[]{android.R.attr.state_focused},
                DaymarkTheme.surface(activity, palette.surface, 17, palette.accent));
        outline.addState(new int[0], DaymarkTheme.surface(activity, palette.surface, 17, palette.line));
        input.setBackground(outline);
        return input;
    }

    private Button action(String value, int color) {
        Button button = new Button(activity);
        button.setText(value);
        button.setTextColor(color);
        button.setTextSize(15);
        button.setTypeface(DaymarkTheme.body(activity, 600));
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        return button;
    }

    private TextView label(String value) {
        return text(value, 14, palette.ink, 600);
    }

    private TextView text(String value, int size, int color, int weight) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setTypeface(DaymarkTheme.body(activity, weight));
        return text;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void append(LinearLayout parent, View child, int marginTop) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        layout.topMargin = dp(marginTop);
        parent.addView(child, layout);
    }

    private int dp(int value) {
        return DaymarkTheme.dp(activity, value);
    }

    private static final class ChecklistRow {
        final CheckBox complete;
        final EditText value;

        ChecklistRow(CheckBox complete, EditText value) {
            this.complete = complete;
            this.value = value;
        }
    }
}
