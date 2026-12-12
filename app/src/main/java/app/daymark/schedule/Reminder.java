package app.daymark.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

final class Reminder {
    enum Repeat { ONCE, DAILY, WEEKDAYS, SPACED }
    enum Alert { NORMAL, GENTLE, URGENT }

    private static final int[] SPACED_DAYS = {0, 1, 3, 7, 14, 30};
    private static final int[] PREP_DAYS = {1, 3, 7};

    final int id;
    final String title;
    final String note;
    final LocalDate date;
    final LocalTime time;
    final Repeat repeat;
    final int weekdaysMask;
    final int weekInterval;
    final LocalDate endDate;
    final String subject;
    final int durationMinutes;
    final boolean deadline;
    final boolean prepReminders;
    final Alert alert;
    final List<ChecklistItem> checklist;
    final boolean daily;

    Reminder(int id, String title, String note, LocalDate date, LocalTime time, boolean daily) {
        this(id, title, note, date, time, daily ? Repeat.DAILY : Repeat.ONCE, 0, 1, null,
                "", 0, false, false, Alert.NORMAL, Collections.emptyList());
    }

    Reminder(int id, String title, String note, LocalDate date, LocalTime time, Repeat repeat,
            int weekdaysMask, int weekInterval, LocalDate endDate, String subject, int durationMinutes,
            boolean deadline, boolean prepReminders, Alert alert, List<ChecklistItem> checklist) {
        this.id = id;
        this.title = Objects.requireNonNull(title);
        this.note = Objects.requireNonNull(note);
        this.date = Objects.requireNonNull(date);
        this.time = Objects.requireNonNull(time);
        this.repeat = Objects.requireNonNull(repeat);
        this.weekdaysMask = repeat == Repeat.WEEKDAYS ? weekdaysMask & 0x7f : 0;
        this.weekInterval = repeat == Repeat.WEEKDAYS && weekInterval == 2 ? 2 : 1;
        this.endDate = repeat == Repeat.ONCE ? null : endDate;
        this.subject = Objects.requireNonNull(subject).trim();
        this.durationMinutes = Math.max(0, Math.min(1440, durationMinutes));
        this.deadline = deadline;
        this.prepReminders = deadline && prepReminders;
        this.alert = Objects.requireNonNull(alert);
        this.checklist = Collections.unmodifiableList(new ArrayList<>(checklist));
        daily = repeat == Repeat.DAILY;
    }

    Reminder withId(int id) {
        return new Reminder(id, title, note, date, time, repeat, weekdaysMask, weekInterval, endDate,
                subject, durationMinutes, deadline, prepReminders, alert, checklist);
    }

    Reminder movedCopy(LocalDate newDate, LocalTime newTime) {
        return new Reminder(0, title, note, newDate, newTime, Repeat.ONCE, 0, 1, null,
                subject, durationMinutes, deadline, prepReminders, alert, checklist);
    }

    boolean repeats() {
        return repeat != Repeat.ONCE;
    }

    boolean sameTiming(Reminder other) {
        return date.equals(other.date) && time.equals(other.time) && repeat == other.repeat
                && weekdaysMask == other.weekdaysMask && weekInterval == other.weekInterval
                && Objects.equals(endDate, other.endDate) && prepReminders == other.prepReminders;
    }

    Instant nextAt(Instant now, ZoneId zone) {
        LocalDate day = nextDay(now, zone);
        return day == null ? null : occurrenceFor(day, zone);
    }

    LocalDate nextDay(Instant now, ZoneId zone) {
        LocalDate day = now.atZone(zone).toLocalDate();
        if (day.atTime(time).atZone(zone).toInstant().isBefore(now)) {
            day = day.plusDays(1);
        }
        return nextOnOrAfter(day);
    }

    LocalDate nextOccurrenceAfter(LocalDate day) {
        return nextOnOrAfter(day.plusDays(1));
    }

    private LocalDate nextOnOrAfter(LocalDate from) {
        LocalDate next = nextRegularOnOrAfter(from);
        if (prepReminders) {
            for (int offset : PREP_DAYS) {
                LocalDate due = nextRegularOnOrAfter(from.plusDays(offset));
                if (due != null && (next == null || due.minusDays(offset).isBefore(next))) {
                    next = due.minusDays(offset);
                }
            }
        }
        return next;
    }

