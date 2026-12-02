package com.example.carebridge;

import java.util.ArrayList;
import java.util.List;

/** Extra patient details, saved at /users/{userId}/info. */
public class ProfileInfo {
    private String phone;
    private String dateOfBirth;
    private String emergencyName;
    private String emergencyPhone;
    private String preferredLanguage;
    private List<String> accessibilityNeeds = new ArrayList<>();
    private String notes;

    public ProfileInfo() { }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getDateOfBirth() { return dateOfBirth; }
    public void setDateOfBirth(String dateOfBirth) { this.dateOfBirth = dateOfBirth; }
    public String getEmergencyName() { return emergencyName; }
    public void setEmergencyName(String emergencyName) { this.emergencyName = emergencyName; }
    public String getEmergencyPhone() { return emergencyPhone; }
    public void setEmergencyPhone(String emergencyPhone) { this.emergencyPhone = emergencyPhone; }
    public String getPreferredLanguage() { return preferredLanguage; }
    public void setPreferredLanguage(String preferredLanguage) { this.preferredLanguage = preferredLanguage; }
    public List<String> getAccessibilityNeeds() { return accessibilityNeeds == null ? new ArrayList<>() : accessibilityNeeds; }
    public void setAccessibilityNeeds(List<String> accessibilityNeeds) { this.accessibilityNeeds = accessibilityNeeds; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    /** One-line summary for the AI assistant. */
    public String summaryForAssistant() {
        StringBuilder sb = new StringBuilder();
        if (preferredLanguage != null && !preferredLanguage.isEmpty())
            sb.append("Preferred language: ").append(preferredLanguage).append(". ");
        if (!getAccessibilityNeeds().isEmpty())
            sb.append("Saved accessibility needs: ").append(android.text.TextUtils.join(", ", getAccessibilityNeeds())).append(". ");
        if (emergencyName != null && !emergencyName.isEmpty())
            sb.append("Emergency contact on file: ").append(emergencyName).append(". ");
        if (notes != null && !notes.isEmpty())
            sb.append("Patient notes: ").append(notes).append(". ");
        return sb.toString().trim();
    }
}
