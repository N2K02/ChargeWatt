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

// Widget equivalence only proves reuse; Java retains formatting and exact visual authority.
// Never approximate a value near a half-rounding boundary or at a display-unit transition.
fn same_number(a:f64,b:f64,scale:f64)->bool {
    if a.is_nan()||b.is_nan(){return a.is_nan()&&b.is_nan();}
    if !a.is_finite()||!b.is_finite(){return false;}
    if a.to_bits()==b.to_bits(){return true;}
    // Preserve signs including zero (accessibility text/status and colour use actual sign).
    if a.is_sign_negative()!=b.is_sign_negative() || (a==0.)!=(b==0.) {return false;}
    fn bucket(value:f64,scale:f64)->Option<i64>{
        let v=value.abs()*scale;
        if !v.is_finite()||v>100_000_000. {return None;}
        let base=v as i64;
        let fraction=v-base as f64;
        // Much larger than IEEE multiplication/shortest-decimal representation error.
        // Conservative near every half step, including negative temperature ties.
        if (fraction-0.5).abs() <= 1e-9*(1.+v) {return None;}
        Some(base+i64::from(fraction>0.5))
    }
    match (bucket(a,scale),bucket(b,scale)){(Some(x),Some(y))=>x==y,_=>false}
}
fn current_bucket(value:f64)->i32{let v=value.abs();if v>=10000.{2}else if v>=1000.{1}else{0}}
fn power_bucket(value:f64)->i32{let v=value.abs();if v>=100.{2}else if v>=10.{1}else{0}}
fn widget_equiv(old_ma:f64,new_ma:f64,old_w:f64,new_w:f64,old_v:f64,new_v:f64,old_t:f64,new_t:f64)->bool{
    // A unit transition always changes the visible label. Reject before
    // calculating rounded buckets, voltage or temperature equivalence.
    let m=current_bucket(old_ma);
    if m!=current_bucket(new_ma){return false;}
    let w=power_bucket(old_w);
    if w!=power_bucket(new_w){return false;}
    // Signed accessibility still requires whole mA and two decimal W.
    if !same_number(old_ma,new_ma,1.)||!same_number(old_w,new_w,100.){return false;}
    // Current's alternate A text divides by 1000 before formatting, so check it separately.
    let ma_ok=match m {1=>same_number(old_ma/1000.,new_ma/1000.,100.),2=>same_number(old_ma/1000.,new_ma/1000.,10.),_=>true};
    let w_ok=match w {1=>same_number(old_w,new_w,10.),2=>same_number(old_w,new_w,1.),_=>true};
    ma_ok&&w_ok&&same_number(old_v,new_v,100.)&&same_number(old_t,new_t,1.)
}
#[unsafe(no_mangle)]pub extern "C" fn widget_visual_equivalent(a:f64,b:f64,c:f64,d:f64,e:f64,f:f64,g:f64,h:f64)->i32{
    i32::from(widget_equiv(a,b,c,d,e,f,g,h))
}
#[cfg(test)]mod widget_equivalence_tests{
    use super::*;
    fn reference_widget_equiv(old_ma:f64,new_ma:f64,old_w:f64,new_w:f64,old_v:f64,new_v:f64,old_t:f64,new_t:f64)->bool{
    // Signed accessibility uses whole mA and two decimal W regardless of the selected primary unit.
    if !same_number(old_ma,new_ma,1.)||!same_number(old_w,new_w,100.)||
       !same_number(old_v,new_v,100.)||!same_number(old_t,new_t,1.){return false;}
    let m=current_bucket(old_ma);
    let w=power_bucket(old_w);
    if m!=current_bucket(new_ma)||w!=power_bucket(new_w){return false;}
    // Current's alternate A text divides by 1000 before formatting, so check it separately.
    let ma_ok=match m {1=>same_number(old_ma/1000.,new_ma/1000.,100.),2=>same_number(old_ma/1000.,new_ma/1000.,10.),_=>true};
    let w_ok=match w {1=>same_number(old_w,new_w,10.),2=>same_number(old_w,new_w,1.),_=>true};
    ma_ok&&w_ok
}

    #[test]fn early_unit_rejection_preserves_conservative_cache_results(){
        let edges=[f64::NAN,f64::INFINITY,f64::NEG_INFINITY,-0.0,0.0,-0.001,0.001,
            -10000.,-9999.999,-1000.,-999.999,999.499,999.5,999.999,1000.,1000.001,9999.999,10000.];
        let powers=[f64::NAN,f64::INFINITY,-0.0,0.0,-10.,-9.999,9.999,10.,99.999,100.];
        for &a in &edges {for &b in &edges {for &c in &powers {for &d in &powers {
            assert_eq!(widget_equiv(a,b,c,d,5.,5.001,30.,30.01),
                reference_widget_equiv(a,b,c,d,5.,5.001,30.,30.01));
        }}}}
        let mut seed=47u64;
        for _ in 0..4096 {
            let mut values=[0.;8];
            for x in &mut values {
                seed=seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                *x=((seed>>32) as i32) as f64/100000.;
            }
            let [a,b,c,d,e,f,g,h]=values;
            assert_eq!(widget_equiv(a,b,c,d,e,f,g,h),reference_widget_equiv(a,b,c,d,e,f,g,h));
            assert_eq!(widget_equiv(a,a+0.00001,c,c+0.00001,e,e+0.00001,g,g+0.00001),
                reference_widget_equiv(a,a+0.00001,c,c+0.00001,e,e+0.00001,g,g+0.00001));
        }
    }
    #[test]fn stable_jitter_and_missing_values(){
        assert!(widget_equiv(900.,900.01,4.5,4.5001,5.,5.001,30.,30.01));
        assert!(widget_equiv(f64::NAN,f64::NAN,4.5,4.501,5.,5.001,30.,30.01));
        assert!(!widget_equiv(f64::NAN,0.,4.5,4.501,5.,5.001,30.,30.01));
        assert!(!widget_equiv(f64::INFINITY,f64::INFINITY,4.5,4.501,5.,5.001,30.,30.01));
    }
    #[test]fn formatting_sign_and_boundaries_never_suppressed(){
        for (a,b) in [(999.999,1000.),(9999.999,10000.),(-0.001,0.001),(900.49,900.5),(900.5,900.500001),(-0.,0.)] {
            assert!(!widget_equiv(a,b,4.5,4.5,5.,5.,30.,30.),"{a} {b}");
        }
        assert!(!widget_equiv(900.,900.,9.999,10.,5.,5.,30.,30.));
        assert!(!widget_equiv(900.,900.,10.049,10.051,5.,5.,30.,30.));
        assert!(!widget_equiv(900.,900.,4.5,4.5,5.004,5.005,30.,30.));
        assert!(!widget_equiv(900.,900.,4.5,4.5,5.,5.,-30.49,-30.5));
    }
}

