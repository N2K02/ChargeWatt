package dev.n2k02.chargewatt;

/** Optional native implementation; callers retain their checked Kotlin fallback. */
public final class NativeApp {
    private NativeApp() {}
    public static final boolean AVAILABLE;
    static { boolean ok; try { System.loadLibrary("n2k02_app_native"); ok = true; }
        catch (LinkageError | SecurityException e) { ok = false; } AVAILABLE = ok; }
    public static native int normalizeBattery(int level, int scale, int currentUa, int voltageMv, int tempTenths, int cycles, int status, int plugged, double[] output);
    public static native int chargeSample(long now, long started, int count, double sum, double watts, boolean sameBucket, double[] state);
    public static native int chargeMinute(int minutes, double watts, double average, int slow, double[] learned);
}
