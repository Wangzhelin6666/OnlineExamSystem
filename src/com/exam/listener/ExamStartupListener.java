package com.exam.listener;

import com.exam.util.AsyncTaskEngine;
import com.exam.util.Observability;
import com.exam.util.RuntimeConfig;

import javax.servlet.ServletContextEvent;
import javax.servlet.ServletContextListener;
import javax.servlet.annotation.WebListener;

/**
 * 应用启动钩子：无状态节点注册、异步队列消费线程启动、定时心跳与指标巡检。
 * 滚动重启时旧节点停止心跳后自动被判定下线，新节点注册即可接管流量。
 */
@WebListener
public class ExamStartupListener implements ServletContextListener {
    private Thread heartbeatThread;
    private volatile boolean running = true;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        Observability.getInstance().heartbeat();
        RuntimeConfig.refresh();
        AsyncTaskEngine.getInstance().start();
        heartbeatThread = new Thread(() -> {
            long lastCheck = 0;
            while (running) {
                try {
                    Thread.sleep(30_000);
                    Observability.getInstance().heartbeat();
                    long now = System.currentTimeMillis();
                    if (now - lastCheck > 120_000) {
                        lastCheck = now;
                        checkQueueBacklog();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable ignored) {
                }
            }
        }, "exam-node-heartbeat");
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
        System.out.println("[OnlineExamSystem v3] 启动完成，节点 " + Observability.nodeId()
                + "，异步队列 worker 已就绪");
    }

    private void checkQueueBacklog() {
        Object pending = AsyncTaskEngine.getInstance().stats().get("pending");
        int n = pending == null ? 0 : Integer.parseInt(pending.toString());
        if (n >= 50 && RuntimeConfig.isOn("auto_degrade")) {
            Observability.getInstance().raiseAlert("QUEUE_BACKLOG", "WARN",
                    "异步任务积压 " + n + " 条，已触发非核心功能自动降级", true);
        }
        Object poolWait = com.exam.util.DBUtil.poolStats().get("waiting");
        int w = poolWait == null ? 0 : Integer.parseInt(poolWait.toString());
        if (w >= 5 && RuntimeConfig.isOn("auto_degrade")) {
            Observability.getInstance().raiseAlert("POOL_WAIT", "CRITICAL",
                    "数据库连接池等待线程 " + w + " 个，建议扩容应用节点或启用只读分离", true);
        }
        long err = Observability.getInstance().totalErrors();
        long req = Observability.getInstance().totalRequests();
        if (req > 100 && err * 100.0 / req > 5.0) {
            Observability.getInstance().raiseAlert("ERROR_RATE", "CRITICAL",
                    "请求错误率超过 5%（" + err + "/" + req + "），建议检查依赖与降级策略", true);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        running = false;
        if (heartbeatThread != null) heartbeatThread.interrupt();
        AsyncTaskEngine.getInstance().stop();
    }
}
