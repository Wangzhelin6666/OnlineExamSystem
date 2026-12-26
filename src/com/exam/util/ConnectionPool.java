package com.exam.util;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 轻量 JDBC 连接池：复用物理连接，避免每个请求重复 TCP 三次握手与 MySQL 认证。
 * 特性：空闲连接保活校验、连接归还自动重置 autoCommit、超时等待、池状态监控。
 * 通过动态代理拦截 close()，使业务代码无需改动即可享受连接复用。
 */
public final class ConnectionPool {
    private static final ConnectionPool INSTANCE = new ConnectionPool();

    private final String url;
    private final String user;
    private final String password;
    private final int maxSize;
    private final int minIdle;
    private final long borrowTimeoutMs;
    private final LinkedBlockingQueue<PooledConn> idle = new LinkedBlockingQueue<>();
    private final AtomicInteger created = new AtomicInteger();
    private final AtomicInteger borrowed = new AtomicInteger();
    private final AtomicInteger waitCount = new AtomicInteger();

    private ConnectionPool() {
        this.url = DBUtil.getUrl();
        this.user = DBUtil.getUser();
        this.password = DBUtil.getPassword();
        this.maxSize = Integer.parseInt(System.getProperty("exam.pool.max", "20"));
        this.minIdle = Integer.parseInt(System.getProperty("exam.pool.min", "3"));
        this.borrowTimeoutMs = 10_000L;
        warmUp();
    }

    public static ConnectionPool getInstance() {
        return INSTANCE;
    }

    private void warmUp() {
        for (int i = 0; i < minIdle; i++) {
            try {
                idle.offer(createPooled());
            } catch (SQLException e) {
                System.err.println("[ConnectionPool] 预热连接失败: " + e.getMessage());
                break;
            }
        }
    }

    private PooledConn createPooled() throws SQLException {
        Connection physical = DriverManager.getConnection(url, user, password);
        physical.setAutoCommit(true);
        created.incrementAndGet();
        return new PooledConn(physical);
    }

    public Connection borrow() throws SQLException {
        long deadline = System.currentTimeMillis() + borrowTimeoutMs;
        while (true) {
            PooledConn pc = idle.poll();
            if (pc != null) {
                if (isAlive(pc.physical)) {
                    pc.returned.set(false);
                    pc.reset();
                    borrowed.incrementAndGet();
                    return pc.proxy;
                }
                created.decrementAndGet();
                closePhysical(pc.physical);
            }
            synchronized (this) {
                if (created.get() < maxSize) {
                    PooledConn fresh = createPooled();
                    borrowed.incrementAndGet();
                    return fresh.proxy;
                }
            }
            long wait = deadline - System.currentTimeMillis();
            if (wait <= 0) throw new SQLException("数据库连接池获取连接超时（max=" + maxSize + "）");
            waitCount.incrementAndGet();
            try {
                idle.poll(Math.min(wait, 500), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("等待数据库连接被中断");
            } finally {
                waitCount.decrementAndGet();
            }
        }
    }

    private boolean isAlive(Connection c) {
        try {
            return !c.isClosed() && c.isValid(2);
        } catch (Exception e) {
            return false;
        }
    }

    private void release(PooledConn pc) {
        if (!pc.returned.compareAndSet(false, true)) return;
        borrowed.decrementAndGet();
        try {
            pc.reset();
        } catch (SQLException e) {
            created.decrementAndGet();
            closePhysical(pc.physical);
            return;
        }
        idle.offer(pc);
    }

    private void closePhysical(Connection c) {
        try { c.close(); } catch (Exception ignored) {}
    }

    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("maxSize", maxSize);
        m.put("created", created.get());
        m.put("borrowed", borrowed.get());
        m.put("idle", idle.size());
        m.put("waiting", waitCount.get());
        return m;
    }

    private final class PooledConn {
        final Connection physical;
        final Connection proxy;
        final AtomicBoolean returned = new AtomicBoolean();

        PooledConn(final Connection physical) {
            this.physical = physical;
            this.proxy = (Connection) Proxy.newProxyInstance(
                    ConnectionPool.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object obj, Method method, Object[] args) throws Throwable {
                            String name = method.getName();
                            if ("close".equals(name) && (args == null || args.length == 0)) {
                                release(PooledConn.this);
                                return null;
                            }
                            if ("isClosed".equals(name)) {
                                return returned.get() || physical.isClosed();
                            }
                            if ("unwrap".equals(name) && args != null && args.length == 1
                                    && args[0] instanceof Class && ((Class<?>) args[0]).isInstance(physical)) {
                                return physical;
                            }
                            if ("isWrapperFor".equals(name) && args != null && args.length == 1
                                    && args[0] instanceof Class) {
                                return ((Class<?>) args[0]).isInstance(physical);
                            }
                            try {
                                return method.invoke(physical, args);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                        }
                    });
        }

        void reset() throws SQLException {
            if (!physical.getAutoCommit()) {
                try { physical.rollback(); } catch (SQLException ignored) {}
                physical.setAutoCommit(true);
            }
            physical.clearWarnings();
        }
    }
}
