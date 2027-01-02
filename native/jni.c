#include <jni.h>
#include <stdint.h>
#include <stddef.h>

extern int32_t charge_minute(int32_t,double,double,int32_t,double*);
JNIEXPORT jint JNICALL Java_dev_n2k02_chargewatt_NativeApp_chargeMinute(JNIEnv *env,jclass cls,jint n,jdouble w,jdouble a,jint slow,jdoubleArray output){
 (void)cls;if(!output||(*env)->GetArrayLength(env,output)!=1)return -1;
 jdouble value=0; jint result=charge_minute(n,w,a,slow,&value);
 if(result>=0)(*env)->SetDoubleArrayRegion(env,output,0,1,&value);
 return result;
}

extern int32_t charge_sample_step(int64_t,int64_t,int32_t,double,double,int32_t,double*);
JNIEXPORT jint JNICALL Java_dev_n2k02_chargewatt_NativeApp_chargeSample(JNIEnv *env,jclass cls,jlong now,jlong start,jint count,jdouble sum,jdouble watts,jboolean same,jdoubleArray state){
 (void)cls;if(!state||(*env)->GetArrayLength(env,state)!=2)return -1;
 jdouble result[2]={0};jint status=charge_sample_step(now,start,count,sum,watts,same?1:0,result);
 if(status>=0)(*env)->SetDoubleArrayRegion(env,state,0,2,result);
 return (*env)->ExceptionCheck(env)?-1:status;
}

extern int32_t normalize_battery_sample(int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,int32_t,double*);
JNIEXPORT jint JNICALL Java_dev_n2k02_chargewatt_NativeApp_normalizeBattery(JNIEnv *env,jclass cls,jint level,jint scale,jint ua,jint mv,jint temp,jint cycles,jint status,jint plugged,jdoubleArray out){
 (void)cls;if(!out||(*env)->GetArrayLength(env,out)!=6)return -1;
 jdouble values[6];jint result=normalize_battery_sample(level,scale,ua,mv,temp,cycles,status,plugged,values);
 if(result>=0)(*env)->SetDoubleArrayRegion(env,out,0,6,values);
 return (*env)->ExceptionCheck(env)?-1:result;
}

extern int32_t widget_visual_equivalent(double,double,double,double,double,double,double,double);
JNIEXPORT jboolean JNICALL Java_dev_n2k02_chargewatt_NativeApp_widgetEquivalent(JNIEnv *env,jclass cls,jdouble a,jdouble b,jdouble c,jdouble d,jdouble e,jdouble f,jdouble g,jdouble h){
 (void)env;(void)cls;return widget_visual_equivalent(a,b,c,d,e,f,g,h)?JNI_TRUE:JNI_FALSE;
}

extern int64_t refresh_decision(int32_t,int32_t,int32_t,int64_t,double,int32_t,int64_t,double);
extern int32_t charge_bucket(int32_t,int32_t,int32_t,int32_t),charge_insight(int32_t,double);
JNIEXPORT jlong JNICALL Java_dev_n2k02_chargewatt_NativeApp_refreshDecision(JNIEnv *env,jclass c,jint saved,jboolean automatic,jboolean saver,jlong previous,jdouble old,jint seconds,jlong current,jdouble power) {
    (void)env;(void)c;return refresh_decision(saved,automatic,saver,previous,old,seconds,current,power);
}
JNIEXPORT jint JNICALL Java_dev_n2k02_chargewatt_NativeApp_chargeBucket(JNIEnv *env,jclass c,jint mode,jint source,jint level,jboolean present) {
    (void)env;(void)c;return charge_bucket(mode,source,level,present);
}
JNIEXPORT jint JNICALL Java_dev_n2k02_chargewatt_NativeApp_chargeInsight(JNIEnv *env,jclass c,jint mode,jdouble temp) {
    (void)env;(void)c;return charge_insight(mode,temp);
}
