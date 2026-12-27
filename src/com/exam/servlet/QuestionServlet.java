package com.exam.servlet;

import com.exam.dao.QuestionDao;
import com.exam.entity.Question;
import com.exam.entity.User;
import com.exam.util.LogUtil;
import com.exam.util.Trie;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 试题管理：六题型、Trie 前缀检索、按科目/难度/章节筛选、单题维护与批量导入 */
@WebServlet({"/question", "/api/teacher/questions"})
public class QuestionServlet extends BaseServlet {
    private final QuestionDao questionDao = new QuestionDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if ("/question".equals(req.getServletPath())) {
            resp.sendRedirect(req.getContextPath() + "/teacher/questionList.html");
            return;
        }
        User teacher = currentUser(req);
        List<Question> questions = questionDao.findByFilter(
                integerParam(req, "type"), integerParam(req, "difficulty"),
                param(req, "chapter"), teacher.getId(), integerParam(req, "subjectId"));

        // Trie 前缀树检索：题干与知识点前缀命中，避免全表模糊扫描
        String prefix = param(req, "prefix");
        if (prefix != null && !prefix.isEmpty()) {
            Trie trie = new Trie();
            for (Question q : questions) {
                trie.insert(q.getTitle(), q.getId());
                if (q.getKnowledge() != null) trie.insert(q.getKnowledge(), q.getId());
                if (q.getChapter() != null) trie.insert(q.getChapter(), q.getId());
            }
            List<Integer> ids = trie.prefixSearch(prefix);
            List<Question> filtered = new ArrayList<>();
            for (Question q : questions) {
                if (ids.contains(q.getId()) || q.getTitle().toLowerCase().contains(prefix.toLowerCase())) {
                    filtered.add(q);
                }
            }
            questions = filtered;
        }

