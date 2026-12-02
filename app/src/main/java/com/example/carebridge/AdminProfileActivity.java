package com.example.carebridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.EmailAuthProvider;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthWeakPasswordException;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.Query;
import com.google.firebase.database.ServerValue;
import com.google.firebase.database.ValueEventListener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin Profile: edit details, change password, choose notifications and see "My activity".
 *
 * Saved in Firebase under /users/{adminId}:
 *   fullName, phone, jobTitle, updatedAt, passwordChangedAt
 *   settings/notifyRequests | notifyConfirmations | notifyCheckins | notifyTasks   (true/false)
 *   activity/{id} = {type, text, timestamp}   and   stats/{type} = count     (written by AdminLog)
 * The password itself is only ever sent to Firebase Authentication, never stored in the database.
 */
public class AdminProfileActivity extends Activity {

    public static final String SETTING_REQUESTS = "notifyRequests";
    public static final String SETTING_CONFIRMATIONS = "notifyConfirmations";
    public static final String SETTING_CHECKINS = "notifyCheckins";
    public static final String SETTING_TASKS = "notifyTasks";

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }

    private UserSession session;
    private DatabaseReference meRef;
    private ValueEventListener profileListener, activityListener;
    private Query activityQuery;

    private TextView avatar, nameHeader, subtitleHeader, passwordInfo;
    private EditText fullName, email, phone, jobTitle, currentPassword, newPassword, confirmPassword;
    private TextInputLayout currentLayout, newLayout, confirmLayout;
    private boolean bindingSwitches = false;
    private TextInputLayout nameLayout, phoneLayout, jobLayout;
    private String savedName = "", savedPhone = "", savedJob = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        session = new UserSession(this);
        if (!session.isLoggedIn() || !session.isAdmin()) {
            Toast.makeText(this, "Administrator access required.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_admin_profile);
        meRef = FirebaseHelper.getUserRef(FirebaseHelper.sanitizeFirebaseKey(session.getUserId()));

        avatar = findViewById(R.id.profileAvatar);
        nameHeader = findViewById(R.id.profileName);
        subtitleHeader = findViewById(R.id.profileSubtitle);
        passwordInfo = findViewById(R.id.profilePasswordInfo);
        fullName = findViewById(R.id.profileFullName);
        email = findViewById(R.id.profileEmail);
        phone = findViewById(R.id.profilePhone);
        jobTitle = findViewById(R.id.profileJobTitle);
        currentPassword = findViewById(R.id.profileCurrentPassword);
        newPassword = findViewById(R.id.profileNewPassword);
        confirmPassword = findViewById(R.id.profileConfirmPassword);
        currentLayout = findViewById(R.id.profileCurrentPasswordLayout);
        newLayout = findViewById(R.id.profileNewPasswordLayout);
        confirmLayout = findViewById(R.id.profileConfirmPasswordLayout);

        nameLayout = findViewById(R.id.profileFullNameLayout);
        phoneLayout = findViewById(R.id.profilePhoneLayout);
        jobLayout = findViewById(R.id.profileJobTitleLayout);

        // Length limits and "clear the error as soon as they type" on every field.
        FormValidator.limit(fullName, FormValidator.NAME_MAX);
        FormValidator.limit(phone, FormValidator.PHONE_MAX);
        FormValidator.limit(jobTitle, FormValidator.TITLE_MAX);
        FormValidator.limit(currentPassword, FormValidator.PASSWORD_MAX);
        FormValidator.limit(newPassword, FormValidator.PASSWORD_MAX);
        FormValidator.limit(confirmPassword, FormValidator.PASSWORD_MAX);
        FormValidator.clearErrorOnEdit(fullName, () -> nameLayout.setError(null));
        FormValidator.clearErrorOnEdit(phone, () -> phoneLayout.setError(null));
        FormValidator.clearErrorOnEdit(jobTitle, () -> jobLayout.setError(null));
        FormValidator.clearErrorOnEdit(currentPassword, () -> currentLayout.setError(null));
        FormValidator.clearErrorOnEdit(newPassword, () -> newLayout.setError(null));
        FormValidator.clearErrorOnEdit(confirmPassword, () -> confirmLayout.setError(null));

        findViewById(R.id.profileBackButton).setOnClickListener(v -> finish());
        findViewById(R.id.profileSaveButton).setOnClickListener(v -> saveDetails());
        findViewById(R.id.profileChangePasswordButton).setOnClickListener(v -> changePassword());
        findViewById(R.id.profileLogoutButton).setOnClickListener(v -> confirmLogout());

        bindSwitch(R.id.notifyRequestsSwitch, SETTING_REQUESTS);
        bindSwitch(R.id.notifyConfirmationsSwitch, SETTING_CONFIRMATIONS);
        bindSwitch(R.id.notifyCheckinsSwitch, SETTING_CHECKINS);
        bindSwitch(R.id.notifyTasksSwitch, SETTING_TASKS);

        // Show what we already know while the database loads.
        showHeader(session.getFullName(), null);
        email.setText(session.getEmail());

        listenToProfile();
        listenToActivity();
    }

    // ---------------------------------------------------------------------------------------
    // Profile details

    private void listenToProfile() {
        profileListener = new ValueEventListener() {
            boolean filledForm = false;
            @Override public void onDataChange(@NonNull DataSnapshot s) {
                if (isFinishing()) return;
                String name = s.child("fullName").getValue(String.class);
                String mail = s.child("email").getValue(String.class);
                String job = s.child("jobTitle").getValue(String.class);
                // Fill the form once, so a live update never wipes what the admin is typing.
                if (!filledForm) {
                    filledForm = true;
                    if (name != null) fullName.setText(name);
                    if (mail != null) email.setText(mail);
                    phone.setText(s.child("phone").getValue(String.class));
                    jobTitle.setText(job);
                    savedName = text(fullName); savedPhone = text(phone); savedJob = text(jobTitle);
                }
                showHeader(name, job);

                Long changed = s.child("passwordChangedAt").getValue(Long.class);
                passwordInfo.setText(changed == null || changed <= 0
                        ? "Password not changed in the app yet."
                        : "Password last changed " + formatDate(changed) + ".");

                Long created = s.child("createdAt").getValue(Long.class);
                if (created != null && created > 0 && (job == null || job.trim().isEmpty())) {
                    subtitleHeader.setText("Administrator  ·  since " + new SimpleDateFormat("MMM yyyy", Locale.US).format(new Date(created)));
                }

                bindingSwitches = true;
                setSwitch(R.id.notifyRequestsSwitch, s.child("settings").child(SETTING_REQUESTS));
                setSwitch(R.id.notifyConfirmationsSwitch, s.child("settings").child(SETTING_CONFIRMATIONS));
                setSwitch(R.id.notifyCheckinsSwitch, s.child("settings").child(SETTING_CHECKINS));
                setSwitch(R.id.notifyTasksSwitch, s.child("settings").child(SETTING_TASKS));
                bindingSwitches = false;

                setStat(R.id.statOffersSent, s.child("stats").child(AdminLog.OFFER_SENT));
                Long arranged = s.child("stats").child(AdminLog.REQUEST_ARRANGED).getValue(Long.class);
                Long declined = s.child("stats").child(AdminLog.REQUEST_DECLINED).getValue(Long.class);
                ((TextView) findViewById(R.id.statRequestsHandled)).setText(String.valueOf(
                        (arranged == null ? 0 : arranged) + (declined == null ? 0 : declined)));
                setStat(R.id.statTasksAssigned, s.child("stats").child(AdminLog.TASK_ASSIGNED));
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                toast("Couldn't load your profile: " + error.getMessage());
            }
        };
        meRef.addValueEventListener(profileListener);
    }

    private void showHeader(String name, String job) {
        String n = (name == null || name.trim().isEmpty()) ? "Administrator" : name.trim();
        nameHeader.setText(n);
        avatar.setText(n.substring(0, 1).toUpperCase(Locale.US));
        subtitleHeader.setText(job == null || job.trim().isEmpty() ? "Administrator" : job.trim() + "  ·  Administrator");
    }

    private void saveDetails() {
        String name = FormValidator.clean(text(fullName));
        String ph = FormValidator.clean(text(phone));
        String job = FormValidator.clean(text(jobTitle));

        // Check every field and show all problems at once.
        String nameErr = FormValidator.name(name, "your name");
        String phoneErr = FormValidator.phone(ph, false);
        String jobErr = FormValidator.optionalText(job, FormValidator.TITLE_MAX);
        nameLayout.setError(nameErr);
        phoneLayout.setError(phoneErr);
        jobLayout.setError(jobErr);
        if (nameErr != null) { fullName.requestFocus(); return; }
        if (phoneErr != null) { phone.requestFocus(); return; }
        if (jobErr != null) { jobTitle.requestFocus(); return; }

        if (name.equals(savedName) && ph.equals(savedPhone) && job.equals(savedJob)) {
            toast("Nothing has changed.");
            return;
        }

        Map<String, Object> u = new HashMap<>();
        u.put("fullName", name);
        u.put("phone", ph);
        u.put("jobTitle", job);
        u.put("updatedAt", ServerValue.TIMESTAMP);
        meRef.updateChildren(u).addOnCompleteListener(t -> {
            if (!t.isSuccessful()) { toast("Couldn't save: " + errorText(t.getException())); return; }
            savedName = name; savedPhone = ph; savedJob = job;
            fullName.setText(name); phone.setText(ph); jobTitle.setText(job);
            // Keep the name used elsewhere in the app (e.g. "Assigned by") in sync.
            session.createLoginSession(session.getUserId(), name, session.getEmail(), session.getRole());
            AdminLog.log(session.getUserId(), AdminLog.PROFILE_UPDATED, "Updated profile details");
            toast("Details saved.");
        });
    }

    // ---------------------------------------------------------------------------------------
    // Password

    private void changePassword() {
        currentLayout.setError(null); newLayout.setError(null); confirmLayout.setError(null);
        String cur = raw(currentPassword), nw = raw(newPassword), conf = raw(confirmPassword);

        String curErr = cur.isEmpty() ? "Enter your current password." : null;
        String newErr = FormValidator.newPassword(nw, cur.isEmpty() ? null : cur);
        String confErr = conf.isEmpty() ? "Please type the new password again."
                : (!conf.equals(nw) ? "The passwords don’t match." : null);
        currentLayout.setError(curErr);
        newLayout.setError(newErr);
        confirmLayout.setError(newErr == null ? confErr : null);
        if (curErr != null || newErr != null || confErr != null) return;

        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || user.getEmail() == null) {
            toast("Your sign-in has expired. Please log in again.");
            return;
        }
        View button = findViewById(R.id.profileChangePasswordButton);
        button.setEnabled(false);

        // Firebase requires a fresh sign-in before changing a password.
        AuthCredential credential = EmailAuthProvider.getCredential(user.getEmail(), cur);
        user.reauthenticate(credential).addOnCompleteListener(auth -> {
            if (!auth.isSuccessful()) {
                button.setEnabled(true);
                if (auth.getException() instanceof FirebaseAuthInvalidCredentialsException) {
                    currentLayout.setError("That’s not your current password.");
                } else {
                    toast("Couldn't check your password: " + errorText(auth.getException()));
                }
                return;
            }
            user.updatePassword(nw).addOnCompleteListener(upd -> {
                button.setEnabled(true);
                if (!upd.isSuccessful()) {
                    if (upd.getException() instanceof FirebaseAuthWeakPasswordException) {
                        newLayout.setError(nw.length() < 6
                                ? "Firebase sign-in needs at least 6 characters. Please add more."
                                : "Firebase says this password is too weak.");
                    } else {
                        toast("Couldn't change password: " + errorText(upd.getException()));
                    }
                    return;
                }
                currentPassword.setText(""); newPassword.setText(""); confirmPassword.setText("");
                meRef.child("passwordChangedAt").setValue(ServerValue.TIMESTAMP);
                AdminLog.log(session.getUserId(), AdminLog.PASSWORD_CHANGED, "Changed password");
                toast("Password updated. Use the new password next time you sign in.");
            });
        });
    }

    // ---------------------------------------------------------------------------------------
    // Notification preferences (read by AdminActivity before it shows an alert)

    private void bindSwitch(int id, String key) {
        MaterialSwitch sw = findViewById(id);
        sw.setOnCheckedChangeListener((b, on) -> {
            if (bindingSwitches) return;
            meRef.child("settings").child(key).setValue(on)
                    .addOnFailureListener(e -> toast("Couldn't save that setting."));
        });
    }

    private void setSwitch(int id, DataSnapshot value) {
        Boolean on = value.getValue(Boolean.class);
        ((MaterialSwitch) findViewById(id)).setChecked(on == null || on); // default: on
    }

    // ---------------------------------------------------------------------------------------
    // My activity

    private void listenToActivity() {
        activityQuery = meRef.child("activity").orderByChild("timestamp").limitToLast(25);
        activityListener = new ValueEventListener() {
            @Override public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (isFinishing()) return;
                List<DataSnapshot> items = new ArrayList<>();
                for (DataSnapshot c : snapshot.getChildren()) items.add(0, c); // newest first
                renderActivity(items);
            }
            @Override public void onCancelled(@NonNull DatabaseError error) {
                toast("Couldn't load your activity: " + error.getMessage());
            }
        };
        activityQuery.addValueEventListener(activityListener);
    }

    private void renderActivity(List<DataSnapshot> items) {
        LinearLayout box = findViewById(R.id.activityContainer);
        box.removeAllViews();
        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Nothing yet. Offers you send, requests you handle and tasks you assign will appear here.");
            empty.setBackgroundResource(R.drawable.bg_admin_row);
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            empty.setTextColor(0xFF667085);
            empty.setTextSize(13);
            box.addView(empty);
            return;
        }
        long now = System.currentTimeMillis();
        for (DataSnapshot it : items) {
            String type = it.child("type").getValue(String.class);
            String text = it.child("text").getValue(String.class);
            Long ts = it.child("timestamp").getValue(Long.class);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            ImageView icon = new ImageView(this);
            int[] look = iconFor(type);
            icon.setImageResource(look[0]);
            icon.setBackgroundResource(look[1]);
            icon.setColorFilter(look[2]);
            icon.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMarginStart(dp(12));
            TextView t1 = new TextView(this);
            t1.setText(text == null ? "Activity" : text);
            t1.setTextColor(0xFF173B57);
            t1.setTextSize(14);
            TextView t2 = new TextView(this);
            t2.setText(ts == null ? "" : DateUtils.getRelativeTimeSpanString(ts, now, DateUtils.MINUTE_IN_MILLIS));
            t2.setTextColor(0xFF98A2B3);
            t2.setTextSize(12);
            col.addView(t1);
            col.addView(t2);
            row.addView(col, lp);
            box.addView(row);
        }
    }

    /** {icon, background, tint} for each kind of activity. */
    private int[] iconFor(String type) {
        if (type == null) type = "";
        switch (type) {
            case AdminLog.OFFER_SENT:       return new int[]{R.drawable.ic_admin_send, R.drawable.bg_admin_icon_navy, 0xFF173B57};
            case AdminLog.REQUEST_ARRANGED:
            case AdminLog.REQUEST_DECLINED: return new int[]{R.drawable.ic_admin_accessible, R.drawable.bg_admin_icon_amber, 0xFFB54708};
            case AdminLog.TASK_ASSIGNED:
            case AdminLog.TASK_VERIFIED:    return new int[]{R.drawable.ic_admin_tasks, R.drawable.bg_admin_icon_teal, 0xFF2D8C88};
            case AdminLog.DOCTOR_UPDATED:   return new int[]{R.drawable.ic_admin_hospital, R.drawable.bg_admin_icon_teal, 0xFF2D8C88};
            case AdminLog.PASSWORD_CHANGED: return new int[]{R.drawable.ic_admin_lock, R.drawable.bg_admin_icon_navy, 0xFF173B57};
            default:                        return new int[]{R.drawable.ic_admin_person, R.drawable.bg_admin_icon_navy, 0xFF173B57};
        }
    }

    // ---------------------------------------------------------------------------------------

    private void confirmLogout() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Log out?")
                .setMessage("You'll need your email and password to sign in again.")
                .setPositiveButton("Log out", (d, w) -> {
                    FirebaseAuth.getInstance().signOut();
                    session.logoutUser();
                    Intent i = new Intent(this, MainActivity.class);
                    i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(i);
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void setStat(int id, DataSnapshot value) {
        Long n = value.getValue(Long.class);
        ((TextView) findViewById(id)).setText(String.valueOf(n == null ? 0 : n));
    }

    private String formatDate(long millis) {
        return new SimpleDateFormat("MMM d, yyyy 'at' h:mm a", Locale.US).format(new Date(millis));
    }

    private String text(EditText e) {
        return e.getText() == null ? "" : e.getText().toString().trim();
    }

    /** Passwords are compared exactly as typed (no trimming). */
    private String raw(EditText e) {
        return e.getText() == null ? "" : e.getText().toString();
    }

    private String errorText(Exception e) {
        return e == null || e.getMessage() == null ? "unknown error" : e.getMessage();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (meRef != null && profileListener != null) meRef.removeEventListener(profileListener);
        if (activityQuery != null && activityListener != null) activityQuery.removeEventListener(activityListener);
    }
}
