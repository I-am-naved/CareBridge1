package com.example.carebridge;

import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.widget.EditText;

import androidx.annotation.Nullable;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * One set of validation rules for every profile form (patient and admin).
 * Each check returns null when the value is OK, or a short, friendly error message.
 */
public final class FormValidator {

    public static final int NAME_MAX = 60;
    public static final int PHONE_MAX = 20;
    public static final int TITLE_MAX = 60;
    public static final int NOTES_MAX = 500;
    public static final int PASSWORD_MIN = 8;
    public static final int PASSWORD_MAX = 64;

    private FormValidator() { }

    /** Full name: required, 2–60 characters, letters with spaces, apostrophes, hyphens or periods. */
    @Nullable
    public static String name(String value, String label) {
        String v = clean(value);
        if (v.isEmpty()) return "Please enter " + label + ".";
        if (v.length() < 2) return "That name is too short.";
        if (v.length() > NAME_MAX) return "Please keep it under " + NAME_MAX + " characters.";
        if (!v.matches("[\\p{L}][\\p{L} .'\\-]*")) return "Use letters only (spaces, - and ' are fine).";
        return null;
    }

    /** Phone: optional unless required; 7–15 digits, may use + ( ) - . and spaces. */
    @Nullable
    public static String phone(String value, boolean required) {
        String v = clean(value);
        if (v.isEmpty()) return required ? "Please enter a phone number." : null;
        if (!v.matches("\\+?[0-9 ()\\-.]+")) return "Use digits only (+, spaces, ( ) and - are fine).";
        int digits = v.replaceAll("[^0-9]", "").length();
        if (digits < 7) return "That number is too short.";
        if (digits > 15) return "That number is too long.";
        return null;
    }

    /** Free text with a maximum length (job title, notes...). Optional. */
    @Nullable
    public static String optionalText(String value, int max) {
        String v = clean(value);
        if (v.length() > max) return "Please keep it under " + max + " characters.";
        if (v.matches(".*[<>{}\\\\].*")) return "Please don’t use < > { } or \\.";
        return null;
    }

    /** Date of birth written as "MMMM d, yyyy": optional, not in the future, age 0–120. */
    @Nullable
    public static String dateOfBirth(String value) {
        String v = clean(value);
        if (v.isEmpty()) return null;
        try {
            SimpleDateFormat f = new SimpleDateFormat("MMMM d, yyyy", Locale.US);
            f.setLenient(false);
            Calendar dob = Calendar.getInstance();
            dob.setTime(f.parse(v));
            Calendar now = Calendar.getInstance();
            if (dob.after(now)) return "Date of birth can’t be in the future.";
            Calendar oldest = Calendar.getInstance();
            oldest.add(Calendar.YEAR, -120);
            if (dob.before(oldest)) return "Please check the year.";
            return null;
        } catch (ParseException e) {
            return "Please pick the date again.";
        }
    }

    /** New password rules: 8–64 characters with at least one letter and one number, no spaces. */
    @Nullable
    public static String newPassword(String value, @Nullable String current) {
        String v = value == null ? "" : value;
        if (v.isEmpty()) return "Please enter a new password.";
        if (v.length() < PASSWORD_MIN) return "Use at least " + PASSWORD_MIN + " characters.";
        if (v.length() > PASSWORD_MAX) return "Please keep it under " + PASSWORD_MAX + " characters.";
        if (v.contains(" ")) return "Passwords can’t contain spaces.";
        if (!v.matches(".*[A-Za-z].*") || !v.matches(".*[0-9].*")) return "Include at least one letter and one number.";
        if (current != null && v.equals(current)) return "Choose a password different from the current one.";
        return null;
    }

    /** Digits only, for comparing two phone numbers. */
    public static String digits(String value) {
        return clean(value).replaceAll("[^0-9]", "");
    }

    public static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    /** Stops typing past the limit. */
    public static void limit(EditText field, int max) {
        if (field != null) field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
    }

    /** Clears the field's error as soon as the person edits it. */
    public static void clearErrorOnEdit(EditText field, Runnable clear) {
        if (field == null) return;
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { clear.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
    }
}
