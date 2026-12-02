package com.example.carebridge;

/**
 * A patient's request for support at an appointment (wheelchair access, interpreter,
 * transport help, ...). Saved in two places so both sides can read it:
 *   /accommodation_requests/{id}                         (admin list)
 *   /users/{userId}/accommodation_requests/{id}          (patient's own copy)
 */
public class AccommodationRequest {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_ARRANGED = "ARRANGED";
    public static final String STATUS_DECLINED = "DECLINED";

    /** Types shown to the patient. Keep short: they're read aloud by the assistant. */
    public static final String[] TYPES = {
            "Wheelchair or mobility access",
            "Interpreter (spoken language)",
            "Sign language interpreter",
            "Transportation help",
            "Hearing support",
            "Vision support",
            "Quiet or private waiting area",
            "Caregiver or support person",
            "Extra time for the visit",
            "Other"
    };

    private String id;
    private String userId;
    private String patientName;
    private String type;
    private String details;
    private String appointmentId;
    private String appointmentSummary;
    private String status;
    private String adminNote;
    private String source;     // "assistant" or "appointments"
    private long createdAt;
    private long updatedAt;

    public AccommodationRequest() { }

    public AccommodationRequest(String id, String userId, String patientName, String type, String details,
                                String appointmentId, String appointmentSummary, String source, long createdAt) {
        this.id = id;
        this.userId = userId;
        this.patientName = patientName;
        this.type = type;
        this.details = details;
        this.appointmentId = appointmentId;
        this.appointmentSummary = appointmentSummary;
        this.source = source;
        this.status = STATUS_PENDING;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    /** Guesses the request type from free text such as "I need a wheelchair". */
    public static String guessType(String text) {
        if (text == null) return null;
        String t = text.toLowerCase(java.util.Locale.US);
        if (t.contains("sign language") || t.contains("asl")) return TYPES[2];
        if (t.contains("interpret") || t.contains("translator") || t.contains("translate")) return TYPES[1];
        if (t.contains("wheelchair") || t.contains("walker") || t.contains("mobility") || t.contains("ramp")
                || t.contains("elevator") || t.contains("can't walk") || t.contains("cannot walk")) return TYPES[0];
        if (t.contains("ride") || t.contains("transport") || t.contains("taxi") || t.contains("bus")
                || t.contains("drive me") || t.contains("pick me up")) return TYPES[3];
        if (t.contains("hearing") || t.contains("deaf")) return TYPES[4];
        if (t.contains("vision") || t.contains("blind") || t.contains("can't see") || t.contains("large print")) return TYPES[5];
        if (t.contains("quiet") || t.contains("anxiety") || t.contains("private room") || t.contains("sensory")) return TYPES[6];
        if (t.contains("caregiver") || t.contains("companion") || t.contains("bring someone") || t.contains("support person")) return TYPES[7];
        if (t.contains("extra time") || t.contains("more time") || t.contains("longer appointment")) return TYPES[8];
        return null;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getPatientName() { return patientName; }
    public void setPatientName(String patientName) { this.patientName = patientName; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
    public String getAppointmentId() { return appointmentId; }
    public void setAppointmentId(String appointmentId) { this.appointmentId = appointmentId; }
    public String getAppointmentSummary() { return appointmentSummary; }
    public void setAppointmentSummary(String appointmentSummary) { this.appointmentSummary = appointmentSummary; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getAdminNote() { return adminNote; }
    public void setAdminNote(String adminNote) { this.adminNote = adminNote; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
}
