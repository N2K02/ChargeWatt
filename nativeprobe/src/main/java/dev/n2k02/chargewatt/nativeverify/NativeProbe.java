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
            // Actual new updater JNI from the minified target APK, never the fixture.
            Class<?> scanner=Class.forName("dev.n2k02.updater.NativeMetadataScanner",true,loader);
            check(scanner.getClassLoader()==loader,"Updater target classloader");
            java.lang.reflect.Method scan=scanner.getDeclaredMethod("nativeScan",String.class,int.class,java.nio.ByteBuffer.class);
            scan.setAccessible(true);
            java.nio.ByteBuffer offsets=java.nio.ByteBuffer.allocateDirect(800).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            check(((Integer)scan.invoke(null,"{}",0,offsets))==0,"Rust updater object scan");
            String feed="[{},1,{\"x\":2}]";
            check(((Integer)scan.invoke(null,feed,1,offsets))==2
                && offsets.getInt(0)==1 && offsets.getInt(4)==3
                && feed.substring(offsets.getInt(8),offsets.getInt(12)).equals("{\"x\":2}"),
                "Rust updater array offsets");
            check(((Integer)scan.invoke(null,"[{}",1,offsets))==-1,"Rust updater malformed scan");
            Log.i("N2K02-NativeSmoke","Verified transitive Updater native metadata object/array/rejection");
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
        java.lang.reflect.Method pace=bridge.getMethod("refreshDecision",int.class,boolean.class,boolean.class,long.class,double.class,int.class,long.class,double.class);
        long pair=(Long)pace.invoke(null,1,true,false,1L,10.0,1,1L,10.5);
        check((pair >>> 32)==2&&(int)pair==2,"native adaptive refresh");
        pair=(Long)pace.invoke(null,1,true,true,1L,10.0,4,1L,10.0);
        check((pair >>> 32)==1&&(int)pair==10,"native saver refresh");
        check(((Integer)bridge.getMethod("chargeBucket",int.class,int.class,int.class,boolean.class).invoke(null,0,3,80,true))==8,"native charger bucket");
        check(((Integer)bridge.getMethod("chargeInsight",int.class,double.class).invoke(null,0,42.0))==1,"native thermal insight");
        java.lang.reflect.Method sample=bridge.getMethod("chargeSample",long.class,long.class,int.class,double.class,double.class,boolean.class,double[].class);
        double[] state=new double[2];
        check(((Integer)sample.invoke(null,60000L,0L,4,20.0,5.0,true,state))==2 && state[0]==25.0 && state[1]==5.0,"completed minute accumulation");
        check(((Integer)sample.invoke(null,120000L,0L,59,295.0,6.0,true,state))==1 && state[0]==6.0 && state[1]==1.0,"paused minute reset");
        check(((Integer)sample.invoke(null,0L,0L,Integer.MAX_VALUE,1.0,2.0,true,state))==-1,"overflowed sample count rejected");
        java.lang.reflect.Method visual=bridge.getMethod("widgetEquivalent",double.class,double.class,double.class,double.class,double.class,double.class,double.class,double.class);
        check((Boolean)visual.invoke(null,900.0,900.01,4.5,4.5001,5.0,5.001,30.0,30.01),"native stable visual equivalence");
        check(!(Boolean)visual.invoke(null,999.99,1000.0,4.5,4.5,5.0,5.0,30.0,30.0),"native unit transition must render");
        check(!(Boolean)visual.invoke(null,-.001,.001,4.5,4.5,5.0,5.0,30.0,30.0),"native sign change must render");
        java.lang.reflect.Method snapshot=bridge.getMethod("normalizeBattery",int.class,int.class,int.class,int.class,int.class,int.class,int.class,int.class,double[].class);
        double[] normalized=new double[6];
        check(((Integer)snapshot.invoke(null,40,100,-900000,5000,435,10,2,7,normalized))==48 && java.util.Arrays.equals(normalized,new double[]{40,-900,5,-4.5,43.5,10}),"actual native battery snapshot normalization");
        check(((Integer)snapshot.invoke(null,Integer.MAX_VALUE,1,Integer.MIN_VALUE,0,Integer.MIN_VALUE,-1,3,0,normalized))==1 && normalized[0]==100 && Double.isNaN(normalized[1]) && Double.isNaN(normalized[3]),"overflow and missing fields");
    }
}
