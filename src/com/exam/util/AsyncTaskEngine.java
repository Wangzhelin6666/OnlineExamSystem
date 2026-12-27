package com.exam.util;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 持久化异步任务引擎（削峰填谷）：
 * 将考前预热、资格生成、考后判分通知、成绩同步、历史归档等非实时链路与答题主链路解耦。
 * 任务落库保证进程重启不丢；幂等键防重复入队；失败自动重试并产生告警。
 * 说明：单机教学版以内嵌工作线程模拟消息队列消费者；生产环境可替换为 Kafka/RocketMQ。
 */
public final class AsyncTaskEngine {
    private static final AsyncTaskEngine INSTANCE = new AsyncTaskEngine();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong totalWaitMs = new AtomicLong();
    private Thread worker;

    private AsyncTaskEngine() {}

    public static AsyncTaskEngine getInstance() { return INSTANCE; }

    public void start() {
        if (!running.compareAndSet(false, true)) return;
        worker = new Thread(this::loop, "exam-async-worker");
        worker.setDaemon(true);
        worker.start();
    }

    public void stop() {
        running.set(false);
        if (worker != null) worker.interrupt();
    }

    /** 入队（幂等）：返回 true 表示新任务入队成功 */
    public boolean enqueue(String type, Integer examId, Integer studentId, String payload, String idempotencyKey) {
        if ("0".equals(RuntimeConfig.get("async_queue_enabled", "1"))) return false;
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "INSERT IGNORE INTO exam_async_task(task_type,exam_id,student_id,payload,status,idempotency_key) "
                    + "VALUES(?,?,?,?,0,?)");
            pst.setString(1, type);
            pst.setObject(2, examId);
            pst.setObject(3, studentId);
            pst.setString(4, payload);
            pst.setString(5, idempotencyKey);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            System.err.println("[AsyncTaskEngine] 入队失败: " + e.getMessage());
            return false;
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private void loop() {
        while (running.get()) {
            try {
                Map<String, Object> task = claimNext();
                if (task == null) {
                    Thread.sleep(600);
                    continue;
                }
                long begin = System.currentTimeMillis();
                long wait = begin - ((java.util.Date) task.get("create_time")).getTime();
                totalWaitMs.addAndGet(Math.max(0, wait));
                try {
                    execute(task);
                    finish(((Number) task.get("id")).longValue(), 2, null);
                    processed.incrementAndGet();
                } catch (Exception e) {
                    int retry = ((Number) task.get("retry_count")).intValue() + 1;
                    int max = ((Number) task.get("max_retry")).intValue();
                    if (retry < max) {
                        resetForRetry(((Number) task.get("id")).longValue(), retry, e.getMessage());
                    } else {
                        finish(((Number) task.get("id")).longValue(), 3, e.getMessage());
                        failed.incrementAndGet();
                        Observability.getInstance().raiseAlert("QUEUE_FAILED", "WARN",
                                "异步任务 " + task.get("task_type") + " 重试耗尽: " + e.getMessage(),
                                RuntimeConfig.isOn("auto_degrade"));
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                System.err.println("[AsyncTaskEngine] 循环异常: " + t.getMessage());
                try { Thread.sleep(1500); } catch (InterruptedException ignored) { break; }
            }
        }
    }

    private synchronized Map<String, Object> claimNext() {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT id,task_type,exam_id,student_id,payload,retry_count,max_retry,create_time "
                    + "FROM exam_async_task WHERE status=0 ORDER BY id LIMIT 1");
            rs = pst.executeQuery();
            if (!rs.next()) return null;
            Map<String, Object> task = new LinkedHashMap<>();
            long id = rs.getLong("id");
            task.put("id", id);
            task.put("task_type", rs.getString("task_type"));
            task.put("exam_id", rs.getObject("exam_id"));
            task.put("student_id", rs.getObject("student_id"));
            task.put("payload", rs.getString("payload"));
            task.put("retry_count", rs.getInt("retry_count"));
            task.put("max_retry", rs.getInt("max_retry"));
            task.put("create_time", rs.getTimestamp("create_time"));
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement("UPDATE exam_async_task SET status=1,start_time=NOW() WHERE id=? AND status=0");
            pst.setLong(1, id);
            return pst.executeUpdate() > 0 ? task : null;
        } catch (Exception e) {
            System.err.println("[AsyncTaskEngine] 领取任务失败: " + e.getMessage());
            return null;
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }

    private void execute(Map<String, Object> task) throws Exception {
        String type = String.valueOf(task.get("task_type"));
        Integer examId = task.get("exam_id") == null ? null : ((Number) task.get("exam_id")).intValue();
        Integer studentId = task.get("student_id") == null ? null : ((Number) task.get("student_id")).intValue();
        if ("PAPER_WARMUP".equals(type) || "SCORE_SYNC".equals(type)) {
            if (examId != null) warmupExam(examId);
        } else if ("ELIGIBILITY_BUILD".equals(type)) {
            if (examId != null) buildEligibility(examId);
        } else if ("GRADE_NOTIFY".equals(type)) {
            // 考后异步通知/成绩同步：写入审计留痕，避免主交卷事务被外部通知拖慢
            if (examId != null && studentId != null) {
                AdmissionService.audit(examId, studentId, "GRADE_NOTIFY", "SERVER", 0, "LOG",
                        null, null, "异步判分完成通知与成绩同步：任务 " + task.get("id"));
            }
        } else if ("ARCHIVE".equals(type)) {
            if (examId != null) ArchiveService.archiveExam(examId);
        }
    }

    /** 试卷与考生资格预热：开考前将热点数据载入缓存 */
    public void warmupExam(int examId) {
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT id,paper_id,stagger_seconds,site_id FROM exam WHERE id=?");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            if (!rs.next()) return;
            int paperId = rs.getInt("paper_id");
            int stagger = rs.getInt("stagger_seconds");
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement("SELECT COUNT(*) FROM paper_question WHERE paper_id=?");
            pst.setInt(1, paperId);
            rs = pst.executeQuery();
            int qCount = rs.next() ? rs.getInt(1) : 0;
            ExamCache.getInstance().put("exam:meta:" + examId,
                    new LinkedHashMap<String, Object>() {{
                        put("paperId", paperId); put("staggerSeconds", stagger); put("questionCount", qCount);
                    }}, 600_000L);
            pst = conn.prepareStatement("SELECT COUNT(*) FROM exam_candidate WHERE exam_id=?");
            pst.setInt(1, examId);
            rs = pst.executeQuery();
            int cCount = rs.next() ? rs.getInt(1) : 0;
            ExamCache.getInstance().put("exam:candidates:" + examId, cCount, 600_000L);
            ExamCache.getInstance().markWarmup();
        } catch (Exception e) {
            throw new RuntimeException("预热考试 " + examId + " 失败: " + e.getMessage());
        } finally {
            DBUtil.close(conn, pst, rs);
        }
    }

