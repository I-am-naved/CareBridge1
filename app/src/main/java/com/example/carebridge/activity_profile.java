package com.example.carebridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.google.firebase.auth.FirebaseAuth;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class activity_profile extends Activity {

    private static final int PICK_IMAGE = 1;
    private static final int TAKE_PHOTO = 2;
    private static final String[] LANGUAGES = {"English", "French", "Punjabi", "Mandarin", "Cantonese",
            "Hindi", "Bengali", "Arabic", "Spanish", "Tagalog", "Korean", "Vietnamese", "Farsi", "Other"};

    private UserSession userSession;
    private ImageView profileImage;
    private TextView profileAvatar;
    private TextView profileName;
    private boolean hasPhoto = false;
    private Uri cameraUri;
    private ProfileInfo info = new ProfileInfo();

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_profile);

        userSession = new UserSession(this);
        profileAvatar = findViewById(R.id.profileAvatar);
        profileImage = findViewById(R.id.profileImage);
        profileName = findViewById(R.id.profileName);
        TextView profileEmail = findViewById(R.id.profileEmail);

        String fullName = userSession.getFullName().isEmpty() ? userSession.getUserId() : userSession.getFullName();
        profileName.setText(fullName);
        profileAvatar.setText(getInitials(fullName));
        profileEmail.setText(userSession.getEmail().isEmpty()
                ? "@" + userSession.getUserId()
                : userSession.getEmail() + "  ·  @" + userSession.getUserId());

        findViewById(R.id.backButton).setOnClickListener(v -> finish());
        findViewById(R.id.avatarContainer).setOnClickListener(v -> showPhotoOptions());
        Button edit = findViewById(R.id.editProfileButton);
        edit.setOnClickListener(v -> showEditNameDialog());
        findViewById(R.id.menuMyInfo).setOnClickListener(v -> showMyInfoDialog());
        findViewById(R.id.infoCard).setOnClickListener(v -> showMyInfoDialog());
        findViewById(R.id.menuNotifications).setOnClickListener(v -> showNotificationSettings());
        findViewById(R.id.menuPreferences).setOnClickListener(v -> showPreferences());
        findViewById(R.id.menuHelp).setOnClickListener(v -> showHelp());
        findViewById(R.id.logoutButton).setOnClickListener(v -> confirmLogout());

        updatePreferencesSummary();
        if (userSession.isLoggedIn()) {
            loadProfileImage();
            loadInfo();
        }
    }

    // =======================================================================================
    // Photo

    private void showPhotoOptions() {
        List<String> options = new ArrayList<>(Arrays.asList("📷  Take a photo", "🖼️  Choose from gallery"));
        if (hasPhoto) options.add("🗑️  Remove photo");
        new AlertDialog.Builder(this)
                .setTitle("Profile photo")
                .setItems(options.toArray(new String[0]), (d, which) -> {
                    if (which == 0) takePhoto();
                    else if (which == 1) pickFromGallery();
                    else removePhoto();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void takePhoto() {
        try {
            File dir = new File(getCacheDir(), "photos");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, "profile_capture.jpg");
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, TAKE_PHOTO);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No camera app found on this device.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't open the camera.", Toast.LENGTH_LONG).show();
        }
    }

    private void pickFromGallery() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI), PICK_IMAGE);
        } catch (ActivityNotFoundException e) {
            Intent alt = new Intent(Intent.ACTION_GET_CONTENT);
            alt.setType("image/*");
            startActivityForResult(alt, PICK_IMAGE);
        }
    }

    private void removePhoto() {
        FirebaseHelper.getUserRef(userSession.getUserId()).child("profilePicture").removeValue()
                .addOnCompleteListener(t -> {
                    if (t.isSuccessful()) {
                        hasPhoto = false;
                        profileImage.setVisibility(View.GONE);
                        profileAvatar.setVisibility(View.VISIBLE);
                        Toast.makeText(this, "Photo removed.", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Couldn't remove photo.", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        Uri uri = null;
        if (requestCode == PICK_IMAGE && data != null) uri = data.getData();
        if (requestCode == TAKE_PHOTO) uri = cameraUri;
        if (uri == null) return;

        Bitmap square = loadSquareBitmap(uri, 400);
        if (square == null) {
            Toast.makeText(this, "Couldn't read that image. Please try another photo.", Toast.LENGTH_LONG).show();
            return;
        }
        showPhoto(square);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        square.compress(Bitmap.CompressFormat.JPEG, 80, out);
        String base64 = Base64.encodeToString(out.toByteArray(), Base64.DEFAULT);
        FirebaseHelper.getUserRef(userSession.getUserId()).child("profilePicture").setValue(base64)
                .addOnCompleteListener(t -> Toast.makeText(this,
                        t.isSuccessful() ? "Photo saved." : "Couldn't save the photo.", Toast.LENGTH_SHORT).show());
    }

    /** Decodes without running out of memory, fixes rotation, crops to a centred square. */
    @Nullable
    private Bitmap loadSquareBitmap(Uri uri, int size) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= size && bounds.outHeight / (sample * 2) >= size) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;

            int rotation = 0;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    int o = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                    if (o == ExifInterface.ORIENTATION_ROTATE_90) rotation = 90;
                    else if (o == ExifInterface.ORIENTATION_ROTATE_180) rotation = 180;
                    else if (o == ExifInterface.ORIENTATION_ROTATE_270) rotation = 270;
                }
            } catch (Exception ignored) { }

            int side = Math.min(bmp.getWidth(), bmp.getHeight());
            int x = (bmp.getWidth() - side) / 2, y = (bmp.getHeight() - side) / 2;
            Matrix m = new Matrix();
            float scale = (float) size / side;
            m.postScale(scale, scale);
            if (rotation != 0) m.postRotate(rotation);
            return Bitmap.createBitmap(bmp, x, y, side, side, m, true);
        } catch (Exception e) {
            return null;
        }
    }

    private void loadProfileImage() {
        FirebaseHelper.getUserRef(userSession.getUserId()).child("profilePicture").get()
                .addOnSuccessListener(snap -> {
                    Bitmap bmp = AppSettings.decodePhoto(snap.getValue(String.class));
                    if (bmp != null) showPhoto(bmp);
                });
    }

    private void showPhoto(Bitmap bmp) {
        hasPhoto = true;
        profileImage.setImageBitmap(bmp);
        profileImage.setVisibility(View.VISIBLE);
        profileAvatar.setVisibility(View.GONE);
    }

    // =======================================================================================
    // My information

    private void loadInfo() {
        FirebaseHelper.getUserRef(userSession.getUserId()).child("info").get().addOnSuccessListener(snap -> {
            ProfileInfo loaded = null;
            try { loaded = snap.getValue(ProfileInfo.class); } catch (Exception ignored) { }
            if (loaded != null) info = loaded;
            renderInfo();
        });
    }

    private void renderInfo() {
        setInfo(R.id.infoPhone, info.getPhone(), "Not added");
        setInfo(R.id.infoDob, info.getDateOfBirth(), "Not added");
        String emergency = info.getEmergencyName() == null ? "" : info.getEmergencyName();
        if (info.getEmergencyPhone() != null && !info.getEmergencyPhone().isEmpty()) {
            emergency += (emergency.isEmpty() ? "" : " · ") + info.getEmergencyPhone();
        }
        setInfo(R.id.infoEmergency, emergency, "Not added");
        setInfo(R.id.infoLanguage, info.getPreferredLanguage(), "Not added");
        setInfo(R.id.infoNeeds, info.getAccessibilityNeeds().isEmpty() ? null
                : android.text.TextUtils.join("\n", info.getAccessibilityNeeds()), "None saved");
    }

    private void setInfo(int id, @Nullable String value, String empty) {
        TextView tv = findViewById(id);
        boolean has = value != null && !value.trim().isEmpty();
        tv.setText(has ? value : empty);
        tv.setTextColor(has ? 0xFF1F2937 : 0xFF94A3B8);
    }

    private void showMyInfoDialog() {
        View form = LayoutInflater.from(this).inflate(R.layout.dialog_my_info, null);
        EditText phone = form.findViewById(R.id.etPhone);
        TextView dob = form.findViewById(R.id.tvDob);
        EditText eName = form.findViewById(R.id.etEmergencyName);
        EditText ePhone = form.findViewById(R.id.etEmergencyPhone);
        Spinner language = form.findViewById(R.id.spinnerLanguage);
        TextView needs = form.findViewById(R.id.tvNeeds);
        EditText notes = form.findViewById(R.id.etNotes);

        phone.setText(info.getPhone());
        dob.setText(info.getDateOfBirth());
        eName.setText(info.getEmergencyName());
        ePhone.setText(info.getEmergencyPhone());
        notes.setText(info.getNotes());

        ArrayAdapter<String> langAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, LANGUAGES);
        langAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        language.setAdapter(langAdapter);
        int langIndex = Arrays.asList(LANGUAGES).indexOf(info.getPreferredLanguage() == null ? "English" : info.getPreferredLanguage());
        language.setSelection(Math.max(0, langIndex));

        dob.setOnClickListener(v -> {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.YEAR, -40);
            DatePickerDialog dp = new DatePickerDialog(this, (view, y, m, d) -> {
                Calendar picked = Calendar.getInstance();
                picked.set(y, m, d);
                dob.setText(new SimpleDateFormat("MMMM d, yyyy", Locale.US).format(picked.getTime()));
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
            dp.getDatePicker().setMaxDate(System.currentTimeMillis());
            dp.show();
        });

        List<String> chosenNeeds = new ArrayList<>(info.getAccessibilityNeeds());
        Runnable showNeeds = () -> needs.setText(chosenNeeds.isEmpty() ? "" : android.text.TextUtils.join(", ", chosenNeeds));
        showNeeds.run();
        needs.setOnClickListener(v -> {
            String[] types = AccommodationRequest.TYPES;
            boolean[] checked = new boolean[types.length];
            for (int i = 0; i < types.length; i++) checked[i] = chosenNeeds.contains(types[i]);
            new AlertDialog.Builder(this)
                    .setTitle("Accessibility needs")
                    .setMultiChoiceItems(types, checked, (d, which, isChecked) -> checked[which] = isChecked)
                    .setPositiveButton("Done", (d, w) -> {
                        chosenNeeds.clear();
                        for (int i = 0; i < types.length; i++) if (checked[i]) chosenNeeds.add(types[i]);
                        showNeeds.run();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        // Length limits, and each field's error disappears as soon as it is edited.
        FormValidator.limit(phone, FormValidator.PHONE_MAX);
        FormValidator.limit(eName, FormValidator.NAME_MAX);
        FormValidator.limit(ePhone, FormValidator.PHONE_MAX);
        FormValidator.limit(notes, FormValidator.NOTES_MAX);
        FormValidator.clearErrorOnEdit(phone, () -> phone.setError(null));
        FormValidator.clearErrorOnEdit(eName, () -> eName.setError(null));
        FormValidator.clearErrorOnEdit(ePhone, () -> ePhone.setError(null));
        FormValidator.clearErrorOnEdit(notes, () -> notes.setError(null));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("My information")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null) // handled below so the form stays open on errors
                .create();
        dialog.setOnShowListener(x -> dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String myPhone = FormValidator.clean(phone.getText().toString());
            String dobText = FormValidator.clean(dob.getText().toString());
            String contactName = FormValidator.clean(eName.getText().toString());
            String contactPhone = FormValidator.clean(ePhone.getText().toString());
            String noteText = notes.getText().toString().trim();

            String phoneErr = FormValidator.phone(myPhone, false);
            String dobErr = FormValidator.dateOfBirth(dobText);
            String nameErr = contactName.isEmpty() ? null : FormValidator.name(contactName, "a name");
            String cPhoneErr = FormValidator.phone(contactPhone, false);
            // An emergency contact needs both a name and a number.
            if (nameErr == null && cPhoneErr == null) {
                if (!contactName.isEmpty() && contactPhone.isEmpty()) cPhoneErr = "Add a phone number for " + contactName + ".";
                else if (contactName.isEmpty() && !contactPhone.isEmpty()) nameErr = "Who should we call at this number?";
                else if (!contactPhone.isEmpty() && FormValidator.digits(contactPhone).equals(FormValidator.digits(myPhone)))
                    cPhoneErr = "Use someone else’s number, not your own.";
            }
            String notesErr = noteText.length() > FormValidator.NOTES_MAX
                    ? "Please keep notes under " + FormValidator.NOTES_MAX + " characters." : null;

            phone.setError(phoneErr);
            eName.setError(nameErr);
            ePhone.setError(cPhoneErr);
            notes.setError(notesErr);
            if (dobErr != null) Toast.makeText(this, dobErr, Toast.LENGTH_LONG).show();
            if (phoneErr != null) { phone.requestFocus(); return; }
            if (dobErr != null) return;
            if (nameErr != null) { eName.requestFocus(); return; }
            if (cPhoneErr != null) { ePhone.requestFocus(); return; }
            if (notesErr != null) { notes.requestFocus(); return; }

            ProfileInfo updated = new ProfileInfo();
            updated.setPhone(myPhone);
            updated.setDateOfBirth(dobText);
            updated.setEmergencyName(contactName);
            updated.setEmergencyPhone(contactPhone);
            updated.setPreferredLanguage((String) language.getSelectedItem());
            updated.setAccessibilityNeeds(new ArrayList<>(chosenNeeds));
            updated.setNotes(noteText);
            v.setEnabled(false);
            FirebaseHelper.getUserRef(userSession.getUserId()).child("info").setValue(updated)
                    .addOnCompleteListener(t -> {
                        v.setEnabled(true);
                        if (t.isSuccessful()) {
                            info = updated;
                            renderInfo();
                            dialog.dismiss();
                            Toast.makeText(this, "Your information is saved.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(this, "Couldn't save. Please try again.", Toast.LENGTH_LONG).show();
                        }
                    });
        }));
        dialog.show();
    }

    // =======================================================================================
    // Settings

    private void showNotificationSettings() {
        String[] labels = {"New appointment offers", "Care task updates", "Accommodation updates", "Other messages from my care team"};
        String[] keys = {AppSettings.KEY_NOTIFY_OFFERS, AppSettings.KEY_NOTIFY_TASKS,
                AppSettings.KEY_NOTIFY_ACCOMMODATIONS, AppSettings.KEY_NOTIFY_GENERAL};
        boolean[] checked = new boolean[keys.length];
        for (int i = 0; i < keys.length; i++) checked[i] = AppSettings.isEnabled(this, keys[i]);
        new AlertDialog.Builder(this)
                .setTitle("Notify me about")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Save", (d, w) -> {
                    for (int i = 0; i < keys.length; i++) AppSettings.setEnabled(this, keys[i], checked[i]);
                    Toast.makeText(this, "Notification settings saved.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPreferences() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24);
        form.setPadding(pad, dp(8), pad, 0);

        form.addView(sectionLabel("Text size"));
        RadioGroup sizes = new RadioGroup(this);
        float current = AppSettings.textScale(this);
        for (int i = 0; i < AppSettings.TEXT_SCALES.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(AppSettings.TEXT_SCALE_LABELS[i]);
            rb.setTextSize(15 * AppSettings.TEXT_SCALES[i]);
            rb.setTag(AppSettings.TEXT_SCALES[i]);
            sizes.addView(rb);
            if (Math.abs(current - AppSettings.TEXT_SCALES[i]) < 0.01f) sizes.check(rb.getId());
        }
        form.addView(sizes);

        form.addView(sectionLabel("Voice assistant"));
        CheckBox speak = new CheckBox(this);
        speak.setText("Read answers out loud");
        speak.setChecked(AppSettings.speakAnswers(this));
        form.addView(speak);
        CheckBox slow = new CheckBox(this);
        slow.setText("Speak more slowly");
        slow.setChecked(AppSettings.speechRate(this) < 0.9f);
        form.addView(slow);

        new AlertDialog.Builder(this)
                .setTitle("App preferences")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    AppSettings.setSpeakAnswers(this, speak.isChecked());
                    AppSettings.setSpeechRate(this, slow.isChecked() ? 0.8f : 0.95f);
                    View chosen = sizes.findViewById(sizes.getCheckedRadioButtonId());
                    float scale = chosen != null && chosen.getTag() instanceof Float ? (Float) chosen.getTag() : current;
                    updatePreferencesSummary();
                    if (Math.abs(scale - current) > 0.01f) {
                        AppSettings.setTextScale(this, scale);
                        recreate();   // redraw with the new text size
                    } else {
                        Toast.makeText(this, "Preferences saved.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void updatePreferencesSummary() {
        TextView summary = findViewById(R.id.preferencesSummary);
        if (summary == null) return;
        float scale = AppSettings.textScale(this);
        String size = AppSettings.TEXT_SCALE_LABELS[0];
        for (int i = 0; i < AppSettings.TEXT_SCALES.length; i++) {
            if (Math.abs(scale - AppSettings.TEXT_SCALES[i]) < 0.01f) size = AppSettings.TEXT_SCALE_LABELS[i];
        }
        summary.setText("Text: " + size + " · Voice " + (AppSettings.speakAnswers(this) ? "on" : "off"));
    }

    private void showHelp() {
        String[] items = {"✨  Ask the CareBridge assistant", "📖  How to use the app",
                "♿  Request an accommodation", "🚨  Emergency: call 911"};
        new AlertDialog.Builder(this)
                .setTitle("Help & support")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            startActivity(new Intent(this, VoiceAssistantActivity.class));
                            break;
                        case 1:
                            new AlertDialog.Builder(this)
                                    .setTitle("How to use CareBridge")
                                    .setMessage(AssistantContextBuilder.APP_GUIDE
                                            .replace("HOW THE CAREBRIDGE APP WORKS (use this to help the patient find their way):\n", "")
                                            .replace("- ", "• "))
                                    .setPositiveButton("Got it", null)
                                    .show();
                            break;
                        case 2:
                            new AccommodationDialog(this, userSession.getUserId(), userSession.getFullName(),
                                    null, null, null).show();
                            break;
                        case 3:
                            startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:911")));
                            break;
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // =======================================================================================
    // Name & sign out

    private void showEditNameDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Full name");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setText(userSession.getFullName());
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        FormValidator.limit(input, FormValidator.NAME_MAX);
        FormValidator.clearErrorOnEdit(input, () -> input.setError(null));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Your name")
                .setView(wrap)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null) // handled below so the dialog stays open on errors
                .create();
        dialog.setOnShowListener(x -> dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newName = FormValidator.clean(input.getText().toString());
            String err = FormValidator.name(newName, "your name");
            if (err != null) { input.setError(err); input.requestFocus(); return; }
            if (newName.equals(FormValidator.clean(userSession.getFullName()))) { dialog.dismiss(); return; }
            v.setEnabled(false);
            FirebaseHelper.getUserRef(userSession.getUserId()).child("fullName").setValue(newName)
                    .addOnCompleteListener(task -> {
                        v.setEnabled(true);
                        if (task.isSuccessful()) {
                            userSession.createLoginSession(userSession.getUserId(), newName,
                                    userSession.getEmail(), userSession.getRole());
                            profileName.setText(newName);
                            profileAvatar.setText(getInitials(newName));
                            dialog.dismiss();
                            Toast.makeText(this, "Name updated.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(this, "Could not update your name.", Toast.LENGTH_LONG).show();
                        }
                    });
        }));
        dialog.show();
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("Sign out?")
                .setMessage("You'll need your email and password to sign in again.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Sign out", (d, w) -> {
                    FirebaseAuth.getInstance().signOut();
                    userSession.logoutUser();
                    Intent intent = new Intent(this, MainActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                })
                .show();
    }

    // =======================================================================================

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF2D8C88);
        tv.setTextSize(13);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(0, dp(14), 0, dp(4));
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private String getInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "ME";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2) return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.getDefault());
        return parts[0].length() >= 2 ? parts[0].substring(0, 2).toUpperCase(Locale.getDefault())
                : parts[0].toUpperCase(Locale.getDefault());
    }
}
