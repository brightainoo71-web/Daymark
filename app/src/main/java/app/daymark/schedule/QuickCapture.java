package app.daymark.schedule;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

final class QuickCapture extends Dialog {
    private final MainActivity activity;
    private final DaymarkTheme.Palette colors;
    private final DateTimeFormatter timeFormat;
    private final EditText name;
    private final Button dateButton;
    private final Button timeButton;
    private final TextView timingError;
    private LocalDate date;
    private LocalTime time;
    private Dialog picker;

    private QuickCapture(MainActivity activity) {
        super(activity);
        this.activity = activity;
        colors = DaymarkTheme.palette(activity);
        timeFormat = DateTimeFormatter.ofPattern(
                DateFormat.is24HourFormat(activity) ? "HH:mm" : "h:mm a", Locale.getDefault());
        LocalDateTime nextHour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS).plusHours(1)
                .atZone(ZoneId.systemDefault()).toLocalDateTime();
        date = nextHour.toLocalDate();
        time = nextHour.toLocalTime();

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout form = column();
        form.setPadding(dp(20), dp(17), dp(20), dp(13));
        form.setBackground(DaymarkTheme.surface(activity, colors.paper, 25, colors.line));
        TextView title = text("Quick add", 26, colors.ink);
        title.setTypeface(DaymarkTheme.display(activity));
        append(form, title, 0);

        name = new EditText(activity);
        name.setId(View.generateViewId());
        name.setHint("e.g. Study");
        name.setHintTextColor(colors.muted);
        name.setTextColor(colors.ink);
        name.setTypeface(DaymarkTheme.body(activity, 400));
        name.setTextSize(16);
        name.setSingleLine(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        name.setImeOptions(EditorInfo.IME_ACTION_DONE);
        name.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) {
                save();
                return true;
            }
            return false;
        });
        name.setMinHeight(dp(49));
        name.setPadding(dp(12), dp(9), dp(12), dp(9));
        name.setBackground(DaymarkTheme.surface(activity, colors.surface, 16, colors.line));
        append(form, section("Activity", name), 11);

        dateButton = button("", colors.accent, colors.mint, this::pickDate);
        timeButton = button("", colors.accent, colors.mint, this::pickTime);
        LinearLayout when = new LinearLayout(activity);
        when.setBaselineAligned(false);
        LinearLayout.LayoutParams dateLayout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        dateLayout.setMarginEnd(dp(8));
        when.addView(section("Date", dateButton), dateLayout);
        when.addView(section("Time", timeButton), new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        append(form, when, 11);
        timingError = text("", 13, colors.danger);
        timingError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        append(form, timingError, 8);
        refreshTiming();

        LinearLayout actions = new LinearLayout(activity);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button cancel = button("Cancel", colors.accent, Color.TRANSPARENT, this::dismiss);
        LinearLayout.LayoutParams cancelLayout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        cancelLayout.setMarginEnd(dp(8));
        actions.addView(cancel, cancelLayout);
        actions.addView(button("Save reminder", colors.onGreen, colors.green, this::save),
                new LinearLayout.LayoutParams(0, WRAP_CONTENT, 2));
        append(form, actions, 12);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(form, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        setContentView(scroll);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    static void show(MainActivity activity) {
        QuickCapture capture = new QuickCapture(activity);
        capture.name.requestFocus();
        activity.showHomeDialog(capture);
        int screen = activity.getResources().getDisplayMetrics().widthPixels;
        int available = screen - capture.dp(32);
        int width = available > 0 ? Math.min(capture.dp(400), available) : MATCH_PARENT;
        capture.getWindow().setLayout(width, WRAP_CONTENT);
        capture.name.post(capture::showKeyboard);
    }

    @Override
    public void dismiss() {
        if (picker != null) {
            Dialog open = picker;
            picker = null;
            open.dismiss();
        }
        super.dismiss();
    }

    private void pickDate() {
        DatePickerDialog dialog = new DatePickerDialog(activity, (view, year, month, day) -> {
            date = LocalDate.of(year, month + 1, day);
            refreshTiming();
        }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        dialog.getDatePicker().setMinDate(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        showPicker(dialog);
    }

    private void pickTime() {
        TimePickerDialog dialog = new TimePickerDialog(activity, (view, hour, minute) -> {
            time = LocalTime.of(hour, minute);
            refreshTiming();
        }, time.getHour(), time.getMinute(), DateFormat.is24HourFormat(activity));
        showPicker(dialog);
    }

    private void showPicker(Dialog dialog) {
        if (!isShowing() || picker != null) {
            return;
        }
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(name.getWindowToken(), 0);
        }
        picker = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (picker == dialog) {
                picker = null;
            }
        });
        dialog.show();
    }

    private void refreshTiming() {
        LocalDate today = LocalDate.now();
        String dateText = date.equals(today) ? "Today" : date.equals(today.plusDays(1)) ? "Tomorrow"
                : date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
        dateButton.setText(dateText);
        dateButton.setContentDescription(date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)));
        timeButton.setText(timeFormat.format(time));
        timingError.setVisibility(View.GONE);
    }

    private void save() {
        if (!isShowing()) {
            return;
        }
        String title = name.getText().toString().trim();
        if (title.isEmpty()) {
            name.setError("Enter an activity name.");
            name.requestFocus();
            showKeyboard();
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime due = date.atTime(time);
        if (zone.getRules().getValidOffsets(due).isEmpty()) {
            showTimingError("That time is skipped on this date. Choose another time.");
            return;
        }
        if (!due.atZone(zone).toInstant().isAfter(Instant.now())) {
            showTimingError("Choose a date and time in the future.");
            return;
        }
        dismiss();
        activity.saveReminder(new Reminder(0, title, "", date, time, false));
    }

    private void showKeyboard() {
        InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
        if (isShowing() && keyboard != null) {
            keyboard.showSoftInput(name, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void showTimingError(String message) {
        timingError.setVisibility(View.VISIBLE);
        timingError.setText(message);
    }

    private Button button(String value, int foreground, int background, Runnable action) {
        Button button = new Button(activity);
        button.setId(View.generateViewId());
        button.setText(value);
        button.setTextColor(foreground);
        button.setTextSize(14);
        button.setTypeface(DaymarkTheme.body(activity, 600));
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(7), dp(12), dp(7));
        DaymarkTheme.clickable(button, background, 16, 0, action);
        return button;
    }

    private LinearLayout section(String title, View input) {
        LinearLayout section = column();
        TextView label = text(title, 14, colors.ink);
        label.setLabelFor(input.getId());
        append(section, label, 0);
        append(section, input, 5);
        return section;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(DaymarkTheme.body(activity, 600));
        return view;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private void append(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        layout.topMargin = dp(margin);
        parent.addView(child, layout);
    }

    private int dp(int size) {
        return DaymarkTheme.dp(activity, size);
    }
}
