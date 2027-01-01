#![cfg_attr(not(test), no_std)]
// No runtime, allocator, or third-party dependencies are needed by this bounded kernel.
#[cfg(not(test))]
unsafe extern "C" { fn abort() -> !; }
#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo<'_>) -> ! { unsafe { abort() } }

// Pure one-minute charging model, no Android or persistent state in Rust.
fn minute(minutes:i32, watts:f64, average:f64, slow:i32)->Option<(i32,f64)>{
 if !(0..=100_000).contains(&minutes)||!watts.is_finite()||watts<0.0||!average.is_finite()||slow<0{return None}
 let slow=if minutes>=15&&watts>=3.0&&average<watts*0.5{slow.saturating_add(1).min(2)}else{0};
 let weight=(1.0/(minutes+1) as f64).max(0.02);
 let learned=watts+(average-watts)*weight;
 if !learned.is_finite(){return None} Some((slow,learned))
}
// SAFETY: output pointer refers to one C stack double.
#[unsafe(no_mangle)]pub unsafe extern "C" fn charge_minute(n:i32,w:f64,a:f64,s:i32,out:*mut f64)->i32{
 if out.is_null(){return -1} match minute(n,w,a,s){Some((slow,p))=>{unsafe{*out=p};slow},None=>-1}
}
#[cfg(test)]mod tests{use super::*;
#[test]fn decisions(){assert_eq!(minute(15,10.0,4.0,1),Some((2,9.625)));assert_eq!(minute(15,10.0,5.0,1),Some((0,9.6875)));assert_eq!(minute(1,10.0,4.0,1),Some((0,7.0)));assert_eq!(minute(100000,10.0,5.0,3),Some((0,9.9)));}
#[test]fn invalid(){assert!(minute(0,0.0,f64::NAN,0).is_none());assert!(minute(-1,1.0,2.0,0).is_none());assert_eq!(minute(15,10.0,4.0,i32::MAX),Some((2,9.625)));assert!(minute(15,-1.0,1.0,0).is_none());}
}

// Complete per-sample accumulator. Return flags bit0=new epoch, bit1=finished minute.
// Time and count are kept exact integers; the output count fits exactly in a double.
fn charge_sample(now: i64, started: i64, count: i32, sum: f64, watts: f64, same_bucket: bool) -> Option<(i32, f64, i32)> {
    if now < 0 || started < 0 || count < 0 || !sum.is_finite() || !watts.is_finite() { return None; }
    let reset = !same_bucket || now < started || now - started >= 120_000;
    let (elapsed, previous_count, previous_sum) = if reset { (0,0,0.0) } else { (now-started,count,sum) };
    let next_count = previous_count.checked_add(1)?;
    let next_sum = previous_sum + watts;
    if !next_sum.is_finite() { return None; }
    let done = elapsed >= 60_000 && next_count >= 5;
    Some((i32::from(reset) | (i32::from(done) << 1), next_sum, next_count))
}
// SAFETY: output points to exactly two writable doubles on the JNI C stack.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn charge_sample_step(now: i64, started: i64, count: i32, sum: f64, watts: f64, same: i32, out: *mut f64) -> i32 {
    if out.is_null() || !(0..=1).contains(&same) { return -1; }
    match charge_sample(now,started,count,sum,watts,same==1) {
        Some((flags,total,n)) => { unsafe { *out=total; *out.add(1)=n as f64; } flags },
        None => -1,
    }
}
#[cfg(test)] mod sample_tests {
    use super::*;
    #[test] fn minute_and_reset_boundaries() {
        assert_eq!(charge_sample(60000,0,4,20.,5.,true),Some((2,25.,5)));
        assert_eq!(charge_sample(60000,0,3,15.,5.,true),Some((0,20.,4)));
        assert_eq!(charge_sample(120000,0,59,295.,6.,true),Some((1,6.,1)));
        assert_eq!(charge_sample(1,2,20,100.,6.,true),Some((1,6.,1)));
        assert_eq!(charge_sample(60000,0,20,100.,6.,false),Some((1,6.,1)));
    }
    #[test] fn malformed_and_extreme_values() {
        assert!(charge_sample(-1,0,0,0.,5.,true).is_none());
        assert!(charge_sample(0,0,i32::MAX,0.,0.,true).is_none());
        assert!(charge_sample(0,0,1,f64::MAX,f64::MAX,true).is_none());
        assert!(charge_sample(0,0,1,1.,f64::NAN,true).is_none());
        assert_eq!(charge_sample(i64::MAX,0,1,1.,2.,true),Some((1,2.,1)));
    }
}

// One raw vendor battery sample. Public Android BATTERY_STATUS_* and PLUGGED_* values
// match the Kotlin Android constants. Negative/missing sensor values retain existing rules.
fn normalize_battery(level:i32, scale:i32, ua:i32, mv:i32, temp:i32, cycles:i32, status:i32, plugged:i32) -> (i32,[f64;6]) {
    let level = if level>=0 && scale>0 {(i64::from(level)*100/i64::from(scale)).clamp(0,100) as f64} else {f64::NAN};
    let current_valid = ua != i32::MIN && i64::from(ua).abs() <= 20_000_000;
    let voltage_valid = mv > 0;
    let current=if current_valid {ua as f64/1000.0} else {f64::NAN};
    let voltage=if voltage_valid {mv as f64/1000.0} else {f64::NAN};
    let power=if current_valid&&voltage_valid {ua as f64*mv as f64/1_000_000_000.0} else {f64::NAN};
    let temperature=if temp!=i32::MIN {temp as f64/10.0} else {f64::NAN};
    let cycles=if cycles>=0 {cycles as f64} else {f64::NAN};
    let mode=match status {2=>0,3=>1,5=>2,_=>3};
    let source=if plugged==0 {0} else if plugged&4!=0 {3} else if plugged&2!=0 {2} else if plugged&1!=0 {1} else {4};
    (mode|source<<4,[level,current,voltage,power,temperature,cycles])
}
// SAFETY: C validates exactly six output doubles on stack; no stored pointers.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn normalize_battery_sample(level:i32,scale:i32,ua:i32,mv:i32,temp:i32,cycles:i32,status:i32,plugged:i32,out:*mut f64)->i32 {
    if out.is_null(){return -1;}
    let (flags,values)=normalize_battery(level,scale,ua,mv,temp,cycles,status,plugged);
    unsafe {core::slice::from_raw_parts_mut(out,6)}.copy_from_slice(&values);
    flags
}
#[cfg(test)] mod snapshot_tests {
    use super::*;
    #[test]fn normal_and_multi_source(){let (flags,v)=normalize_battery(40,100,-900000,5000,435,10,2,7);assert_eq!(flags,48);assert_eq!(v,[40.,-900.,5.,-4.5,43.5,10.]);}
    #[test]fn extreme_scale_and_missing_fields(){let(f,v)=normalize_battery(i32::MAX,1,i32::MIN,0,i32::MIN,-1,3,0);assert_eq!(f,1);assert_eq!(v[0],100.);assert!(v[1..].iter().all(|v|v.is_nan()));let(f,v)=normalize_battery(-1,0,20_000_001,5000,0,0,5,8);assert_eq!(f,66);assert!(v[0].is_nan()&&v[1].is_nan()&&v[3].is_nan());assert_eq!(v[2],5.);}
}