        List<Map<String, Object>> list = new ArrayList<>();
        for (Question q : questions) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", q.getId());
            m.put("title", q.getTitle());
            m.put("questionType", q.getQuestionType());
            m.put("optionA", q.getOptionA());
            m.put("optionB", q.getOptionB());
            m.put("optionC", q.getOptionC());
            m.put("optionD", q.getOptionD());
            m.put("answer", q.getAnswer());
            m.put("score", q.getScore());
            m.put("difficulty", q.getDifficulty());
            m.put("chapter", q.getChapter());
            m.put("subjectId", q.getSubjectId());
            m.put("knowledge", q.getKnowledge());
            m.put("analysis", q.getAnalysis());
            m.put("teacherId", q.getTeacherId());
            m.put("createTime", q.getCreateTime());
            list.add(m);
        }
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String action = param(req, "action", "add");
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action)) { doGet(req, resp); return; }
        if ("import".equals(action)) {
            doImport(req, resp, teacher);
            return;
        }
        int id = intParam(req, "id", 0);

        if ("delete".equals(action)) {
            if (id <= 0) { fail(resp, "缺少试题编号"); return; }
            if (questionDao.delete(id, teacher.getId())) {
                LogUtil.record(req, teacher, "删除试题", "试题编号：" + id);
                ok(resp, "删除成功", null);
            } else {
                fail(resp, "删除失败：试题已被试卷引用或不是本人创建");
            }
            return;
        }

        Question q = parseQuestion(req, teacher.getId(), param(req, "title"),
                param(req, "questionType"), param(req, "answer"), null);
        q.setId(id);
        String err = validate(q);
        if (err != null) { fail(resp, err); return; }

        boolean success = "update".equals(action) ? questionDao.update(q) : questionDao.add(q);
        if (success) {
            LogUtil.record(req, teacher, "试题管理", action + "试题：" + q.getTitle());
            ok(resp, "保存成功", null);
        } else {
            fail(resp, "保存失败，请确认试题为本人创建");
        }
    }

    private void doImport(HttpServletRequest req, HttpServletResponse resp, User teacher) throws IOException {
        String content = param(req, "content");
        if (content == null || content.trim().isEmpty()) { fail(resp, "请粘贴导入内容"); return; }
        String[] lines = content.split("\\r?\\n");
        List<Question> list = new ArrayList<>();
        int lineNo = 0;
        for (String raw : lines) {
            lineNo++;
            String line = raw.trim();
            if (line.isEmpty() || lineNo == 1 && line.contains("题型")) continue;
            String[] cols = line.split("\\|", -1);
            for (int i = 0; i < cols.length; i++) cols[i] = cols[i].trim();
            if (cols.length < 7) { fail(resp, "第 " + lineNo + " 行格式错误：至少需要 7 列（题型|题干|A|B|C|D|答案）"); return; }
            Integer type = parseType(cols[0]);
            if (type == null) { fail(resp, "第 " + lineNo + " 行题型无法识别：" + cols[0]); return; }
            String score = cols.length > 7 && !cols[7].isEmpty() ? cols[7] : "5";
            String difficulty = cols.length > 8 && !cols[8].isEmpty() ? cols[8] : "1";
            String chapter = cols.length > 9 ? cols[9] : null;
            String knowledge = cols.length > 10 ? cols[10] : null;
            String analysis = cols.length > 11 ? cols[11] : null;
            Question q = parseQuestion(req, teacher.getId(), cols[1], String.valueOf(type), cols[6], score);
            int d = Integer.parseInt(difficulty);
            q.setDifficulty(d >= 1 && d <= 3 ? d : 1);
            q.setChapter(chapter);
            q.setKnowledge(knowledge);
            q.setAnalysis(analysis);
            String err = validate(q);
            if (err != null) { fail(resp, "第 " + lineNo + " 行：" + err); return; }
            list.add(q);
        }
        if (list.isEmpty()) { fail(resp, "没有可导入的题目"); return; }
        try {
            int n = questionDao.batchAdd(list);
            LogUtil.record(req, teacher, "批量导入试题", "导入 " + n + " 道题");
            ok(resp, "成功导入 " + n + " 道题", n);
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, "导入失败：" + e.getMessage(), 500);
        }
    }

    private Question parseQuestion(HttpServletRequest req, int teacherId, String title,
                                   String typeStr, String answer, String scoreOverride) {
        Integer parsed = parseType(typeStr);
        int type = parsed == null ? 1 : parsed;
        Question q = new Question();
        q.setTitle(title);
        q.setQuestionType(type);
        q.setOptionA(param(req, "optionA"));
        q.setOptionB(param(req, "optionB"));
        q.setOptionC(param(req, "optionC"));
        q.setOptionD(param(req, "optionD"));
        q.setAnswer(answer);
        q.setScore(decimalParam(req, "score", new BigDecimal(scoreOverride == null ? "5.00" : scoreOverride)));
        q.setDifficulty(intParam(req, "difficulty", 1));
        q.setChapter(param(req, "chapter"));
        q.setTeacherId(teacherId);
        q.setSubjectId(integerParam(req, "subjectId"));
        q.setKnowledge(param(req, "knowledge"));
        q.setAnalysis(param(req, "analysis"));
        return q;
    }

    private String validate(Question q) {
        if (q.getTitle() == null || q.getTitle().isEmpty()) return "题干不能为空";
        if (q.getQuestionType() < 1 || q.getQuestionType() > 6) return "题型不合法";
        if (q.getQuestionType() != 4 && q.getQuestionType() != 6
                && (q.getAnswer() == null || q.getAnswer().isEmpty())) return "客观题/填空题必须填写参考答案";
        if (!validAnswer(q.getQuestionType(), q.getAnswer())) {
            return "客观题答案格式不合法：单选填 A-D，多选填 A-D 组合（如 ACD），判断填 A 或 B";
        }
        if (q.getScore() == null || q.getScore().compareTo(BigDecimal.ZERO) <= 0) return "分值必须大于 0";
        return null;
    }

    private Integer parseType(String s) {
        if (s == null) return null;
        String t = s.trim();
        if ("单选".equals(t) || "单选题".equals(t) || "1".equals(t)) return 1;
        if ("多选".equals(t) || "多选题".equals(t) || "2".equals(t)) return 2;
        if ("判断".equals(t) || "判断题".equals(t) || "3".equals(t)) return 3;
        if ("简答".equals(t) || "简答题".equals(t) || "4".equals(t)) return 4;
        if ("填空".equals(t) || "填空题".equals(t) || "5".equals(t)) return 5;
        if ("编程".equals(t) || "编程题".equals(t) || "6".equals(t)) return 6;
        return null;
    }

    private boolean validAnswer(int questionType, String answer) {
        if (questionType == 4 || questionType == 5 || questionType == 6) return true;
        if (answer == null) return false;
        String a = answer.trim().toUpperCase().replaceAll("[\\s，,、]+", "");
        if (questionType == 1 || questionType == 3) {
            if (a.length() != 1) return false;
            return questionType == 1 ? "ABCD".contains(a) : "AB".contains(a);
        }
        if (questionType == 2) {
            if (a.length() < 2 || a.length() > 4) return false;
            for (int i = 0; i < a.length(); i++) if ("ABCD".indexOf(a.charAt(i)) < 0) return false;
            return true;
        }
        return false;
    }
}
