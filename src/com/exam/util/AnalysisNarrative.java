package com.exam.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 考试分析文字诊断引擎：把聚合指标转写为可读的中文结论与教学建议。
 * 页面、HTML 可视化报告与 Excel「分析结论」Sheet 共用同一份结论，保证口径一致。
 */
public final class AnalysisNarrative {

    private AnalysisNarrative() {}

    @SuppressWarnings("unchecked")
    public static Map<String, Object> build(Map<String, Object> data) {
        Map<String, Object> n = new LinkedHashMap<>();
        Map<String, Object> exam = getMap(data, "exam");
        Map<String, Object> stats = getMap(data, "stats");
        List<Map<String, Object>> dist = getList(data, "distribution");
        List<Map<String, Object>> questions = getList(data, "questions");
        List<Map<String, Object>> knowledge = getList(data, "knowledge");
        List<Map<String, Object>> ranking = getList(data, "ranking");

        String examName = str(exam.get("exam_name"));
        double full = dbl(exam.get("total_score"));
        int attendees = num(stats.get("attendees"));
        int submitted = num(stats.get("submitted"));
        double avg = dbl(stats.get("avg_score"));
        double max = dbl(stats.get("max_score"));
        double min = dbl(stats.get("min_score"));
        double passRate = dbl(stats.get("passRate"));
        int violations = num(stats.get("violations"));
        int autoSubmitted = 0;
        for (Map<String, Object> r : ranking) if (num(r.get("auto_submitted")) == 1) autoSubmitted++;

        String grade = submitted == 0 ? "暂无数据"
                : passRate >= 85 ? "优秀" : passRate >= 70 ? "良好" : passRate >= 60 ? "及格" : "需加强";
        n.put("grade", grade);
        n.put("scoreRate", full > 0 ? round1(avg * 100 / full) : 0.0);

        // 1. 总体概览
        String summary;
        if (submitted == 0) {
            summary = "《" + examName + "》满分 " + fmt(full) + " 分，共有 " + attendees
                    + " 名学生参与，目前尚无已交卷成绩，无法生成统计结论。请督促学生完成答题与交卷。";
        } else {
            String gap = submitted > 1 ? "，最高分与最低分相差 " + fmt(max - min) + " 分" : "";
            summary = "《" + examName + "》满分 " + fmt(full) + " 分，共 " + attendees + " 人参与、" + submitted
                    + " 人已交卷。平均分 " + fmt(avg) + " 分（得分率 " + fmt(full > 0 ? avg * 100 / full : 0)
                    + "%）" + gap + "；及格率 " + fmt(passRate) + "%，整体表现评价为「" + grade + "」。";
        }
        n.put("summary", summary);

        // 2. 成绩分布解读
        int topCount = 0, lowCount = 0, highCount = 0;
        String topRange = "-";
        for (Map<String, Object> d : dist) {
            int c = num(d.get("count"));
            String range = str(d.get("range"));
            if (c > topCount) { topCount = c; topRange = range; }
            if ("0-59".equals(range)) lowCount = c;
            if ("90-100".equals(range)) highCount = c;
        }
        String distributionText;
        if (submitted == 0) {
            distributionText = "暂无成绩分布数据。";
        } else {
            distributionText = "成绩主要集中在 " + topRange + " 分数段（" + topCount + " 人，占 "
                    + fmt(submitted > 0 ? topCount * 100.0 / submitted : 0) + "%）；"
                    + "低分段（0-59）" + lowCount + " 人（占 " + fmt(submitted > 0 ? lowCount * 100.0 / submitted : 0)
                    + "%），优秀段（90-100）" + highCount + " 人（占 "
                    + fmt(submitted > 0 ? highCount * 100.0 / submitted : 0) + "%）。";
        }
        n.put("distributionText", distributionText);
        n.put("lowCount", lowCount);
        n.put("highCount", highCount);

        // 3. 知识点掌握度
        List<Map<String, Object>> ks = new ArrayList<>();
        for (Map<String, Object> k : knowledge) {
            int answered = num(k.get("answered"));
            double acc = answered > 0 ? num(k.get("correct")) * 100.0 / answered : 0;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", str(k.get("name")));
            item.put("accuracy", round1(acc));
            item.put("answered", answered);
            ks.add(item);
        }
        ks.sort((a, b) -> Double.compare((Double) b.get("accuracy"), (Double) a.get("accuracy")));
        n.put("knowledgeRates", ks);
        String knowledgeText;
        if (ks.isEmpty()) {
            knowledgeText = "暂无知识点作答记录。";
        } else {
            Map<String, Object> best = ks.get(0), worst = ks.get(ks.size() - 1);
            knowledgeText = "共覆盖 " + ks.size() + " 个知识点：掌握最好的是「" + best.get("name")
                    + "」（正确率 " + fmt((Double) best.get("accuracy")) + "%），最薄弱的是「" + worst.get("name")
                    + "」（正确率 " + fmt((Double) worst.get("accuracy")) + "%），两者相差 "
                    + fmt((Double) best.get("accuracy") - (Double) worst.get("accuracy")) + " 个百分点。";
        }
        n.put("knowledgeText", knowledgeText);

        // 4. 薄弱题目诊断
        List<Map<String, Object>> weak = new ArrayList<>();
        for (Map<String, Object> q : questions) {
            int answered = num(q.get("answered"));
            double acc = answered > 0 ? num(q.get("correct")) * 100.0 / answered : 0;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sort", num(q.get("sort")));
            item.put("title", str(q.get("title")));
            item.put("knowledge", str(q.get("knowledge")));
            item.put("accuracy", round1(acc));
            item.put("answered", answered);
            weak.add(item);
        }
        weak.sort((a, b) -> Double.compare((Double) a.get("accuracy"), (Double) b.get("accuracy")));
        n.put("weakQuestions", weak.subList(0, Math.min(5, weak.size())));
        StringBuilder qb = new StringBuilder();
        if (weak.isEmpty()) {
            qb.append("暂无逐题作答数据。");
        } else {
            qb.append("共 ").append(questions.size()).append(" 道试题，正确率最低的 ");
            int limit = Math.min(3, weak.size());
            for (int i = 0; i < limit; i++) {
                Map<String, Object> w = weak.get(i);
                if (i > 0) qb.append("、");
                qb.append("第 ").append(w.get("sort")).append(" 题（").append(fmt((Double) w.get("accuracy")))
                  .append("% / ").append(str(w.get("knowledge"))).append("）");
            }
            qb.append(" 建议重点讲评。");
        }
        String questionText = qb.toString();
        n.put("questionText", questionText);

        // 5. 考风考纪
        String disciplineText = violations == 0
                ? "本场考试无切屏、复制等违规记录，考风考纪良好。"
                : "本场考试共记录 " + violations + " 次违规行为"
                + (autoSubmitted > 0 ? "，其中 " + autoSubmitted + " 人因达到违规阈值被自动交卷" : "")
                + "，建议复核监控明细并加强考前须知宣导。";
        n.put("disciplineText", disciplineText);

        // 6. 教学建议（数据驱动）
        List<String> suggestions = new ArrayList<>();
        if (submitted == 0) {
            suggestions.add("及时发布考试提醒，督促未交卷学生完成作答。");
        } else {
            if (passRate < 60) {
                suggestions.add("及格率低于 60%，建议围绕本次高频错题开展专题复习并安排一次补测。");
            } else if (passRate >= 85) {
                suggestions.add("整体掌握扎实，可适当增加综合应用与拔高题型提升区分度。");
            }
            if (submitted > 1 && max - min >= full * 0.4) {
                suggestions.add("学生分数极差较大（" + fmt(max - min) + " 分），建议按班级分层布置练习并关注学困生。");
            }
            if (!ks.isEmpty()) {
                Map<String, Object> worst = ks.get(ks.size() - 1);
                if ((Double) worst.get("accuracy") < 60) {
                    suggestions.add("「" + worst.get("name") + "」正确率仅 " + fmt((Double) worst.get("accuracy"))
                            + "%，建议在下节课优先回讲该知识点并补充同类练习。");
                }
            }
            if (!weak.isEmpty() && (Double) weak.get(0).get("accuracy") < 40) {
                suggestions.add("第 " + weak.get(0).get("sort") + " 题正确率不足 40%，建议核对题干歧义或参考答案并集中讲解。");
            }
            if (violations > 0) {
                suggestions.add("存在 " + violations + " 次违规记录，建议开启防作弊与题序打乱，并明确考前纪律。");
            }
            if (suggestions.isEmpty()) {
                suggestions.add("各项指标均衡，建议保持现有题库难度梯度，增加知识点覆盖面。");
            }
        }
        n.put("suggestions", suggestions);

        List<String> paragraphs = new ArrayList<>();
        paragraphs.add("一、总体概览：" + summary);
        paragraphs.add("二、成绩分布：" + distributionText);
        paragraphs.add("三、知识点掌握：" + knowledgeText);
        paragraphs.add("四、题目诊断：" + questionText);
        paragraphs.add("五、考风考纪：" + disciplineText);
        StringBuilder sb = new StringBuilder("六、教学建议：");
        for (int i = 0; i < suggestions.size(); i++) {
            sb.append("\n").append(i + 1).append(") ").append(suggestions.get(i));
        }
        paragraphs.add(sb.toString());
        n.put("paragraphs", paragraphs);
        return n;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> getMap(Map<String, Object> data, String key) {
        Object o = data == null ? null : data.get(key);
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> getList(Map<String, Object> data, String key) {
        Object o = data == null ? null : data.get(key);
        if (!(o instanceof List)) return new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : (List<?>) o) if (item instanceof Map) out.add((Map<String, Object>) item);
        return out;
    }

    private static int num(Object o) { return o instanceof Number ? ((Number) o).intValue() : 0; }
    private static double dbl(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : 0; }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
    private static double round1(double v) { return Math.round(v * 10) / 10.0; }
    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(round1(v));
    }
}
