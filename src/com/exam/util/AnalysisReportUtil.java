package com.exam.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 生成单文件 HTML 可视化分析报告：内联 SVG 图表 + 完整数据表 + 文字诊断结论。
 * 可离线打开、直接打印为 PDF，无需任何外部样式或脚本依赖。
 */
public final class AnalysisReportUtil {

    private static final String[] COLORS = {
            "#2563eb", "#10b981", "#f59e0b", "#ef4444", "#8b5cf6", "#06b6d4", "#ec4899", "#84cc16"
    };

    private AnalysisReportUtil() {}

    @SuppressWarnings("unchecked")
    public static String render(Map<String, Object> data, Map<String, Object> narrative) {
        Map<String, Object> exam = map(data.get("exam"));
        Map<String, Object> stats = map(data.get("stats"));
        List<Map<String, Object>> dist = list(data.get("distribution"));
        List<Map<String, Object>> questions = list(data.get("questions"));
        List<Map<String, Object>> knowledge = list(data.get("knowledge"));
        List<Map<String, Object>> ranking = list(data.get("ranking"));
        String examName = str(exam.get("exam_name"));
        int submitted = num(stats.get("submitted"));
        double full = dbl(exam.get("total_score"));

        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
         .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
         .append("<title>").append(esc(examName)).append(" - 学情分析与成绩可视化报告</title>")
         .append("<style>")
         .append("*{box-sizing:border-box}body{margin:0;background:#f1f5f9;color:#1e293b;"
                 + "font:14px/1.6 -apple-system,BlinkMacSystemFont,'Segoe UI','Microsoft YaHei',sans-serif}")
         .append(".report{max-width:1080px;margin:24px auto;background:#fff;border-radius:14px;"
                 + "box-shadow:0 8px 30px rgba(15,23,42,.08);padding:34px 40px}")
         .append(".head{border-bottom:2px solid #e2e8f0;padding-bottom:20px;margin-bottom:24px;"
                 + "display:flex;justify-content:space-between;align-items:flex-end;flex-wrap:wrap;gap:12px}")
         .append(".head h1{margin:0 0 6px;font-size:24px;color:#0f172a}")
         .append(".head .sub{color:#64748b;font-size:13px}.stamp{color:#64748b;font-size:12px;text-align:right}")
         .append(".btn{background:#2563eb;color:#fff;border:0;border-radius:8px;padding:8px 16px;"
                 + "cursor:pointer;font-size:13px}.section-title{font-size:16px;font-weight:700;margin:26px 0 12px;"
                 + "padding-left:10px;border-left:4px solid #2563eb;color:#0f172a}")
         .append(".kpis{display:grid;grid-template-columns:repeat(4,1fr);gap:12px}")
         .append(".kpi{background:#f8fafc;border:1px solid #e2e8f0;border-radius:10px;padding:14px 12px;text-align:center}")
         .append(".kpi .v{font-size:22px;font-weight:700;color:#2563eb}.kpi .l{font-size:12px;color:#64748b;margin-top:2px}")
         .append(".narrative{background:#f8fafc;border:1px solid #e2e8f0;border-radius:10px;padding:16px 20px}")
         .append(".narrative p{margin:8px 0;color:#334155}.narrative .tag{display:inline-block;background:#dbeafe;"
                 + "color:#1d4ed8;border-radius:6px;padding:1px 8px;font-weight:700;font-size:12px;margin-left:6px}")
         .append(".charts{display:grid;grid-template-columns:1fr 1fr;gap:16px}")
         .append(".chart-card{border:1px solid #e2e8f0;border-radius:10px;padding:14px 16px;background:#fff}")
         .append(".chart-card h3{margin:0 0 10px;font-size:14px;color:#334155}")
         .append(".chart-card svg{width:100%;height:auto;display:block}")
         .append("table{width:100%;border-collapse:collapse;font-size:13px;margin-top:8px}")
         .append("th,td{border:1px solid #e2e8f0;padding:8px 10px;text-align:left}")
         .append("th{background:#eff6ff;color:#1e40af;font-weight:600;white-space:nowrap}")
         .append("tr:nth-child(even) td{background:#fafcff}.num{text-align:right;font-variant-numeric:tabular-nums}")
         .append(".bar-tag{display:inline-block;padding:1px 7px;border-radius:5px;font-weight:600;font-size:12px}")
         .append(".foot{margin-top:30px;padding-top:14px;border-top:1px solid #e2e8f0;color:#94a3b8;font-size:12px;"
                 + "display:flex;justify-content:space-between}")
         .append("@media print{body{background:#fff}.report{box-shadow:none;margin:0;padding:10px 0;max-width:none}"
                 + ".btn{display:none}.chart-card,table{break-inside:avoid}.section-title{break-after:avoid}}")
         .append("@media(max-width:760px){.charts{grid-template-columns:1fr}.kpis{grid-template-columns:repeat(2,1fr)}.report{padding:18px}}")
         .append("</style></head><body><div class=\"report\">");

        // 报告头
        h.append("<div class=\"head\"><div><h1>").append(esc(examName)).append(" · 学情分析与成绩可视化报告</h1>")
         .append("<div class=\"sub\">满分 ").append(fmt(full)).append(" 分　|　参考 ").append(num(stats.get("attendees")))
         .append(" 人　|　已交卷 ").append(submitted).append(" 人　|　教师：")
         .append(esc(str(exam.get("teacher_name")))).append("</div></div>")
         .append("<div class=\"stamp\">").append(esc(str(narrative.get("grade"))))
         .append("<br>生成时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()))
         .append("<br><button class=\"btn\" onclick=\"window.print()\">打印 / 导出 PDF</button></div></div>");

        // KPI
        h.append("<div class=\"section-title\">核心指标</div><div class=\"kpis\">");
        Object[][] kpis = {
                {"参考人数", num(stats.get("attendees"))}, {"已交卷", submitted},
                {"平均分", fmt(dbl(stats.get("avg_score")))}, {"最高分", fmt(dbl(stats.get("max_score")))},
                {"最低分", fmt(dbl(stats.get("min_score")))}, {"及格率", fmt(dbl(stats.get("passRate"))) + "%"},
                {"得分率", fmt(dbl(narrative.get("scoreRate"))) + "%"}, {"违规记录", num(stats.get("violations"))}
        };
        for (Object[] k : kpis) {
            h.append("<div class=\"kpi\"><div class=\"v\">").append(esc(String.valueOf(k[1])))
             .append("</div><div class=\"l\">").append(k[0]).append("</div></div>");
        }
        h.append("</div>");

        // 文字诊断结论
        h.append("<div class=\"section-title\">文字诊断结论<span class=\"tag\">数据自动解读</span></div><div class=\"narrative\">");
        List<String> paragraphs = listStr(narrative.get("paragraphs"));
        for (int i = 0; i < paragraphs.size(); i++) {
            String p = paragraphs.get(i);
            if (i == 5) {
                h.append("<p><b>").append(esc(heading(p))).append("</b></p><ol style=\"margin:4px 0 8px;padding-left:22px\">");
                for (String s : listStr(narrative.get("suggestions"))) {
                    h.append("<li>").append(esc(s)).append("</li>");
                }
                h.append("</ol>");
            } else {
                h.append("<p><b>").append(esc(heading(p))).append("</b>").append(esc(body(p))).append("</p>");
            }
        }
        h.append("</div>");

        // 图表区
        h.append("<div class=\"section-title\">可视化图表</div><div class=\"charts\">");
        String[] distLabels = new String[dist.size()];
        double[] distVals = new double[dist.size()];
        for (int i = 0; i < dist.size(); i++) {
            distLabels[i] = str(dist.get(i).get("range"));
            distVals[i] = num(dist.get(i).get("count"));
        }
        h.append("<div class=\"chart-card\"><h3>成绩分布（人数 / 占比）</h3>")
         .append(vbar(distLabels, distVals, "#2563eb", submitted)).append("</div>");

        String[] kLabels = new String[knowledge.size()];
        double[] kVals = new double[knowledge.size()];
        for (int i = 0; i < knowledge.size(); i++) {
            kLabels[i] = str(knowledge.get(i).get("name"));
            int ans = num(knowledge.get(i).get("answered"));
            kVals[i] = ans > 0 ? round1(num(knowledge.get(i).get("correct")) * 100.0 / ans) : 0;
        }
        h.append("<div class=\"chart-card\"><h3>知识点掌握度（正确率 %）</h3>")
         .append(hbar(kLabels, kVals, "#10b981", "%")).append("</div>");

        String[] qLabels = new String[questions.size()];
        double[] qVals = new double[questions.size()];
        for (int i = 0; i < questions.size(); i++) {
            qLabels[i] = "第" + num(questions.get(i).get("sort")) + "题";
            qVals[i] = dbl(questions.get(i).get("accuracy"));
        }
        h.append("<div class=\"chart-card\"><h3>各题正确率（%）</h3>")
         .append(hbar(qLabels, qVals, "#f59e0b", "%")).append("</div>");

        int top = Math.min(10, ranking.size());
        String[] rLabels = new String[top];
        double[] rVals = new double[top];
        for (int i = 0; i < top; i++) {
            rLabels[i] = str(ranking.get(i).get("real_name")) + " " + str(ranking.get(i).get("username"));
            rVals[i] = dbl(ranking.get(i).get("total_score"));
        }
        h.append("<div class=\"chart-card\"><h3>成绩排名 TOP ").append(top).append("（分）</h3>")
         .append(hbar(rLabels, rVals, "#8b5cf6", "")).append("</div>");
        h.append("</div>");

        // 数据表 1：成绩明细
        h.append("<div class=\"section-title\">成绩明细与排名</div><table><thead><tr>"
                + "<th>排名</th><th>学号</th><th>姓名</th><th>班级</th><th class=\"num\">总分</th>"
                + "<th>交卷时间</th><th class=\"num\">违规次数</th><th>自动交卷</th></tr></thead><tbody>");
        if (ranking.isEmpty()) {
            h.append("<tr><td colspan=\"8\" style=\"text-align:center;color:#94a3b8\">暂无已交卷成绩</td></tr>");
        }
        for (Map<String, Object> r : ranking) {
            h.append("<tr><td>").append(num(r.get("rank_no")))
             .append("</td><td>").append(esc(str(r.get("username"))))
             .append("</td><td>").append(esc(str(r.get("real_name"))))
             .append("</td><td>").append(esc(str(r.get("class_name"))))
             .append("</td><td class=\"num\"><b>").append(fmt(dbl(r.get("total_score")))).append("</b>")
             .append("</td><td>").append(esc(cut(str(r.get("submit_time")), 19)))
             .append("</td><td class=\"num\">").append(num(r.get("violation_count")))
             .append("</td><td>").append(num(r.get("auto_submitted")) == 1 ? "是" : "否").append("</td></tr>");
        }
        h.append("</tbody></table>");

        // 数据表 2：分数段 + 知识点
        h.append("<div class=\"section-title\">分数段分布</div><table><thead><tr>"
                + "<th>分数段（按满分归一化）</th><th class=\"num\">人数</th><th class=\"num\">占比</th></tr></thead><tbody>");
        for (int i = 0; i < dist.size(); i++) {
            int c = num(dist.get(i).get("count"));
            h.append("<tr><td>").append(esc(distLabels[i])).append("</td><td class=\"num\">").append(c)
             .append("</td><td class=\"num\">").append(fmt(submitted > 0 ? c * 100.0 / submitted : 0)).append("%</td></tr>");
        }
        h.append("</tbody></table>");

        h.append("<div class=\"section-title\">知识点掌握度明细</div><table><thead><tr>"
                + "<th>知识点 / 章节</th><th class=\"num\">作答次数</th><th class=\"num\">答对次数</th>"
                + "<th class=\"num\">正确率</th><th class=\"num\">平均得分</th></tr></thead><tbody>");
        if (knowledge.isEmpty()) h.append("<tr><td colspan=\"5\" style=\"text-align:center;color:#94a3b8\">暂无数据</td></tr>");
        for (int i = 0; i < knowledge.size(); i++) {
            Map<String, Object> k = knowledge.get(i);
            h.append("<tr><td>").append(esc(kLabels[i])).append("</td><td class=\"num\">").append(num(k.get("answered")))
             .append("</td><td class=\"num\">").append(num(k.get("correct")))
             .append("</td><td class=\"num\">").append(accTag(kVals[i])).append("</td><td class=\"num\">")
             .append(fmt(dbl(k.get("avg_score")))).append("</td></tr>");
        }
        h.append("</tbody></table>");

        // 数据表 3：逐题分析
        h.append("<div class=\"section-title\">逐题作答分析</div><table><thead><tr>"
                + "<th>题号</th><th>题型</th><th>题干</th><th>知识点</th><th class=\"num\">满分</th>"
                + "<th class=\"num\">作答</th><th class=\"num\">答对</th><th class=\"num\">正确率</th>"
                + "<th class=\"num\">平均得分</th></tr></thead><tbody>");
        if (questions.isEmpty()) h.append("<tr><td colspan=\"9\" style=\"text-align:center;color:#94a3b8\">暂无数据</td></tr>");
        for (int i = 0; i < questions.size(); i++) {
            Map<String, Object> q = questions.get(i);
            h.append("<tr><td>").append(num(q.get("sort")))
             .append("</td><td>").append(esc(SmartPaperUtil.typeName(num(q.get("question_type")))))
             .append("</td><td>").append(esc(cut(str(q.get("title")), 60)))
             .append("</td><td>").append(esc(str(q.get("knowledge"))))
             .append("</td><td class=\"num\">").append(fmt(dbl(q.get("full_score"))))
             .append("</td><td class=\"num\">").append(num(q.get("answered")))
             .append("</td><td class=\"num\">").append(num(q.get("correct")))
             .append("</td><td class=\"num\">").append(accTag(qVals[i])).append("</td><td class=\"num\">")
             .append(fmt(dbl(q.get("avg_score")))).append("</td></tr>");
        }
        h.append("</tbody></table>");

        h.append("<div class=\"foot\"><span>OnlineExamSystem · 学情分析可视化报告（图表 + 数据 + 文字结论）</span>"
                + "<span>本报告由系统自动汇总已交卷成绩生成</span></div></div></body></html>");
        return h.toString();
    }

    /** 竖向柱状图：柱顶显示数值，下方显示标签 */
    private static String vbar(String[] labels, double[] values, String color, int total) {
        int W = 460, H = 230, padL = 32, padR = 14, padT = 20, padB = 42;
        double max = 1;
        for (double v : values) max = Math.max(max, v);
        double innerW = W - padL - padR, innerH = H - padT - padB;
        double step = innerW / Math.max(1, values.length);
        double bw = Math.min(48, step * 0.58);
        StringBuilder s = new StringBuilder("<svg viewBox=\"0 0 ").append(W).append(' ').append(H).append("\">");
        for (int i = 0; i <= 4; i++) {
            double y = padT + innerH * i / 4;
            s.append("<line x1=\"").append(padL).append("\" y1=\"").append(y).append("\" x2=\"").append(W - padR)
             .append("\" y2=\"").append(y).append("\" stroke=\"#e2e8f0\"/>")
             .append("<text x=\"").append(padL - 6).append("\" y=\"").append(y + 4).append("\" text-anchor=\"end\" font-size=\"10\" fill=\"#94a3b8\">")
             .append(Math.round(max * (4 - i) / 4)).append("</text>");
        }
        for (int i = 0; i < values.length; i++) {
            double v = values[i];
            double bh = v / max * innerH;
            double x = padL + i * step + (step - bw) / 2;
            double y = padT + innerH - bh;
            s.append("<rect x=\"").append(r1(x)).append("\" y=\"").append(r1(y)).append("\" width=\"").append(r1(bw))
             .append("\" height=\"").append(r1(Math.max(1, bh))).append("\" rx=\"4\" fill=\"").append(color).append("\" opacity=\"0.88\"/>")
             .append("<text x=\"").append(r1(x + bw / 2)).append("\" y=\"").append(r1(y - 5)).append("\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"600\" fill=\"#334155\">")
             .append(fmt(v)).append(total > 0 ? " (" + fmt(v * 100 / total) + "%)" : "").append("</text>")
             .append("<text x=\"").append(r1(x + bw / 2)).append("\" y=\"").append(H - padB + 18).append("\" text-anchor=\"middle\" font-size=\"10\" fill=\"#64748b\">")
             .append(esc(labels[i])).append("</text>");
        }
        return s.append("</svg>").toString();
    }

    /** 横向条形图：适合长标签、正确率与排名 */
    private static String hbar(String[] labels, double[] values, String color, String suffix) {
        int W = 460, rowH = 26, padT = 8, padB = 8, labelW = 126, valueW = 74;
        int H = padT + padB + Math.max(1, values.length) * rowH;
        double max = 1;
        for (double v : values) max = Math.max(max, v);
        double barW = W - labelW - valueW - 16;
        StringBuilder s = new StringBuilder("<svg viewBox=\"0 0 ").append(W).append(' ').append(H).append("\">");
        for (int i = 0; i < values.length; i++) {
            double y = padT + i * rowH;
            double w = values[i] / max * barW;
            s.append("<text x=\"").append(labelW - 8).append("\" y=\"").append(y + 17).append("\" text-anchor=\"end\" font-size=\"11\" fill=\"#475569\">")
             .append(esc(cut(labels[i], 10))).append("</text>")
             .append("<rect x=\"").append(labelW).append("\" y=\"").append(y + 4).append("\" width=\"").append(r1(barW))
             .append("\" height=\"16\" rx=\"4\" fill=\"#f1f5f9\"/>")
             .append("<rect x=\"").append(labelW).append("\" y=\"").append(y + 4).append("\" width=\"").append(r1(Math.max(2, w)))
             .append("\" height=\"16\" rx=\"4\" fill=\"").append(color).append("\" opacity=\"0.88\"/>")
             .append("<text x=\"").append(labelW + barW + 8).append("\" y=\"").append(y + 17)
             .append("\" font-size=\"11\" font-weight=\"600\" fill=\"#334155\">")
             .append(fmt(values[i])).append(esc(suffix)).append("</text>");
        }
        return s.append("</svg>").toString();
    }

    private static String accTag(double acc) {
        String c = acc >= 80 ? "#10b981" : acc >= 60 ? "#f59e0b" : "#ef4444";
        return "<span class=\"bar-tag\" style=\"background:" + c + "22;color:" + c + "\">" + fmt(acc) + "%</span>";
    }

    private static String heading(String p) {
        int i = p.indexOf('：');
        return i > 0 ? p.substring(0, i + 1) : p;
    }
    private static String body(String p) {
        int i = p.indexOf('：');
        return i > 0 ? p.substring(i + 1) : "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new java.util.LinkedHashMap<>();
    }
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object o) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        if (o instanceof List) for (Object x : (List<?>) o) if (x instanceof Map) out.add((Map<String, Object>) x);
        return out;
    }
    @SuppressWarnings("unchecked")
    private static List<String> listStr(Object o) {
        List<String> out = new java.util.ArrayList<>();
        if (o instanceof List) for (Object x : (List<?>) o) out.add(str(x));
        return out;
    }
    private static int num(Object o) { return o instanceof Number ? ((Number) o).intValue() : 0; }
    private static double dbl(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : 0; }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static double round1(double v) { return Math.round(v * 10) / 10.0; }
    private static String r1(double v) { return String.valueOf(round1(v)); }
    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(round1(v));
    }
    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
