//! Bounded LRU cache with byte accounting.
//!
//! The cache is intentionally single-threaded and allocation-light: it is
//! owned by one worker (Rust) or one coroutine (Kotlin) at a time. Callers wrap
//! it in a lock/actor when shared. Values carry an explicit weight so that a
//! few large media objects cannot silently exhaust the heap.

use std::collections::HashMap;
use std::hash::Hash;

struct Entry<V> {
    value: V,
    weight: usize,
    /// Logical tick of last use; larger is more recent.
    stamp: u64,
}

/// A capacity-bounded cache evicting the least recently used entry.
///
/// Both an entry count and a total weight limit are enforced. `weight` must be
/// the estimated retained size of a value in bytes (or any consistent unit).
pub struct ByteLruCache<K, V> {
    entries: HashMap<K, Entry<V>>,
    capacity: usize,
    max_weight: usize,
    current_weight: usize,
    tick: u64,
    evictions: u64,
}

impl<K: Eq + Hash + Clone, V> ByteLruCache<K, V> {
    /// `capacity` is the maximum number of entries, `max_weight` the maximum
    /// sum of entry weights. A value heavier than `max_weight` is rejected.
    pub fn new(capacity: usize, max_weight: usize) -> Self {
        Self {
            entries: HashMap::with_capacity(capacity.min(1024)),
            capacity,
            max_weight,
            current_weight: 0,
            tick: 0,
            evictions: 0,
        }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn weight(&self) -> usize {
        self.current_weight
    }

    pub fn evictions(&self) -> u64 {
        self.evictions
    }

    pub fn get(&mut self, key: &K) -> Option<&V> {
        self.tick += 1;
        let tick = self.tick;
        let entry = self.entries.get_mut(key)?;
        entry.stamp = tick;
        Some(&entry.value)
    }

    pub fn peek(&self, key: &K) -> Option<&V> {
        self.entries.get(key).map(|e| &e.value)
    }

    /// Inserts a value. Returns `false` (and stores nothing) when the single
    /// value exceeds the total weight budget.
    pub fn insert(&mut self, key: K, value: V, weight: usize) -> bool {
        if weight > self.max_weight {
            return false;
        }
        if let Some(previous) = self.entries.remove(&key) {
            // Replacement is not an eviction: the key stays resident.
            self.current_weight = self.current_weight.saturating_sub(previous.weight);
        }
        while !self.can_fit(weight) {
            if !self.evict_one() {
                return false;
            }
        }
        self.tick += 1;
        self.entries.insert(
            key,
            Entry {
                value,
                weight,
                stamp: self.tick,
            },
        );
        self.current_weight += weight;
        true
    }

    pub fn remove(&mut self, key: &K) -> Option<V> {
        let entry = self.entries.remove(key)?;
        self.current_weight = self.current_weight.saturating_sub(entry.weight);
        Some(entry.value)
    }

    /// Drops every entry. Used when Android reports memory pressure or when the
    /// app moves to `IDLE`. Explicit clearing is not counted as an eviction.
    pub fn clear(&mut self) {
        self.entries.clear();
        self.current_weight = 0;
    }

    fn can_fit(&self, weight: usize) -> bool {
        self.entries.len() < self.capacity
            && self.current_weight.saturating_add(weight) <= self.max_weight
    }

    fn evict_one(&mut self) -> bool {
        let victim = self
            .entries
            .iter()
            .min_by_key(|(_, entry)| entry.stamp)
            .map(|(key, _)| key.clone());
        match victim {
            Some(key) => {
                if let Some(entry) = self.entries.remove(&key) {
                    self.current_weight = self.current_weight.saturating_sub(entry.weight);
                    self.evictions += 1;
                }
                true
            }
            None => false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn evicts_least_recently_used() {
        let mut cache = ByteLruCache::new(2, 100);
        assert!(cache.insert("a", 1, 10));
        assert!(cache.insert("b", 2, 10));
        // Touch "a" so "b" becomes the eviction candidate.
        assert_eq!(cache.get(&"a"), Some(&1));
        assert!(cache.insert("c", 3, 10));
        assert!(cache.peek(&"a").is_some());
        assert!(cache.peek(&"b").is_none());
        assert_eq!(cache.len(), 2);
        assert_eq!(cache.weight(), 20);
    }

    #[test]
    fn enforces_weight_budget() {
        let mut cache = ByteLruCache::new(10, 25);
        assert!(cache.insert("a", 1, 10));
        assert!(cache.insert("b", 2, 10));
        assert!(cache.insert("c", 3, 10));
        assert_eq!(cache.len(), 2);
        assert_eq!(cache.weight(), 20);
        assert!(!cache.insert("huge", 4, 26));
        assert!(cache.peek(&"huge").is_none());
    }

    #[test]
    fn replacing_key_updates_weight() {
        let mut cache = ByteLruCache::new(4, 100);
        assert!(cache.insert("a", vec![0u8; 4], 4));
        assert!(cache.insert("a", vec![0u8; 8], 8));
        assert_eq!(cache.len(), 1);
        assert_eq!(cache.weight(), 8);
    }

    #[test]
    fn clear_releases_accounting() {
        let mut cache = ByteLruCache::new(4, 100);
        assert!(cache.insert("a", 1, 10));
        cache.clear();
        assert!(cache.is_empty());
        assert_eq!(cache.weight(), 0);
    }
}
