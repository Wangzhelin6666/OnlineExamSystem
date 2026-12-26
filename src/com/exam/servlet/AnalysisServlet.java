package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.SmartPaperUtil;
import com.exam.util.XlsxWriter;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.List;
import java.util.Map;

/** 考试深度分析：成绩分布、逐题正确率、知识点掌握度、排名与三 Sheet Excel 导出 */
@WebServlet("/api/teacher/analysis")
public class AnalysisServlet extends BaseServlet {
    private final AnalyticsDao analyticsDao = new AnalyticsDao();
    private final ExamDao examDao = new ExamDao();
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        int examId = intParam(req, "examId", 0);
        if (examId <= 0) {
            List<Exam> exams = examDao.findByTeacher(teacher.getId());
            if (exams.isEmpty()) { fail(resp, "暂无可分析的考试", 404); return; }
            examId = exams.get(0).getId();
        }
        if (!scoreDao.isExamOwnedByTeacher(examId, teacher.getId())) {
            fail(resp, "无权分析该考试", 403); return;
        }
        Map<String, Object> data = analyticsDao.examAnalysis(examId);
        if ("export".equals(param(req, "action"))) {
            exportXlsx(resp, data);
            return;
        }
        ok(resp, data);
    }

    private void exportXlsx(HttpServletResponse resp, Map<String, Object> data) throws IOException {
        Map<String, Object> exam = (Map<String, Object>) data.get("exam");
        Map<String, Object> stats = (Map<String, Object>) data.get("stats");
        String examName = exam == null ? "考试" : String.valueOf(exam.get("exam_name"));
        XlsxWriter xlsx = new XlsxWriter();

        // Sheet 1：成绩明细与排名
        XlsxWriter.Sheet s1 = xlsx.addSheet("成绩明细");
        s1.row("考试名称", "排名", "学号", "姓名", "班级", "总分", "提交状态", "交卷时间", "违规次数", "自动交卷");
        List<Map<String, Object>> ranking = (List<Map<String, Object>>) data.get("ranking");
        if (ranking != null) {
            for (Map<String, Object> r : ranking) {
                s1.row(examName, r.get("rank_no"), r.get("username"), r.get("real_name"),
                        r.get("class_name"), r.get("total_score"), "已提交", fmt(r.get("submit_time")),
                        r.get("violation_count"), "1".equals(String.valueOf(r.get("auto_submitted"))) ? "是" : "否");
            }
        }

        // Sheet 2：统计分析
        XlsxWriter.Sheet s2 = xlsx.addSheet("统计分析");
        s2.row("指标", "数值");
        if (stats != null) {
            s2.row("参考人数", stats.get("attendees"));
            s2.row("已交卷人数", stats.get("submitted"));
            s2.row("平均分", stats.get("avg_score"));
            s2.row("最高分", stats.get("max_score"));
            s2.row("最低分", stats.get("min_score"));
            s2.row("及格率(%)", stats.get("passRate"));
            s2.row("违规记录数", stats.get("violations"));
        }
        s2.row("", "");
        s2.row("分数段", "人数");
        List<Map<String, Object>> dist = (List<Map<String, Object>>) data.get("distribution");
        if (dist != null) for (Map<String, Object> d : dist) s2.row(d.get("range"), d.get("count"));

        // Sheet 3：题目正确率
        XlsxWriter.Sheet s3 = xlsx.addSheet("题目正确率");
        s3.row("题号", "题型", "知识点", "满分", "作答人数", "答对人数", "正确率(%)", "平均分");
        List<Map<String, Object>> qs = (List<Map<String, Object>>) data.get("questions");
        if (qs != null) {
            for (Map<String, Object> q : qs) {
                s3.row(q.get("sort"), SmartPaperUtil.typeName(num(q.get("question_type"))),
                        q.get("knowledge"), q.get("full_score"), q.get("answered"),
                        q.get("correct"), q.get("accuracy"), q.get("avg_score"));
            }
        }

        resp.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        resp.setHeader("Content-Disposition", "attachment; filename=\"exam-analysis.xlsx\"; filename*=UTF-8''"
                + URLEncoder.encode(examName + "-学情分析.xlsx", "UTF-8"));
        xlsx.write(resp.getOutputStream());
        resp.getOutputStream().flush();
    }

    private int num(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    private String fmt(Object o) { return o == null ? "" : String.valueOf(o).replace('T', ' ').substring(0, Math.min(16, String.valueOf(o).length())); }
}