// Policy state used by both Activity and widget. Two exact primitive words keep
// the previous sample identity/power, instead of retaining the full reading object.
// Identity -1: missing reading; otherwise mode/source/level and presence bit.
fn refresh_pace(saved:i32, automatic:bool, saver:bool, previous:i64, previous_power:f64, seconds:i32,
                current:i64,current_power:f64)->Option<(i32,i32)> {
    if saved<=0||seconds<0||previous < -1||current < -1{return None}
    if !automatic{return Some((saved,saved))}
    if saver{return Some((saved.max(10),saved))}
    let steady=previous>=0&&previous==current&&
        (current&1==0 || (previous_power-current_power).abs()<=0.2f64.max(previous_power.abs()*0.05));
    let next=if steady{seconds.max(saved).saturating_mul(2).min(saved.max(5))}else{saved};
    Some((next,next))
}
#[unsafe(no_mangle)]
pub extern "C" fn refresh_decision(saved:i32,automatic:i32,saver:i32,previous:i64,previous_power:f64,seconds:i32,
    current:i64,current_power:f64)->i64 {
    if !(0..=1).contains(&automatic)||!(0..=1).contains(&saver){return -1}
    match refresh_pace(saved,automatic==1,saver==1,previous,previous_power,seconds,current,current_power) {
        Some((next,state))=>(i64::from(state)<<32)|i64::from(next),None=>-1
    }
}
#[unsafe(no_mangle)]
pub extern "C" fn charge_bucket(mode:i32,source:i32,level:i32,present:i32)->i32 {
    if present!=1||mode!=0||!(1..=3).contains(&source){return -1}
    (source-1)*3+if level<50{0}else if level<80{1}else{2}
}
#[unsafe(no_mangle)]
pub extern "C" fn charge_insight(mode:i32,temp:f64)->i32 {
    if temp>=42.0{if mode==0{1}else{2}}else{0}
}
#[cfg(test)]
mod policy_tests{
    use super::*;
    #[test] fn refresh_boundaries(){
        assert_eq!(refresh_pace(1,true,false,-1,0.0,0,1,10.0),Some((1,1)));
        assert_eq!(refresh_pace(1,true,false,1,10.0,1,1,10.5),Some((2,2)));
        assert_eq!(refresh_pace(1,true,false,1,10.0,2,1,10.51),Some((1,1)));
        assert_eq!(refresh_pace(1,true,false,0,0.0,4,0,0.0),Some((5,5)));
        assert_eq!(refresh_pace(1,true,false,1,f64::NAN,4,1,f64::NAN),Some((1,1)));
        assert_eq!(refresh_pace(1,true,true,1,10.0,4,1,10.0),Some((10,1)));
        assert_eq!(refresh_pace(1,false,true,1,10.0,4,1,10.0),Some((1,1)));
        assert_eq!(refresh_pace(i32::MAX,true,false,0,0.0,i32::MAX,0,0.0),Some((i32::MAX,i32::MAX)));
        assert_eq!(refresh_pace(0,true,false,0,0.0,0,0,0.0),None);
    }
    #[test] fn classify(){
        assert_eq!(charge_bucket(0,1,49,1),0);
        assert_eq!(charge_bucket(0,2,50,1),4);
        assert_eq!(charge_bucket(0,3,80,1),8);
        assert_eq!(charge_bucket(1,3,80,1),-1);
        assert_eq!(charge_bucket(0,1,0,0),-1);
        assert_eq!(charge_insight(0,42.0),1);
        assert_eq!(charge_insight(1,42.0),2);
        assert_eq!(charge_insight(0,f64::NAN),0);
    }
}
