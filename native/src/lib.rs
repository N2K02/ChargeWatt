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
