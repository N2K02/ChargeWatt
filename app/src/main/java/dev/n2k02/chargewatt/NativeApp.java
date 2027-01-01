package dev.n2k02.chargewatt;

/** Optional native implementation; callers retain their checked Kotlin fallback. */
public final class NativeApp {
    private NativeApp() {}
    public static final boolean AVAILABLE;
    static { boolean ok; try { System.loadLibrary("n2k02_app_native"); ok = true; }
        catch (LinkageError | SecurityException e) { ok = false; } AVAILABLE = ok; }
    /** Conservative visual-equivalence gate for all rendered numeric and accessibility fields. */
    public static native boolean widgetEquivalent(double oldMa, double newMa, double oldW, double newW,
        double oldV, double newV, double oldTemp, double newTemp);
    public static native int normalizeBattery(int level, int scale, int currentUa, int voltageMv, int tempTenths, int cycles, int status, int plugged, double[] output);
    public static native int chargeSample(long now, long started, int count, double sum, double watts, boolean sameBucket, double[] state);
    public static native int chargeMinute(int minutes, double watts, double average, int slow, double[] learned);
    public static native long refreshDecision(int saved, boolean automatic, boolean saver, long previous, double oldPower, int seconds, long current, double power);
    public static native int chargeBucket(int mode, int source, int level, boolean present);
    public static native int chargeInsight(int mode, double temp);
}
