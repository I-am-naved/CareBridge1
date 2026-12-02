package com.example.carebridge;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.content.Intent;
import android.util.Log;
import android.util.Patterns;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.Query;
import com.google.firebase.database.ValueEventListener;
import com.google.firebase.messaging.FirebaseMessaging;

import java.util.Locale;

public class MainActivity extends Activity {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppSettings.wrap(base));
    }

    private static final String TAG = "MainActivity";
    private static final String DATABASE_URL =
            "https://carebridge-4607d-default-rtdb.firebaseio.com";

    private EditText loginIdInput;
    private EditText passwordInput;
    private ProgressBar loginProgressBar;
    private UserSession userSession;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        userSession = new UserSession(this);

        // Keep the existing automatic navigation for an active session.
        if (userSession.isLoggedIn()) {
            if (userSession.isAdmin()) {
                openScreen(AdminActivity.class);
            } else {
                openScreen(activity_home.class);
            }
            finish();
            return;
        }

        setContentView(R.layout.activity_main);

        loginIdInput = findViewById(R.id.loginIdInput);
        passwordInput = findViewById(R.id.passwordInput);
        loginProgressBar = findViewById(R.id.loginProgressBar);

        Button submitLoginButton = findViewById(R.id.submitLoginButton);
        Button createAccountButtonMain = findViewById(R.id.createAccountButtonMain);
        TextView forgotPassword = findViewById(R.id.forgotPassword);

        submitLoginButton.setOnClickListener(view -> performLogin());
        createAccountButtonMain.setOnClickListener(
                view -> openScreen(CreateAccountActivity.class));
        forgotPassword.setOnClickListener(view -> sendPasswordReset());
    }

    private void sendPasswordReset() {
        String email = loginIdInput.getText().toString().trim();

        if (email.isEmpty()
                || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            loginIdInput.setError("Enter your account email first");
            Toast.makeText(
                    this,
                    "Enter the email address linked to your account.",
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        setLoading(true);

        FirebaseAuth.getInstance().sendPasswordResetEmail(email)
                .addOnCompleteListener(this, task -> {
                    setLoading(false);

                    if (task.isSuccessful()) {
                        Toast.makeText(
                                this,
                                "Password reset email sent. Check your inbox.",
                                Toast.LENGTH_LONG
                        ).show();
                    } else {
                        String message = task.getException() == null
                                ? "Unable to send reset email."
                                : task.getException().getMessage();

                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private DatabaseReference getUsersRef() {
        return FirebaseDatabase.getInstance(DATABASE_URL).getReference("users");
    }

    private void performLogin() {
        String loginEmail = loginIdInput.getText().toString().trim();
        String password = passwordInput.getText().toString();

        if (loginEmail.isEmpty() || password.isEmpty()) {
            Toast.makeText(
                    this,
                    getString(R.string.error_required_credentials),
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        // With the secure database rules, users must sign in using email.
        // A username lookup before authentication would require public database access.
        if (!Patterns.EMAIL_ADDRESS.matcher(loginEmail).matches()) {
            loginIdInput.setError("Please enter your account email");
            Toast.makeText(
                    this,
                    "Please sign in using your email address.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        setLoading(true);

        FirebaseAuth.getInstance()
                .signInWithEmailAndPassword(loginEmail, password)
                .addOnCompleteListener(this, task -> {
                    if (!task.isSuccessful()) {
                        setLoading(false);
                        Toast.makeText(
                                MainActivity.this,
                                getString(R.string.error_login_failed),
                                Toast.LENGTH_SHORT
                        ).show();
                        return;
                    }

                    FirebaseUser firebaseUser =
                            FirebaseAuth.getInstance().getCurrentUser();

                    if (firebaseUser == null) {
                        setLoading(false);
                        Toast.makeText(
                                MainActivity.this,
                                "Could not read your authenticated account.",
                                Toast.LENGTH_LONG
                        ).show();
                        return;
                    }

                    String authenticatedUid = firebaseUser.getUid();
                    String authenticatedEmail = firebaseUser.getEmail() != null
                            ? firebaseUser.getEmail() : loginEmail;
                    loadCareBridgeProfile(authenticatedUid, authenticatedEmail);
                });
    }

    private void loadCareBridgeProfile(String authenticatedUid, String authenticatedEmail) {
        Query profileQuery = getUsersRef()
                .orderByChild("authUid")
                .equalTo(authenticatedUid);

        profileQuery.addListenerForSingleValueEvent(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (!snapshot.exists()) {
                    // Older accounts (including admin) were saved without authUid.
                    // Find the profile by email and link it automatically.
                    linkProfileByEmail(authenticatedUid, authenticatedEmail);
                    return;
                }

                for (DataSnapshot userSnapshot : snapshot.getChildren()) {
                    User user = userSnapshot.getValue(User.class);

                    if (user != null) {
                        // Use the database key (for example, mdi) as the app's user ID.
                        String databaseUserId = userSnapshot.getKey();

                        if (databaseUserId == null || databaseUserId.trim().isEmpty()) {
                            continue;
                        }

                        // Ensure the model's ID matches the actual database key.
                        user.setUserId(databaseUserId);
                        onLoginSuccess(user);
                        return;
                    }
                }

                setLoading(false);
                FirebaseAuth.getInstance().signOut();
                Toast.makeText(
                        MainActivity.this,
                        "Your CareBridge profile could not be loaded.",
                        Toast.LENGTH_LONG
                ).show();
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {
                setLoading(false);
                Log.e(TAG, "Profile lookup failed: " + error.getMessage(),
                        error.toException());

                Toast.makeText(
                        MainActivity.this,
                        "Database permission error: " + error.getMessage(),
                        Toast.LENGTH_LONG
                ).show();
            }
        });
    }

    /**
     * Looks for a /users profile with this email. If it isn't linked to any login yet,
     * saves authUid on it and continues signing in.
     */
    private void linkProfileByEmail(String authenticatedUid, String email) {
        if (email == null || email.trim().isEmpty()) {
            failLogin("Your CareBridge profile is not linked to this login yet. "
                    + "Please contact the administrator.");
            return;
        }
        String normalized = email.trim().toLowerCase(Locale.US);
        searchProfileByEmail(normalized, authenticatedUid, email.trim(), true);
    }

    private void searchProfileByEmail(String emailToTry, String authenticatedUid,
                                      String originalEmail, boolean canRetryOriginal) {
        getUsersRef().orderByChild("email").equalTo(emailToTry)
                .addListenerForSingleValueEvent(new ValueEventListener() {
                    @Override
                    public void onDataChange(@NonNull DataSnapshot snapshot) {
                        for (DataSnapshot userSnapshot : snapshot.getChildren()) {
                            User user = userSnapshot.getValue(User.class);
                            String key = userSnapshot.getKey();
                            if (user == null || key == null) continue;

                            String existingUid = user.getAuthUid();
                            if (existingUid != null && !existingUid.isEmpty()
                                    && !existingUid.equals(authenticatedUid)) {
                                continue; // belongs to a different login
                            }
                            userSnapshot.getRef().child("authUid").setValue(authenticatedUid)
                                    .addOnCompleteListener(linkTask -> {
                                        if (!linkTask.isSuccessful()) {
                                            String why = linkTask.getException() != null
                                                    ? linkTask.getException().getMessage() : "unknown error";
                                            failLogin("Could not link your profile: " + why);
                                            return;
                                        }
                                        user.setUserId(key);
                                        user.setAuthUid(authenticatedUid);
                                        onLoginSuccess(user);
                                    });
                            return;
                        }

                        if (canRetryOriginal && !emailToTry.equals(originalEmail)) {
                            searchProfileByEmail(originalEmail, authenticatedUid, originalEmail, false);
                            return;
                        }

                        // Auto-recovery: If an admin account's database profile was accidentally deleted,
                        // recreate /users/admin so admin can log in without issues.
                        if ("admin@carebridge.com".equalsIgnoreCase(originalEmail)
                                || originalEmail.toLowerCase(Locale.US).startsWith("admin@")) {
                            restoreAdminProfile(authenticatedUid, originalEmail);
                            return;
                        }

                        failLogin("No CareBridge profile was found for " + originalEmail
                                + ". Please create an account first.");
                    }

                    @Override
                    public void onCancelled(@NonNull DatabaseError error) {
                        Log.e(TAG, "Email lookup failed: " + error.getMessage(), error.toException());
                        failLogin("Database permission error: " + error.getMessage()
                                + ". Check the Realtime Database rules.");
                    }
                });
    }

    private void restoreAdminProfile(String authenticatedUid, String email) {
        String userId = "admin";
        User adminUser = new User("Clinic Administrator", userId, email, "admin", System.currentTimeMillis());
        adminUser.setAuthUid(authenticatedUid);

        getUsersRef().child(userId).setValue(adminUser).addOnCompleteListener(task -> {
            if (task.isSuccessful()) {
                Toast.makeText(MainActivity.this,
                        "Admin profile restored! Logging in...", Toast.LENGTH_SHORT).show();
                onLoginSuccess(adminUser);
            } else {
                String why = task.getException() != null ? task.getException().getMessage() : "Unknown error";
                failLogin("Failed to restore Admin profile: " + why);
            }
        });
    }

    private void failLogin(String message) {
        setLoading(false);
        FirebaseAuth.getInstance().signOut();
        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
    }

    private void onLoginSuccess(User user) {
        setLoading(false);

        boolean isAdmin = "admin".equalsIgnoreCase(user.getRole())
                || "admin".equalsIgnoreCase(user.getUserId());
        String role = isAdmin ? "admin" : "patient";

        userSession.createLoginSession(
                user.getUserId() != null ? user.getUserId() : "",
                user.getFullName() != null ? user.getFullName() : "",
                user.getEmail() != null ? user.getEmail() : "",
                role
        );

        // Save the FCM token only for a profile that is mapped to the signed-in UID.
        // The current setup has only mapped the mdi patient profile.
        if (user.getUserId() != null
                && !"admin".equalsIgnoreCase(user.getUserId())) {
            FirebaseMessaging.getInstance().getToken()
                    .addOnCompleteListener(task -> {
                        if (task.isSuccessful() && task.getResult() != null) {
                            FirebaseHelper.getUserRef(user.getUserId())
                                    .child("fcmToken")
                                    .setValue(task.getResult());
                        }
                    });
        }

        String nameToShow = user.getFullName() != null
                && !user.getFullName().isEmpty()
                ? user.getFullName()
                : user.getUserId();

        if ("admin".equalsIgnoreCase(role)) {
            Toast.makeText(
                    MainActivity.this,
                    "Logged in as Admin (" + nameToShow + ")",
                    Toast.LENGTH_SHORT
            ).show();
            openScreen(AdminActivity.class);
        } else {
            Toast.makeText(
                    MainActivity.this,
                    "Welcome back, " + nameToShow + "!",
                    Toast.LENGTH_SHORT
            ).show();
            openScreen(activity_home.class);
        }

        finish();
    }

    private void setLoading(boolean isLoading) {
        if (loginProgressBar != null) {
            loginProgressBar.setVisibility(
                    isLoading ? View.VISIBLE : View.GONE
            );
        }

        if (loginIdInput != null) {
            loginIdInput.setEnabled(!isLoading);
        }

        if (passwordInput != null) {
            passwordInput.setEnabled(!isLoading);
        }
    }

    private void openScreen(Class<?> screen) {
        Intent intent = new Intent(this, screen);
        startActivity(intent);
    }
}
