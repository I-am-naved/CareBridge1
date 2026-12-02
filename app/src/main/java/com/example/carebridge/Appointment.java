package com.example.carebridge;

public class Appointment {
    private String id;
    private String userId;
    private String providerName;
    private String department;
    private String location;
    private String date;
    private String time;
    private String status; // e.g. "Confirmed", "Available", "Completed"
    private String notes;
    private long timestamp;      // when the record was created / booked (NOT the visit time)
    private long appointmentAt;  // the actual visit time in epoch millis (0 if unknown)
    private String address;      // street address of the clinic (optional)

    public Appointment() {
        // Default constructor required for Firebase DataSnapshot.getValue(Appointment.class)
    }

    public Appointment(String id, String userId, String providerName, String department, String location, String date, String time, String status, String notes, long timestamp) {
        this.id = id;
        this.userId = userId;
        this.providerName = providerName;
        this.department = department;
        this.location = location;
        this.date = date;
        this.time = time;
        this.status = status;
        this.notes = notes;
        this.timestamp = timestamp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getProviderName() { return providerName; }
    public void setProviderName(String providerName) { this.providerName = providerName; }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public String getDate() { return date; }
    public void setDate(String date) { this.date = date; }

    public String getTime() { return time; }
    public void setTime(String time) { this.time = time; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }

    public long getAppointmentAt() { return appointmentAt; }
    public void setAppointmentAt(long appointmentAt) { this.appointmentAt = appointmentAt; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    /** Best text to put on a map: the street address if set, else the location label. */
    public String mapAddress() {
        if (address != null && !address.trim().isEmpty()) return address;
        return location;
    }
}
