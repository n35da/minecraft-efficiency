package org.texboobcat.tessellate.compat;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

// A WeakHashMap that several regions may use, for mods whose fields have that very type, so that
// Collections.synchronizedMap does not fit (SharedCollections). Iterating is not covered.
public final class SharedWeakHashMap<K, V> extends WeakHashMap<K, V> {

    @Override
    public synchronized int size() {
        return super.size();
    }

    @Override
    public synchronized boolean isEmpty() {
        return super.isEmpty();
    }

    @Override
    public synchronized V get(Object key) {
        return super.get(key);
    }

    @Override
    public synchronized V getOrDefault(Object key, V other) {
        return super.getOrDefault(key, other);
    }

    @Override
    public synchronized boolean containsKey(Object key) {
        return super.containsKey(key);
    }

    @Override
    public synchronized V put(K key, V value) {
        return super.put(key, value);
    }

    @Override
    public synchronized V putIfAbsent(K key, V value) {
        return super.putIfAbsent(key, value);
    }

    @Override
    public synchronized void putAll(Map<? extends K, ? extends V> other) {
        super.putAll(other);
    }

    @Override
    public synchronized V remove(Object key) {
        return super.remove(key);
    }

    @Override
    public synchronized boolean remove(Object key, Object value) {
        return super.remove(key, value);
    }

    @Override
    public synchronized V replace(K key, V value) {
        return super.replace(key, value);
    }

    @Override
    public synchronized boolean replace(K key, V old, V value) {
        return super.replace(key, old, value);
    }

    @Override
    public synchronized V computeIfAbsent(K key, Function<? super K, ? extends V> make) {
        return super.computeIfAbsent(key, make);
    }

    @Override
    public synchronized V computeIfPresent(K key,
            BiFunction<? super K, ? super V, ? extends V> change) {
        return super.computeIfPresent(key, change);
    }

    @Override
    public synchronized V compute(K key, BiFunction<? super K, ? super V, ? extends V> change) {
        return super.compute(key, change);
    }

    @Override
    public synchronized V merge(K key, V value,
            BiFunction<? super V, ? super V, ? extends V> change) {
        return super.merge(key, value, change);
    }

    @Override
    public synchronized void clear() {
        super.clear();
    }
}