    /** 为考试批量生成考生资格与错峰批次 */
    public void buildEligibility(int examId) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT COALESCE(stagger_seconds,0), site_id FROM exam WHERE id=?");
            pst.setInt(1, examId);
            ResultSet rs = pst.executeQuery();
            if (!rs.next()) return;
            int stagger = rs.getInt(1);
            Integer siteId = (Integer) rs.getObject(2);
            DBUtil.closeQuietly(rs); DBUtil.closeQuietly(pst);
            pst = conn.prepareStatement(
                    "INSERT IGNORE INTO exam_candidate(exam_id,student_id,site_id,batch_no,admit_offset_sec,eligible,verify_status,verify_method) "
                    + "SELECT ?,u.id,?,((u.id % 4)+1),((u.id % 4)*?),1,1,'AUTO_REALNAME' "
                    + "FROM user u WHERE u.role=3 AND u.status=1");
            pst.setInt(1, examId);
            pst.setObject(2, siteId);
            pst.setInt(3, stagger);
            pst.executeUpdate();
            ExamCache.getInstance().invalidate("exam:candidates:" + examId);
        } catch (Exception e) {
            throw new RuntimeException("生成考生资格失败: " + e.getMessage());
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private void finish(long id, int status, String error) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE exam_async_task SET status=?,last_error=?,finish_time=NOW() WHERE id=?");
            pst.setInt(1, status);
            pst.setString(2, error == null ? null : (error.length() > 400 ? error.substring(0, 400) : error));
            pst.setLong(3, id);
            pst.executeUpdate();
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    private void resetForRetry(long id, int retry, String error) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "UPDATE exam_async_task SET status=0,retry_count=?,last_error=? WHERE id=?");
            pst.setInt(1, retry);
            pst.setString(2, error == null ? null : (error.length() > 400 ? error.substring(0, 400) : error));
            pst.setLong(3, id);
            pst.executeUpdate();
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public boolean retryTask(long id) {
        Connection conn = null;
        PreparedStatement pst = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("UPDATE exam_async_task SET status=0,retry_count=0 WHERE id=? AND status=3");
            pst.setLong(1, id);
            return pst.executeUpdate() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            DBUtil.close(conn, pst, null);
        }
    }

    public Map<String, Object> stats() {
        Map<String, Object> m = new LinkedHashMap<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement("SELECT status,COUNT(*) c FROM exam_async_task GROUP BY status");
            rs = pst.executeQuery();
            int pending = 0, running = 0, done = 0, failed = 0;
            while (rs.next()) {
                switch (rs.getInt(1)) {
                    case 0: pending = rs.getInt(2); break;
                    case 1: running = rs.getInt(2); break;
                    case 2: done = rs.getInt(2); break;
                    case 3: failed = rs.getInt(2); break;
                    default: break;
                }
            }
            m.put("pending", pending);
            m.put("running", running);
            m.put("done", done);
            m.put("failed", failed);
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        m.put("processed", processed.get());
        m.put("retryExhausted", failed.get());
        m.put("avgQueueWaitMs", processed.get() == 0 ? 0
                : Math.round(totalWaitMs.get() * 1.0 / Math.max(1, processed.get())));
        m.put("workerAlive", worker != null && worker.isAlive());
        return m;
    }

    public static List<Map<String, Object>> recentTasks(int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        Connection conn = null;
        PreparedStatement pst = null;
        ResultSet rs = null;
        try {
            conn = DBUtil.getConn();
            pst = conn.prepareStatement(
                    "SELECT id,task_type,exam_id,student_id,status,retry_count,last_error,create_time,finish_time "
                    + "FROM exam_async_task ORDER BY id DESC LIMIT ?");
            pst.setInt(1, limit);
            rs = pst.executeQuery();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getLong("id"));
                m.put("taskType", rs.getString("task_type"));
                m.put("examId", rs.getObject("exam_id"));
                m.put("studentId", rs.getObject("student_id"));
                m.put("status", rs.getInt("status"));
                m.put("retryCount", rs.getInt("retry_count"));
                m.put("error", rs.getString("last_error"));
                m.put("createTime", rs.getTimestamp("create_time"));
                m.put("finishTime", rs.getTimestamp("finish_time"));
                list.add(m);
            }
        } catch (Exception ignored) {
        } finally {
            DBUtil.close(conn, pst, rs);
        }
        return list;
    }
}
