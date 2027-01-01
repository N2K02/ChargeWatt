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
