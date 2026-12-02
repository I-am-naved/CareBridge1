package com.example.carebridge;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * One place for turning the free-text appointment date/time strings saved in Firebase
 * (e.g. date = "Nov 22, 2026", time = "10:00 AM") into real instants, and for turning
 * instants back into friendly, speakable text.
 *
 * Everything uses the phone's own time zone, so "today" and "tomorrow" match what the
 * patient sees on their device.
 */
public final class AppointmentDateUtils {

    private static final String[] PATTERNS = {
            "MMM dd, yyyy h:mm a", "MMM d, yyyy h:mm a",
            "MMMM dd, yyyy h:mm a", "MMMM d, yyyy h:mm a",
            "MMM dd yyyy h:mm a", "MMM d yyyy h:mm a",
            "EEE, MMM d, yyyy h:mm a", "EEEE, MMMM d, yyyy h:mm a",
            "yyyy-MM-dd HH:mm", "yyyy-MM-dd h:mm a", "yyyy-MM-dd'T'HH:mm",
            "dd/MM/yyyy HH:mm", "MM/dd/yyyy h:mm a",
            "MMM dd, yyyy HH:mm", "MMM d, yyyy HH:mm",
            "MMM dd, yyyy", "MMM d, yyyy",
            "MMMM dd, yyyy", "MMMM d, yyyy",
            "yyyy-MM-dd", "MM/dd/yyyy"
    };

    private AppointmentDateUtils() { }

    /** Parses date + time strings. Returns -1 when the text can't be understood. */
    public static long parse(String date, String time) {
        if (date == null || date.trim().isEmpty()) return -1L;
        String d = date.trim();
        String t = time == null ? "" : time.trim();

        // Some records keep the whole slot in the date field: "Nov 22, 2026 at 10:00 AM".
        String[] split = d.split("\\s+at\\s+", 2);
        if (split.length == 2) {
            d = split[0].trim();
            if (t.isEmpty()) t = split[1].trim();
        }
        d = normaliseDate(d);
        t = normaliseTime(t);
        String value = t.isEmpty() ? d : d + " " + t;

        for (String pattern : PATTERNS) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(false);
                format.setTimeZone(TimeZone.getDefault());
                Date parsed = format.parse(value);
                if (parsed != null) return parsed.getTime();
            } catch (ParseException ignored) { }
        }
        return -1L;
    }

    /** Parses an offer slot like "Nov 22, 2026 at 10:00 AM". */
    public static long parseSlot(String slot) {
        return parse(slot, null);
    }

    public static long parse(Appointment appointment) {
        if (appointment == null) return -1L;
        if (appointment.getAppointmentAt() > 0) return appointment.getAppointmentAt();
        return parse(appointment.getDate(), appointment.getTime());
    }

    /** True when the stored time has no clock time (date only). */
    public static boolean hasClockTime(Appointment appointment) {
        return appointment != null && appointment.getTime() != null
                && !appointment.getTime().trim().isEmpty();
    }

    /** "Nov 28,2026" / "nov 28 , 2026" / "Nov. 28 2026" → "Nov 28, 2026" */
    private static String normaliseDate(String d) {
        String s = d.replaceAll("\\s+", " ").trim();
        s = s.replaceAll("^([A-Za-z]{3,9})\\.", "$1");           // "Nov." → "Nov"
        s = s.replaceAll("\\s*,\\s*", ", ");                      // "28,2026" → "28, 2026"
        s = s.replaceAll("^([A-Za-z]{3,9}) (\\d{1,2}) (\\d{4})$", "$1 $2, $3"); // no comma
        if (s.length() > 1 && Character.isLetter(s.charAt(0))) {
            s = Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.US);
        }
        return s;
    }

    /** "10:00am" / "10 AM" / "10:00 a.m." → "10:00 AM" */
    private static String normaliseTime(String t) {
        if (t.isEmpty()) return t;
        String s = t.replace(".", "").toUpperCase(Locale.US).trim();
        s = s.replaceAll("(\\d)(AM|PM)$", "$1 $2");
        if (s.matches("^\\d{1,2} (AM|PM)$")) {
            s = s.replace(" ", ":00 ");
        }
        return s;
    }

    /** "Saturday, November 22, 2026" */
    public static String formatLongDate(long millis) {
        return new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(new Date(millis));
    }

    /** "10:00 AM" */
    public static String formatTime(long millis) {
        return new SimpleDateFormat("h:mm a", Locale.US).format(new Date(millis));
    }

    /** "Saturday, November 22, 2026 at 10:00 AM" (time omitted when unknown). */
    public static String formatFriendly(long millis, boolean includeTime) {
        return includeTime
                ? formatLongDate(millis) + " at " + formatTime(millis)
                : formatLongDate(millis);
    }

    /** ISO-8601 with the device offset, e.g. "2026-11-22T10:00:00-08:00". */
    public static String formatIso(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new Date(millis));
    }

    /** "today", "tomorrow", "in 5 days", "yesterday", "3 days ago". */
    public static String relativeDay(long millis, long now) {
        long days = calendarDaysBetween(now, millis);
        if (days == 0) return "today";
        if (days == 1) return "tomorrow";
        if (days == -1) return "yesterday";
        if (days > 1) return "in " + days + " days";
        return (-days) + " days ago";
    }

    /** Whole calendar days from {@code from} to {@code to} in the device time zone. */
    public static long calendarDaysBetween(long from, long to) {
        Calendar a = startOfDay(from);
        Calendar b = startOfDay(to);
        long diff = b.getTimeInMillis() - a.getTimeInMillis();
        return Math.round(diff / 86_400_000d);
    }

    private static Calendar startOfDay(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }
}
