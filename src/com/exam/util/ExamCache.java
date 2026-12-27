package com.exam.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 热点数据多级缓存（进程内 L1 + 可插拔分布式缓存适配层抽象）。
 * 面向开考瞬间试卷、题库与考生资格的高频读取，避免缓存击穿打穿数据库。
 * 说明：单机教学版使用进程内缓存模拟；生产环境可将 put/get 替换为 Redis/CDN 客户端。
 */
public final class ExamCache {
    private static final ExamCache INSTANCE = new ExamCache();

    private static final class Entry {
        final Object value;
        final long expireAt;
        long lastAccess;
        Entry(Object value, long expireAt) {
            this.value = value;
            this.expireAt = expireAt;
            this.lastAccess = System.currentTimeMillis();
        }
    }

    private final ConcurrentHashMap<String, Entry> l1 = new ConcurrentHashMap<>();
    private final int maxEntries;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();
    private final AtomicLong puts = new AtomicLong();
    private volatile long lastWarmup = 0L;

    private ExamCache() {
        this.maxEntries = Integer.parseInt(System.getProperty("exam.cache.max", "2000"));
    }

    public static ExamCache getInstance() { return INSTANCE; }

    @SuppressWarnings("unchecked")
    public <T> T get(String key) {
        if (!enabled()) return null;
        Entry e = l1.get(key);
        if (e == null) { misses.incrementAndGet(); return null; }
        if (System.currentTimeMillis() > e.expireAt) {
            l1.remove(key);
            misses.incrementAndGet();
            return null;
        }
        e.lastAccess = System.currentTimeMillis();
        hits.incrementAndGet();
        return (T) e.value;
    }

    public void put(String key, Object value, long ttlMs) {
        if (!enabled() || value == null) return;
        if (l1.size() >= maxEntries && !l1.containsKey(key)) evictOne();
        l1.put(key, new Entry(value, System.currentTimeMillis() + Math.max(1000L, ttlMs)));
        puts.incrementAndGet();
    }

    public void put(String key, Object value) {
        put(key, value, 120_000L);
    }

    public void invalidate(String key) { l1.remove(key); }

    public void invalidatePrefix(String prefix) {
        List<String> keys = new ArrayList<>();
        for (String k : l1.keySet()) if (k.startsWith(prefix)) keys.add(k);
        for (String k : keys) l1.remove(k);
    }

    public void clear() { l1.clear(); }

    public void markWarmup() { lastWarmup = System.currentTimeMillis(); }

    private void evictOne() {
        String oldestKey = null;
        long oldest = Long.MAX_VALUE;
        for (Map.Entry<String, Entry> en : l1.entrySet()) {
            if (en.getValue().lastAccess < oldest) {
                oldest = en.getValue().lastAccess;
                oldestKey = en.getKey();
            }
        }
        if (oldestKey != null && l1.remove(oldestKey) != null) evictions.incrementAndGet();
    }

    private boolean enabled() {
        return !"0".equals(RuntimeConfig.get("cache_enabled", "1"));
    }

    public Map<String, Object> stats() {
        long h = hits.get(), m = misses.get();
        Map<String, Object> m2 = new LinkedHashMap<>();
        m2.put("enabled", enabled());
        m2.put("size", l1.size());
        m2.put("maxEntries", maxEntries);
        m2.put("hits", h);
        m2.put("misses", m);
        m2.put("hitRate", h + m == 0 ? 0 : Math.round(h * 10000.0 / (h + m)) / 100.0);
        m2.put("evictions", evictions.get());
        m2.put("puts", puts.get());
        m2.put("lastWarmup", lastWarmup == 0 ? null : new java.util.Date(lastWarmup));
        return m2;
    }
}
