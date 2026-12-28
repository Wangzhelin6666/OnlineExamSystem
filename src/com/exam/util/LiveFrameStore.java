package com.exam.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 屏幕共享实时帧内存缓冲（仅用于实时预览，不写数据库、不落磁盘）。
 * 学生端授权共享后高频上报最新帧，老师端随时拉取当前帧形成近似实时的画面；
 * 只有老师端主动点击「抓拍」时，才把画面写入 exam_monitor_capture 留痕。
 * WebRTC 直连可用时，本缓冲作为自动降级通道；不可用时作为主实时通道。
 */
public final class LiveFrameStore {
    private static final long TTL_MS = 20000L;
    private static final int MAX_ENTRIES = 120;
    private static final Map<String, Frame> STORE = new ConcurrentHashMap<>();

    private LiveFrameStore() {}

    public static final class Frame {
        public final byte[] jpeg;
        public final long version;
        public final long updatedAt;

        Frame(byte[] jpeg, long version, long updatedAt) {
            this.jpeg = jpeg;
            this.version = version;
            this.updatedAt = updatedAt;
        }
    }

    private static String key(int examId, int studentId) {
        return examId + ":" + studentId;
    }

    public static void update(int examId, int studentId, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        if (STORE.size() >= MAX_ENTRIES) evictExpired();
        long now = System.currentTimeMillis();
        STORE.put(key(examId, studentId), new Frame(jpeg, now, now));
    }

    public static Frame get(int examId, int studentId) {
        Frame f = STORE.get(key(examId, studentId));
        if (f == null) return null;
        if (System.currentTimeMillis() - f.updatedAt > TTL_MS) {
            STORE.remove(key(examId, studentId), f);
            return null;
        }
        return f;
    }

    /** 供 overview 判断实时画面是否活跃，不传输图片本身 */
    public static long version(int examId, int studentId) {
        Frame f = get(examId, studentId);
        return f == null ? 0L : f.version;
    }

    public static void clear(int examId, int studentId) {
        STORE.remove(key(examId, studentId));
    }

    private static void evictExpired() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Frame> e : STORE.entrySet()) {
            if (now - e.getValue().updatedAt > TTL_MS) STORE.remove(e.getKey(), e.getValue());
        }
        if (STORE.size() >= MAX_ENTRIES) STORE.clear();
    }
}
