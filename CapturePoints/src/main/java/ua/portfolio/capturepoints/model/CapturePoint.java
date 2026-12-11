package ua.portfolio.capturepoints.model;

/**
 * Represents a capture point in a world with position, radius, capture timer, and state.
 * Stores worldName as String to stay safe if worlds are unloaded or reloaded.
 */
public class CapturePoint {

    public enum CaptureState {
        UNCONTESTED,
        NEUTRALIZING,
        CONTESTED
    }

    private final String name;
    private final String worldName;
    private final double x;
    private final double y;
    private final double z;
    private double radius;
    private int captureTimeSeconds;

    private String ownerTeam;
    private String capturingTeam;
    private double progress;
    private CaptureState state;

    // Transient transition trackers (never serialized)
    private transient CaptureState lastAnnouncedState;
    private transient String lastAnnouncedTeam;

    public CapturePoint(
            String name,
            String worldName,
            double x,
            double y,
            double z,
            double radius,
            int captureTimeSeconds
    ) {
        this(name, worldName, x, y, z, radius, captureTimeSeconds, null, null, 0.0, CaptureState.UNCONTESTED);
    }

    public CapturePoint(
            String name,
            String worldName,
            double x,
            double y,
            double z,
            double radius,
            int captureTimeSeconds,
            String ownerTeam,
            String capturingTeam,
            double progress,
            CaptureState state
    ) {
        this.name = name;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
        this.radius = radius > 0.0 && Double.isFinite(radius) ? radius : 1.0;
        this.captureTimeSeconds = Math.max(1, captureTimeSeconds);
        this.ownerTeam = ownerTeam;
        this.capturingTeam = capturingTeam;
        this.progress = clampProgress(progress);
        this.state = state == null ? CaptureState.UNCONTESTED : state;
        resetAnnouncementTrackers();
    }

    private static double clampProgress(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    public void resetAnnouncementTrackers() {
        this.lastAnnouncedState = this.state == null ? CaptureState.UNCONTESTED : this.state;
        this.lastAnnouncedTeam = this.ownerTeam != null ? this.ownerTeam : this.capturingTeam;
    }

    public String getName() {
        return name;
    }

    public String getWorldName() {
        return worldName;
    }

    public double getX() {
        return x;
    }

    public double getY() {
        return y;
    }

    public double getZ() {
        return z;
    }

    public double getRadius() {
        return radius;
    }

    public void setRadius(double radius) {
        if (radius > 0.0 && Double.isFinite(radius)) {
            this.radius = radius;
        }
    }

    public int getCaptureTimeSeconds() {
        return captureTimeSeconds;
    }

    public void setCaptureTimeSeconds(int captureTimeSeconds) {
        this.captureTimeSeconds = Math.max(1, captureTimeSeconds);
    }

    public String getOwnerTeam() {
        return ownerTeam;
    }

    public void setOwnerTeam(String ownerTeam) {
        this.ownerTeam = ownerTeam;
    }

    public String getCapturingTeam() {
        return capturingTeam;
    }

    public void setCapturingTeam(String capturingTeam) {
        this.capturingTeam = capturingTeam;
    }

    public double getProgress() {
        return progress;
    }

    public void setProgress(double progress) {
        this.progress = clampProgress(progress);
    }

    public CaptureState getState() {
        return state;
    }

    public void setState(CaptureState state) {
        this.state = state == null ? CaptureState.UNCONTESTED : state;
    }

    public CaptureState getLastAnnouncedState() {
        return lastAnnouncedState;
    }

    public void setLastAnnouncedState(CaptureState lastAnnouncedState) {
        this.lastAnnouncedState = lastAnnouncedState;
    }

    public String getLastAnnouncedTeam() {
        return lastAnnouncedTeam;
    }

    public void setLastAnnouncedTeam(String lastAnnouncedTeam) {
        this.lastAnnouncedTeam = lastAnnouncedTeam;
    }
}
