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
