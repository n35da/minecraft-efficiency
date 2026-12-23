package org.texboobcat.tessellate.region;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A WeakHashMap whose single-key operations hold one lock, for a mod's static map that entities
 * in several regions change at once. Even {@code get} changes a WeakHashMap (it expunges cleared
 * keys), so reads lock too. Iteration is not covered; the mods it stands in for do not iterate.
 */
public final class SynchronizedWeakHashMap<K, V> extends WeakHashMap<K, V> {

    @Override
    public synchronized V get(Object key) {
        return super.get(key);
    }

    @Override
    public synchronized V put(K key, V value) {
        return super.put(key, value);
    }

    @Override
    public synchronized V remove(Object key) {
        return super.remove(key);
    }

    @Override
    public synchronized boolean containsKey(Object key) {
        return super.containsKey(key);
    }

    @Override
    public synchronized V getOrDefault(Object key, V defaultValue) {
        return super.getOrDefault(key, defaultValue);
    }

    @Override
    public synchronized V putIfAbsent(K key, V value) {
        return super.putIfAbsent(key, value);
    }

    @Override
    public synchronized V computeIfAbsent(K key, Function<? super K, ? extends V> function) {
        return super.computeIfAbsent(key, function);
    }

    @Override
    public synchronized V compute(K key, BiFunction<? super K, ? super V, ? extends V> function) {
        return super.compute(key, function);
    }

    @Override
    public synchronized V merge(K key, V value,
                                BiFunction<? super V, ? super V, ? extends V> function) {
        return super.merge(key, value, function);
    }

    @Override
    public synchronized void putAll(Map<? extends K, ? extends V> map) {
        super.putAll(map);
    }

    @Override
    public synchronized int size() {
        return super.size();
    }

    @Override
    public synchronized boolean isEmpty() {
        return super.isEmpty();
    }

    @Override
    public synchronized void clear() {
        super.clear();
    }
}
