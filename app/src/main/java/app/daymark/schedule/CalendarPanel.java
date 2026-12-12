package app.daymark.schedule;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

final class CalendarPanel {
    private static final int NO_STROKE = 0;

    private CalendarPanel() {}

    static View create(MainActivity activity, LocalDate selected, LocalDate today, boolean monthMode,
            List<Reminder> reminders, Consumer<LocalDate> onDate, Consumer<Boolean> onMode) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(activity);
        Locale locale = Locale.getDefault();
        YearMonth month = YearMonth.from(selected);
        LinearLayout panel = column(activity);
        panel.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 10));
        panel.setBackground(DaymarkTheme.surface(activity, palette.surface, 24, palette.line));
        panel.addView(toolbar(activity, selected, monthMode, locale, onDate));
        panel.addView(modeControl(activity, monthMode, onMode));
        panel.addView(weekdays(activity, locale));

        LocalDate anchor = monthMode ? month.atDay(1) : selected;
        LocalDate monday = anchor.minusDays(anchor.getDayOfWeek().getValue() - 1);
        int offset = month.atDay(1).getDayOfWeek().getValue() - 1;
        int rows = monthMode ? (offset + month.lengthOfMonth() + 6) / 7 : 1;
        NumberFormat numbers = NumberFormat.getIntegerInstance(locale);
        numbers.setGroupingUsed(false);
        DateTimeFormatter fullDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale);
        for (int week = 0; week < rows; week++) {
            LinearLayout row = row(activity);
            for (int index = 0; index < 7; index++) {
                LocalDate day = monday.plusDays(week * 7 + index);
                boolean outside = monthMode && !YearMonth.from(day).equals(month);
                View cell = dayCell(activity, day, day.equals(selected), day.equals(today), outside,
                        reminders, fullDate, numbers, palette, () -> onDate.accept(day));
                row.addView(cell, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
            }
            panel.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return panel;
    }

    private static View toolbar(MainActivity activity, LocalDate selected, boolean monthMode, Locale locale,
            Consumer<LocalDate> onDate) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(activity);
        LinearLayout toolbar = row(activity);
        String unit = monthMode ? "month" : "week";
        toolbar.addView(arrow(activity, -1, "Previous " + unit,
                () -> onDate.accept(monthMode ? selected.minusMonths(1) : selected.minusWeeks(1))));

        LinearLayout jump = row(activity);
        jump.setGravity(Gravity.CENTER);
        String monthLabel = monthLabel(YearMonth.from(selected), locale);
        TextView month = text(activity, monthLabel, 17, 700, palette.ink);
        month.setMaxLines(1);
        month.setEllipsize(TextUtils.TruncateAt.END);
        month.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        jump.addView(month, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        Chevron down = new Chevron(activity, 0, palette.accent);
        LinearLayout.LayoutParams downSize = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));
        downSize.setMarginStart(dp(activity, 5));
        jump.addView(down, downSize);
        jump.setContentDescription("Jump to month and year, " + monthLabel);
        DaymarkTheme.clickable(jump, palette.surface, 15, NO_STROKE,
                () -> showMonthJump(activity, selected, locale, onDate));
        toolbar.addView(jump, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));

        toolbar.addView(arrow(activity, 1, "Next " + unit,
                () -> onDate.accept(monthMode ? selected.plusMonths(1) : selected.plusWeeks(1))));
        return toolbar;
    }

    private static FrameLayout arrow(Context context, int direction, String description, Runnable onTap) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        FrameLayout button = new FrameLayout(context);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        button.addView(new Chevron(context, direction, palette.accent),
                new FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.CENTER));
        button.setContentDescription(description);
        DaymarkTheme.clickable(button, palette.surface, 15, NO_STROKE, onTap);
        return button;
    }

    private static View modeControl(Context context, boolean monthMode, Consumer<Boolean> onMode) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        LinearLayout line = row(context);
        line.setGravity(Gravity.CENTER);
        LinearLayout modes = row(context);
        modes.setPadding(dp(context, 3), 0, dp(context, 3), 0);
        modes.setBackground(DaymarkTheme.surface(context, palette.paper, 17, NO_STROKE));
        modes.addView(modeTab(context, "Month", monthMode, () -> {
            if (!monthMode) {
                onMode.accept(true);
            }
        }), new LinearLayout.LayoutParams(dp(context, 76), dp(context, 48)));
        modes.addView(modeTab(context, "Week", !monthMode, () -> {
            if (monthMode) {
                onMode.accept(false);
            }
        }), new LinearLayout.LayoutParams(dp(context, 76), dp(context, 48)));
        line.addView(modes, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 48)));
        return line;
    }

    private static View modeTab(Context context, String title, boolean selected, Runnable onTap) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        TextView tab = text(context, title, 13, selected ? 700 : 600,
                selected ? palette.accent : palette.muted);
        tab.setGravity(Gravity.CENTER);
        tab.setSelected(selected);
        DaymarkTheme.clickable(tab, selected ? palette.mint : palette.paper, 14, NO_STROKE, onTap);
        return tab;
    }

    private static View weekdays(Context context, Locale locale) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        LinearLayout header = row(context);
        for (DayOfWeek day : DayOfWeek.values()) {
            TextView label = text(context, day.getDisplayName(TextStyle.SHORT, locale),
                    11, 700, palette.muted);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.addView(label, new LinearLayout.LayoutParams(0, dp(context, 28), 1));
        }
        return header;
    }

    private static View dayCell(Context context, LocalDate day, boolean selected, boolean today,
            boolean outside, List<Reminder> reminders, DateTimeFormatter fullDate, NumberFormat numbers,
            DaymarkTheme.Palette palette, Runnable open) {
        FrameLayout cell = new FrameLayout(context);
        cell.setSelected(selected);
        DaymarkTheme.clickable(cell, palette.surface, 14, NO_STROKE, open);

        FrameLayout chip = new FrameLayout(context);
        if (selected || today) {
            chip.setBackground(DaymarkTheme.surface(context,
                    selected ? palette.green : palette.mint, 13, NO_STROKE));
        }
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        cell.addView(chip, new FrameLayout.LayoutParams(dp(context, 36), dp(context, 40), Gravity.CENTER));

        int numberColor = selected ? palette.onGreen : outside ? palette.outside : palette.ink;
        TextView number = text(context, numbers.format(day.getDayOfMonth()), 15,
                selected || today ? 700 : 600, numberColor);
        number.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams numberSize = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        numberSize.bottomMargin = dp(context, 3);
        chip.addView(number, numberSize);

        Set<Integer> colors = new LinkedHashSet<>();
        int count = 0;
        for (Reminder reminder : reminders) {
            if (reminder.occursOn(day)) {
                count++;
                if (colors.size() < 3) {
                    colors.add(SubjectColors.color(reminder.subject, palette, selected));
                }
            }
        }
        if (!colors.isEmpty()) {
            LinearLayout dots = row(context);
            for (int color : colors) {
                View dot = new View(context);
                dot.setBackground(DaymarkTheme.surface(context, color, 3, NO_STROKE));
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(context, 4), dp(context, 4));
                size.setMargins(dp(context, 1), 0, dp(context, 1), 0);
                dots.addView(dot, size);
            }
            FrameLayout.LayoutParams dotSize = new FrameLayout.LayoutParams(-2, dp(context, 4),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            dotSize.bottomMargin = dp(context, 5);
            chip.addView(dots, dotSize);
        }

        String reminderCount = count == 0 ? "" : ", " + numbers.format(count) + (count == 1 ? " reminder" : " reminders");
        cell.setContentDescription(fullDate.format(day) + (today ? ", today" : "") + reminderCount);
        return cell;
    }

    private static void showMonthJump(MainActivity activity, LocalDate selected, Locale locale,
            Consumer<LocalDate> onDate) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(activity);
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle("Jump to month");
        dialog.setCanceledOnTouchOutside(true);

        ScrollView viewport = new ScrollView(activity);
        viewport.setBackground(DaymarkTheme.surface(activity, palette.surface, 26, palette.line));
        viewport.setClipToOutline(true);
        viewport.setVerticalScrollBarEnabled(false);

        LinearLayout content = column(activity);
        content.setPadding(dp(activity, 20), dp(activity, 21), dp(activity, 20), dp(activity, 16));
        content.setFocusableInTouchMode(true);
        viewport.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView heading = text(activity, "Jump to month", 26, 700, palette.ink);
        heading.setTypeface(DaymarkTheme.display(activity));
        if (Build.VERSION.SDK_INT >= 28) {
            heading.setAccessibilityHeading(true);
        }
        content.addView(heading);

        LinearLayout yearRow = row(activity);
        TextView yearLabel = text(activity, "Year", 15, 700, palette.ink);
        yearRow.addView(yearLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        int startingYear = Math.max(1, Math.min(9999, selected.getYear()));
        EditText year = yearField(activity, startingYear);
        yearLabel.setLabelFor(year.getId());
        yearRow.addView(arrow(activity, -1, "Previous year", () -> stepYear(year, startingYear, -1)));
        int yearWidth = Math.max(dp(activity, 70), (int) Math.ceil(year.getPaint().measureText("9999")) + dp(activity, 8));
        yearRow.addView(year, new LinearLayout.LayoutParams(yearWidth, dp(activity, 48)));
        yearRow.addView(arrow(activity, 1, "Next year", () -> stepYear(year, startingYear, 1)));
        addDialogSection(content, yearRow, 14);

        year.setOnEditorActionListener((field, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) {
                return false;
            }
            if (enteredYear(year) == 0) {
                showYearError(year);
            } else {
                InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
                if (keyboard != null) {
                    keyboard.hideSoftInputFromWindow(year.getWindowToken(), 0);
                }
                content.requestFocus();
            }
            return true;
        });

        MonthChoices months = new MonthChoices(activity, selected.getMonthValue(), locale);
        addDialogSection(content, months.view, 10);

        LinearLayout actions = row(activity);
        TextView cancel = dialogAction(activity, "Cancel", false, dialog::dismiss);
        cancel.setMinWidth(dp(activity, 76));
        LinearLayout.LayoutParams cancelSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelSize.setMarginEnd(dp(activity, 8));
        actions.addView(cancel, cancelSize);
        TextView go = dialogAction(activity, "Go to month", true, () -> {
            int chosenYear = enteredYear(year);
            if (chosenYear == 0) {
                showYearError(year);
                return;
            }
            YearMonth chosen = YearMonth.of(chosenYear, months.selected);
            dialog.dismiss();
            onDate.accept(chosen.atDay(Math.min(selected.getDayOfMonth(), chosen.lengthOfMonth())));
        });
        actions.addView(go, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        addDialogSection(content, actions, 14);

        dialog.setContentView(viewport);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.44f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        content.requestFocus();
        activity.showHomeDialog(dialog);
        if (window != null) {
            int available = activity.getResources().getDisplayMetrics().widthPixels - dp(activity, 32);
            window.setLayout(Math.max(dp(activity, 1), Math.min(dp(activity, 420), available)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static EditText yearField(Context context, int year) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        EditText field = new EditText(context);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setSelectAllOnFocus(true);
        field.setText(Integer.toString(year));
        field.setTextSize(17);
        field.setTextColor(palette.ink);
        if (palette.dark) {
            field.setHighlightColor(palette.mint);
            if (Build.VERSION.SDK_INT >= 29) {
                Drawable cursor = field.getTextCursorDrawable();
                if (cursor != null) {
                    cursor = cursor.mutate();
                    cursor.setTint(palette.accent);
                    field.setTextCursorDrawable(cursor);
                }
            }
        }
        field.setTypeface(DaymarkTheme.body(context, 700));
        field.setIncludeFontPadding(false);
        field.setGravity(Gravity.CENTER);
        field.setPadding(dp(context, 4), 0, dp(context, 4), 0);
        field.setBackground(DaymarkTheme.surface(context, palette.paper, 12, palette.line));
        return field;
    }

    private static int enteredYear(EditText field) {
        String value = field.getText().toString();
        if (value.isEmpty()) {
            return 0;
        }
        try {
            int year = Integer.parseInt(value);
            return year >= 1 && year <= 9999 ? year : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private static void stepYear(EditText year, int startingYear, int step) {
        int entered = enteredYear(year);
        int current = entered == 0 ? startingYear : entered;
        int next = Math.max(1, Math.min(9999, current + step));
        year.setText(Integer.toString(next));
        year.setSelection(year.length());
    }

    private static void showYearError(EditText year) {
        year.setError("Enter a year from 1 to 9999.");
        year.requestFocus();
    }

    private static TextView dialogAction(Context context, String title, boolean primary, Runnable onTap) {
        DaymarkTheme.Palette palette = DaymarkTheme.palette(context);
        TextView action = text(context, title, 15, 700, primary ? palette.onGreen : palette.accent);
        action.setMinHeight(dp(context, 48));
        action.setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9));
        action.setGravity(Gravity.CENTER);
        DaymarkTheme.clickable(action, primary ? palette.green : palette.surface, 14, NO_STROKE, onTap);
        return action;
    }

    private static void addDialogSection(LinearLayout content, View section, int topMargin) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(content.getContext(), topMargin);
        content.addView(section, size);
    }

    private static String monthLabel(YearMonth month, Locale locale) {
        return month.format(DateTimeFormatter.ofPattern("LLLL uuuu", locale));
    }

    private static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        return row;
    }

    private static LinearLayout column(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private static TextView text(Context context, String value, int size, int weight, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(size);
        text.setTypeface(DaymarkTheme.body(context, weight));
        text.setIncludeFontPadding(false);
        return text;
    }

    private static int dp(Context context, int value) {
        return DaymarkTheme.dp(context, value);
    }

    private static final class MonthChoices {
        final LinearLayout view;
        final TextView[] buttons = new TextView[12];
        private final DaymarkTheme.Palette palette;
        int selected;

        MonthChoices(Context context, int selected, Locale locale) {
            view = column(context);
            palette = DaymarkTheme.palette(context);
            this.selected = selected;
            for (int index = 0; index < buttons.length; index++) {
                if (index % 3 == 0) {
                    view.addView(row(context));
                }
                LinearLayout line = (LinearLayout) view.getChildAt(index / 3);
                int value = index + 1;
                TextView button = text(context, Month.of(value).getDisplayName(TextStyle.SHORT_STANDALONE, locale),
                        14, 600, palette.ink);
                button.setContentDescription(Month.of(value).getDisplayName(TextStyle.FULL_STANDALONE, locale));
                button.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(context, 48), 1);
                size.setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3));
                line.addView(button, size);
                buttons[index] = button;
            }
            update();
        }

        private void update() {
            for (int index = 0; index < buttons.length; index++) {
                int value = index + 1;
                TextView button = buttons[index];
                boolean active = value == selected;
                button.setSelected(active);
                button.setTextColor(active ? palette.onGreen : palette.ink);
                DaymarkTheme.clickable(button, active ? palette.green : palette.paper, 12, NO_STROKE, () -> {
                    selected = value;
                    update();
                });
            }
        }
    }

    private static final class Chevron extends View {
        private final int direction;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Chevron(Context context, int direction, int color) {
            super(context);
            this.direction = direction;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int saved = canvas.save();
            canvas.scale(getWidth() / 20f, getHeight() / 20f);
            path.reset();
            if (direction == 0) {
                path.moveTo(5, 8);
                path.lineTo(10, 13);
                path.lineTo(15, 8);
            } else {
                int sign = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -direction : direction;
                path.moveTo(10 - 2.5f * sign, 5);
                path.lineTo(10 + 2.5f * sign, 10);
                path.lineTo(10 - 2.5f * sign, 15);
            }
            canvas.drawPath(path, paint);
            canvas.restoreToCount(saved);
        }
    }
}
