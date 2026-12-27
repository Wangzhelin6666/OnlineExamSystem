package com.exam.servlet;

import com.exam.dao.AnalyticsDao;
import com.exam.dao.ExamDao;
import com.exam.dao.ScoreDao;
import com.exam.entity.Exam;
import com.exam.entity.User;
import com.exam.util.AnalysisNarrative;
import com.exam.util.AnalysisReportUtil;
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
        Map<String, Object> narrative = AnalysisNarrative.build(data);
        data.put("narrative", narrative);
        String action = param(req, "action");
        if ("export".equals(action)) {
            exportXlsx(resp, data, narrative);
            return;
        }
        if ("report".equals(action)) {
            exportReport(resp, data, narrative);
            return;
        }
        ok(resp, data);
    }

    /** 单文件 HTML 可视化报告：图表 + 数据 + 文字结论，可直接打开或打印为 PDF */
    private void exportReport(HttpServletResponse resp, Map<String, Object> data,
                              Map<String, Object> narrative) throws IOException {
        Map<String, Object> exam = (Map<String, Object>) data.get("exam");
        String examName = exam == null ? "考试" : String.valueOf(exam.get("exam_name"));
        String html = AnalysisReportUtil.render(data, narrative);
        resp.setContentType("text/html;charset=UTF-8");
        resp.setHeader("Content-Disposition", "inline; filename=\"exam-analysis-report.html\"; filename*=UTF-8''"
                + URLEncoder.encode(examName + "-学情可视化报告.html", "UTF-8"));
        resp.getWriter().write(html);
        resp.getWriter().flush();
    }

    @SuppressWarnings("unchecked")
    private void exportXlsx(HttpServletResponse resp, Map<String, Object> data,
                            Map<String, Object> narrative) throws IOException {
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

        // Sheet 4：文字诊断结论与教学建议（与页面/HTML 报告口径一致）
        XlsxWriter.Sheet s4 = xlsx.addSheet("分析结论");
        s4.row("综合评价", narrative.get("grade"), "平均得分率(%)", narrative.get("scoreRate"));
        s4.row("", "");
        s4.row("分析维度", "文字诊断结论");
        List<String> paragraphs = (List<String>) narrative.get("paragraphs");
        if (paragraphs != null) for (String p : paragraphs) s4.row(p);
        s4.row("", "");
        s4.row("知识点", "正确率(%)", "作答次数");
        List<Map<String, Object>> ks = (List<Map<String, Object>>) narrative.get("knowledgeRates");
        if (ks != null) for (Map<String, Object> k : ks)
            s4.row(k.get("name"), k.get("accuracy"), k.get("answered"));
        s4.row("", "");
        s4.row("薄弱题目", "知识点", "正确率(%)", "建议");
        List<Map<String, Object>> weak = (List<Map<String, Object>>) narrative.get("weakQuestions");
        if (weak != null) for (Map<String, Object> q : weak)
            s4.row("第" + q.get("sort") + "题 " + q.get("title"), q.get("knowledge"),
                    q.get("accuracy"), "重点讲评");

        resp.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        resp.setHeader("Content-Disposition", "attachment; filename=\"exam-analysis.xlsx\"; filename*=UTF-8''"
                + URLEncoder.encode(examName + "-学情分析.xlsx", "UTF-8"));
        xlsx.write(resp.getOutputStream());
        resp.getOutputStream().flush();
    }

    private int num(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    private String fmt(Object o) { return o == null ? "" : String.valueOf(o).replace('T', ' ').substring(0, Math.min(16, String.valueOf(o).length())); }
}
