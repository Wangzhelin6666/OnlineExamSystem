package com.exam.util;

import com.exam.entity.Question;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 智能组卷引擎（约束满足 + 适应度局部搜索）：
 * 按题型配额、难度比例、知识点覆盖度与题量约束自动抽题，
 * 通过适应度函数评估并迭代替换优化，输出编排结果与组卷质量报告。
 */
public final class SmartPaperUtil {

    public static final class Result {
        public final List<Question> questions = new ArrayList<>();
        public final Map<String, Object> metrics = new LinkedHashMap<>();
    }

    private SmartPaperUtil() {}

    /**
     * @param candidates 教师题库中的候选试题
     * @param typeCounts 题型 -> 需要数量（题型：1单选 2多选 3判断 4简答 5填空 6编程）
     * @param diffRatio  难度权重：1简单,2中等,3困难 -> 目标占比（例如 0.5,0.3,0.2）
     * @param knowledgeWeight 知识点多样性权重 0~1
     */
    public static Result generate(List<Question> candidates,
                                  Map<Integer, Integer> typeCounts,
                                  Map<Integer, Double> diffRatio,
                                  double knowledgeWeight) {
        Result result = new Result();
        Random random = new Random();
        Map<Integer, List<Question>> buckets = new HashMap<>();
        for (Question q : candidates) {
            if (q.getId() == null || q.getQuestionType() == null) continue;
            buckets.computeIfAbsent(q.getQuestionType(), k -> new ArrayList<>()).add(q);
        }

        List<Question> selected = new ArrayList<>();
        Map<String, Integer> usedKnowledge = new HashMap<>();
        Map<Integer, Integer> usedDiff = new HashMap<>();

        // 1) 按题型配额与适应度贪心选择（带随机扰动避免每次完全雷同）
        for (Map.Entry<Integer, Integer> entry : typeCounts.entrySet()) {
            int type = entry.getKey();
            int need = entry.getValue();
            List<Question> pool = buckets.getOrDefault(type, new ArrayList<>());
            if (pool.size() < need) {
                throw new IllegalArgumentException("题型 " + typeName(type) + " 题库仅 " + pool.size()
                        + " 道，不足以抽取 " + need + " 道");
            }
            List<Question> remaining = new ArrayList<>(pool);
            for (int i = 0; i < need; i++) {
                Question best = null;
                double bestFit = -Double.MAX_VALUE;
                for (Question q : remaining) {
                    double fit = fitness(q, diffRatio, usedKnowledge, usedDiff, selected.size(), knowledgeWeight, random);
                    if (fit > bestFit) { bestFit = fit; best = q; }
                }
                selected.add(best);
                remaining.remove(best);
                usedDiff.merge(best.getDifficulty() == null ? 1 : best.getDifficulty(), 1, Integer::sum);
                String k = knowledgeOf(best);
                usedKnowledge.merge(k, 1, Integer::sum);
            }
        }

        // 2) 局部搜索优化：尝试用未选中题替换，提升整体适应度（模拟进化中的变异择优）
        Map<Integer, List<Question>> selectedByType = new HashMap<>();
        for (Question q : selected) selectedByType.computeIfAbsent(q.getQuestionType(), k -> new ArrayList<>()).add(q);
        for (int round = 0; round < 3; round++) {
            boolean improved = false;
            for (int i = 0; i < selected.size(); i++) {
                Question cur = selected.get(i);
                List<Question> pool = buckets.getOrDefault(cur.getQuestionType(), new ArrayList<>());
                if (pool.size() <= typeCounts.getOrDefault(cur.getQuestionType(), 0)) continue;
                // 临时移除当前题的统计
                usedDiff.merge(cur.getDifficulty() == null ? 1 : cur.getDifficulty(), -1, Integer::sum);
                usedKnowledge.merge(knowledgeOf(cur), -1, Integer::sum);
                double curFit = fitness(cur, diffRatio, usedKnowledge, usedDiff, selected.size(), knowledgeWeight, random);
                Question best = cur;
                double bestFit = curFit;
                for (Question cand : pool) {
                    if (selected.contains(cand)) continue;
                    double fit = fitness(cand, diffRatio, usedKnowledge, usedDiff, selected.size(), knowledgeWeight, random);
                    if (fit > bestFit + 0.12) { bestFit = fit; best = cand; }
                }
                selected.set(i, best);
                usedDiff.merge(best.getDifficulty() == null ? 1 : best.getDifficulty(), 1, Integer::sum);
                usedKnowledge.merge(knowledgeOf(best), 1, Integer::sum);
                if (best != cur) improved = true;
            }
            if (!improved) break;
        }
        selected.sort(Comparator.comparingInt(Question::getQuestionType).thenComparingInt(Question::getId));
        result.questions.addAll(selected);

        // 3) 组卷质量指标
        BigDecimal total = BigDecimal.ZERO;
        for (Question q : selected) {
            if (q.getScore() != null) total = total.add(q.getScore());
        }
        double diffMatch = 0;
        int n = Math.max(1, selected.size());
        Map<String, Integer> diffDist = new LinkedHashMap<>();
        for (int d = 1; d <= 3; d++) {
            int cnt = usedDiff.getOrDefault(d, 0);
            diffDist.put(diffName(d), cnt);
            double target = diffRatio.getOrDefault(d, 0.0);
            diffMatch += Math.max(0, 1 - Math.abs(cnt / (double) n - target));
        }
        result.metrics.put("questionCount", selected.size());
        result.metrics.put("totalScore", total);
        result.metrics.put("knowledgeCoverage", usedKnowledge.size());
        result.metrics.put("difficultyDistribution", diffDist);
        result.metrics.put("fitnessScore", Math.round((diffMatch / 3 * 0.5 + Math.min(1, usedKnowledge.size() / (double) n) * 0.5) * 1000) / 10.0);
        return result;
    }

    private static double fitness(Question q, Map<Integer, Double> diffRatio,
                                  Map<String, Integer> usedKnowledge, Map<Integer, Integer> usedDiff,
                                  int selectedCount, double knowledgeWeight, Random random) {
        int d = q.getDifficulty() == null ? 1 : q.getDifficulty();
        double target = diffRatio.getOrDefault(d, 0.33);
        double current = selectedCount == 0 ? target : usedDiff.getOrDefault(d, 0) / (double) selectedCount;
        double diffFit = Math.max(0, 1 - Math.abs(current - target)) * 1.2;
        String k = knowledgeOf(q);
        double novelty = usedKnowledge.getOrDefault(k, 0) == 0 ? 1.0 : 0.15;
        return diffFit + novelty * knowledgeWeight + random.nextDouble() * 0.35;
    }

    private static String knowledgeOf(Question q) {
        if (q.getKnowledge() != null && !q.getKnowledge().trim().isEmpty()) return q.getKnowledge().trim();
        if (q.getChapter() != null && !q.getChapter().trim().isEmpty()) return q.getChapter().trim();
        return "未分类";
    }

    public static String typeName(int type) {
        switch (type) {
            case 1: return "单选题";
            case 2: return "多选题";
            case 3: return "判断题";
            case 4: return "简答题";
            case 5: return "填空题";
            case 6: return "编程题";
            default: return "未知题型";
        }
    }

    private static String diffName(int d) {
        switch (d) {
            case 1: return "简单";
            case 2: return "中等";
            case 3: return "困难";
            default: return "未标注";
        }
    }
}
