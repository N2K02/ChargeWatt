package dev.n2k02.chargewatt.nativeverify;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.util.Log;

/** Isolated test APK: no product classes, libraries or third-party runner. */
public final class NativeProbe extends Instrumentation {
    private Bundle args;
    private static final String TARGET="dev.n2k02.chargewatt";
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments); args=arguments; start();
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try {
            Context target=getTargetContext();
            check(TARGET.equals(target.getPackageName()),"target package");
            check(!target.getPackageName().equals(getContext().getPackageName()),"separate probe");
            check(!target.getApplicationInfo().sourceDir.equals(getContext().getApplicationInfo().sourceDir),"separate APKs");
            check((target.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE)==0,"minified nondebuggable target");
            PackageInfo info=target.getPackageManager().getPackageInfo(TARGET,0);
            check(info.versionName.equals(args.getString("expectedVersionName")),"target version name");
            check(Long.toString(info.getLongVersionCode()).equals(args.getString("expectedVersionCode")),"target version code");
            ClassLoader loader=target.getClassLoader();
            Class<?> bridge=Class.forName(TARGET+".NativeApp",true,loader);
            check(bridge.getClassLoader()==loader,"target classloader");
            check(bridge.getField("AVAILABLE").getBoolean(null),"actual native library unavailable");
            verify(bridge);
            // The new updater depends on regular NetworkCore. Exercise the actual
            // target classloader's native planner rather than a Kotlin fallback.
            Class<?> core=Class.forName("dev.n2k02.networkcore.RustCore",true,loader);
            check(core.getClassLoader()==loader,"NetworkCore target classloader");
            Object singleton=core.getField("INSTANCE").get(null);
            check(Boolean.TRUE.equals(core.getMethod("getAvailable").invoke(singleton)),"NetworkCore native unavailable");
            long[] plan=(long[])core.getMethod("plan",long.class,int.class,long.class).invoke(null,11L,3,1L);
            check(java.util.Arrays.equals(plan,new long[]{0L,4L,4L,8L,8L,11L}),"NetworkCore actual native range planner");
            Log.i("N2K02-NativeSmoke","Verified transitive NetworkCore native planner");
            Log.i("N2K02-NativeSmoke","Native kernel loaded and validated");
            result.putString("stream","\nNATIVE_ASSERTIONS_PASSED\n");
            finish(Activity.RESULT_OK,result);
        } catch(Throwable failure){
            Log.e("N2K02-NativeSmoke","Native smoke failed",failure);
            result.putString("stream",Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private static void verify(Class<?> bridge) throws Exception {
        double[] result=new double[1];
        java.lang.reflect.Method m=bridge.getMethod("chargeMinute",int.class,double.class,double.class,int.class,double[].class);
        check(((Integer)m.invoke(null,15,10.0,4.0,1,result))==2&&result[0]==9.625,"charging minute");
        check(((Integer)m.invoke(null,1,0.0,Double.NaN,0,result))==-1,"nonfinite input");
        double[] capped=new double[1];
        java.lang.reflect.Method learner=bridge.getMethod("chargeMinute",int.class,double.class,double.class,int.class,double[].class);
        check(((Integer)learner.invoke(null,15,10.0,4.0,Integer.MAX_VALUE,capped))==2,"bounded slow-warning evidence");
        java.lang.reflect.Method sample=bridge.getMethod("chargeSample",long.class,long.class,int.class,double.class,double.class,boolean.class,double[].class);
        double[] state=new double[2];
        check(((Integer)sample.invoke(null,60000L,0L,4,20.0,5.0,true,state))==2 && state[0]==25.0 && state[1]==5.0,"completed minute accumulation");
        check(((Integer)sample.invoke(null,120000L,0L,59,295.0,6.0,true,state))==1 && state[0]==6.0 && state[1]==1.0,"paused minute reset");
        check(((Integer)sample.invoke(null,0L,0L,Integer.MAX_VALUE,1.0,2.0,true,state))==-1,"overflowed sample count rejected");
        java.lang.reflect.Method snapshot=bridge.getMethod("normalizeBattery",int.class,int.class,int.class,int.class,int.class,int.class,int.class,int.class,double[].class);
        double[] normalized=new double[6];
        check(((Integer)snapshot.invoke(null,40,100,-900000,5000,435,10,2,7,normalized))==48 && java.util.Arrays.equals(normalized,new double[]{40,-900,5,-4.5,43.5,10}),"actual native battery snapshot normalization");
        check(((Integer)snapshot.invoke(null,Integer.MAX_VALUE,1,Integer.MIN_VALUE,0,Integer.MIN_VALUE,-1,3,0,normalized))==1 && normalized[0]==100 && Double.isNaN(normalized[1]) && Double.isNaN(normalized[3]),"overflow and missing fields");
    }
}