    private LocalDate nextRegularOnOrAfter(LocalDate from) {
        LocalDate first = from.isBefore(date) ? date : from;
        switch (repeat) {
            case ONCE:
                return first.equals(date) ? date : null;
            case SPACED:
                for (int offset : SPACED_DAYS) {
                    LocalDate review = date.plusDays(offset);
                    if (!review.isBefore(first) && withinEnd(review)) {
                        return review;
                    }
                }
                return null;
            case WEEKDAYS:
                for (int offset = 0; offset < 7 * weekInterval && withinEnd(first); offset++) {
                    if (weekdayAllowed(first)) {
                        return first;
                    }
                    first = first.plusDays(1);
                }
                return null;
            default:
                return withinEnd(first) ? first : null;
        }
    }

    LocalDate previousRegularDay(Instant now, ZoneId zone) {
        LocalDate last = now.atZone(zone).toLocalDate();
        if (!last.atTime(time).atZone(zone).toInstant().isBefore(now)) {
            last = last.minusDays(1);
        }
        if (endDate != null && last.isAfter(endDate)) {
            last = endDate;
        }
        if (last.isBefore(date)) {
            return null;
        }
        switch (repeat) {
            case ONCE:
                return date;
            case SPACED:
                for (int index = SPACED_DAYS.length - 1; index >= 0; index--) {
                    LocalDate review = date.plusDays(SPACED_DAYS[index]);
                    if (!review.isAfter(last)) {
                        return review;
                    }
                }
                return null;
            case WEEKDAYS:
                for (int offset = 0; offset < 7 * weekInterval && !last.isBefore(date); offset++) {
                    if (weekdayAllowed(last)) {
                        return last;
                    }
                    last = last.minusDays(1);
                }
                return null;
            default:
                return last;
        }
    }

    Instant occurrenceFor(LocalDate day, ZoneId zone) {
        return occursOn(day) ? day.atTime(time).atZone(zone).toInstant() : null;
    }

    boolean occursOn(LocalDate day) {
        return isRegularDay(day) || firstPrepDeadline(day) != null;
    }

    boolean isRegularDay(LocalDate day) {
        if (day.isBefore(date) || !withinEnd(day)) {
            return false;
        }
        switch (repeat) {
            case ONCE:
                return day.equals(date);
            case WEEKDAYS:
                return weekdayAllowed(day);
            case SPACED:
                long elapsed = ChronoUnit.DAYS.between(date, day);
                for (int offset : SPACED_DAYS) {
                    if (offset == elapsed) {
                        return true;
                    }
                }
                return false;
            default:
                return true;
        }
    }

    boolean isPrepDay(LocalDate day) {
        return !isRegularDay(day) && firstPrepDeadline(day) != null;
    }

    LocalDate deadlineFor(LocalDate day) {
        return deadline && isRegularDay(day) ? day : firstPrepDeadline(day);
    }

    private LocalDate firstPrepDeadline(LocalDate day) {
        if (prepReminders) {
            for (int offset : PREP_DAYS) {
                LocalDate due = day.plusDays(offset);
                if (isRegularDay(due)) {
                    return due;
                }
            }
        }
        return null;
    }

    private boolean withinEnd(LocalDate day) {
        return endDate == null || !day.isAfter(endDate);
    }

    private boolean weekdayAllowed(LocalDate day) {
        int bit = 1 << (day.getDayOfWeek().getValue() - 1);
        if ((weekdaysMask & bit) == 0) {
            return false;
        }
        LocalDate startMonday = date.minusDays(date.getDayOfWeek().getValue() - 1);
        return ChronoUnit.WEEKS.between(startMonday, day) % weekInterval == 0;
    }

    static final class ChecklistItem {
        final String text;
        final boolean checked;

        ChecklistItem(String text, boolean checked) {
            this.text = Objects.requireNonNull(text);
            this.checked = checked;
        }
    }
}
