//! Where the replayer's worker runs, and with it every thread it starts: Linux hands a thread's CPUs down to its
//! children, so the pipeline compiles (`metal2vulkan-pipelines`, which the worker's draws start) get them too.
//!
//! With `HV_AFFINITY=5` the guest's CPUs are held to every core but the slowest kind (hamachi-engine,
//! android/host/adpf.c). They keep those cores busy, and the kernel then leaves a compile, a new thread it knows
//! nothing of, on a slow core (Snapdragon 870: a Cortex-A55, about a quarter of an A77). A pipeline that is not ready
//! 4.5 s after its command buffer's commit has its draws dropped, and CoreAnimation keeps the layer it drew once
//! without them. The bound itself has to stay: macOS ends a GPU task that takes 10 s. So the compiles share the
//! guest's cores instead.

/// The cores faster than the slowest kind, from each one's highest clock (kHz, 0: unknown); none where there are not
/// two of them (one kind of core, or clocks that cannot be read).
fn faster(max_khz: &[u64]) -> Vec<usize> {
    let Some(low) = max_khz.iter().copied().filter(|&f| f > 0).min() else { return Vec::new() };
    let big: Vec<usize> = (0..max_khz.len()).filter(|&c| max_khz[c] > low).collect();
    if big.len() < 2 { Vec::new() } else { big }
}

/// Holds the calling thread to the guest's cores, where the guest is held to them; the message for the log.
#[cfg(any(target_os = "android", target_os = "linux"))]
pub fn follow_guest() -> Option<String> {
    if std::env::var("HV_AFFINITY").ok()?.trim() != "5" {
        return None;
    }
    let n = (unsafe { libc::sysconf(libc::_SC_NPROCESSORS_CONF) }).clamp(1, 64) as usize;
    let clocks: Vec<u64> = (0..n)
        .map(|c| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{c}/cpufreq/cpuinfo_max_freq")).ok().and_then(|s| s.trim().parse().ok()).unwrap_or(0))
        .collect();
    let big = faster(&clocks);
    if big.is_empty() {
        return Some("the GPU's threads run anywhere (no faster cores found)".into());
    }
    let mut set: libc::cpu_set_t = unsafe { std::mem::zeroed() };
    for &c in &big {
        unsafe { libc::CPU_SET(c, &mut set) };
    }
    let refused = unsafe { libc::sched_setaffinity(0, std::mem::size_of::<libc::cpu_set_t>(), &set) } != 0;
    Some(format!("the GPU's worker and pipeline compiles run on cores {big:?}{}", if refused { ": refused, so anywhere" } else { "" }))
}

#[cfg(not(any(target_os = "android", target_os = "linux")))]
pub fn follow_guest() -> Option<String> {
    None
}

#[cfg(test)]
mod tests {
    use super::faster;

    #[test]
    fn the_slowest_kind_is_left_out() {
        // Snapdragon 870: four A55, three A77, one faster A77.
        assert_eq!(faster(&[1804800, 1804800, 1804800, 1804800, 2419200, 2419200, 2419200, 3187200]), [4, 5, 6, 7]);
        // Two kinds, the big ones first.
        assert_eq!(faster(&[3000000, 3000000, 2000000]), [0, 1]);
    }

    #[test]
    fn anywhere_when_unsure() {
        assert!(faster(&[]).is_empty());
        assert!(faster(&[0, 0, 0, 0]).is_empty());
        assert!(faster(&[2000000; 8]).is_empty());
        assert!(faster(&[2000000, 3000000]).is_empty()); // one core alone would hold everything up
        assert_eq!(faster(&[0, 1800000, 2400000, 2400000]), [2, 3]); // unknown: not counted, not used
    }

    /// What the worker relies on: a thread started by a held thread is held too.
    #[test]
    #[cfg(target_os = "linux")]
    fn children_inherit() {
        fn mine() -> Vec<usize> {
            let mut s: libc::cpu_set_t = unsafe { std::mem::zeroed() };
            unsafe { libc::sched_getaffinity(0, std::mem::size_of::<libc::cpu_set_t>(), &mut s) };
            (0..64).filter(|&c| unsafe { libc::CPU_ISSET(c, &s) }).collect()
        }
        std::thread::spawn(|| {
            let one = mine()[0];
            let mut s: libc::cpu_set_t = unsafe { std::mem::zeroed() };
            unsafe { libc::CPU_SET(one, &mut s) };
            assert_eq!(unsafe { libc::sched_setaffinity(0, std::mem::size_of::<libc::cpu_set_t>(), &s) }, 0);
            assert_eq!(std::thread::spawn(mine).join().unwrap(), [one]);
        })
        .join()
        .unwrap();
    }
}
