package com.exam.servlet;

import com.exam.dao.QuestionDao;
import com.exam.entity.Question;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 试题管理：按题型/难度/章节筛选、新增、修改、删除 */
@WebServlet({"/question", "/api/teacher/questions"})
public class QuestionServlet extends BaseServlet {
    private final QuestionDao questionDao = new QuestionDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if ("/question".equals(req.getServletPath())) {
            resp.sendRedirect(req.getContextPath() + "/teacher/questionList.html");
            return;
        }
        List<Question> questions = questionDao.findByFilter(
                integerParam(req, "type"), integerParam(req, "difficulty"),
                param(req, "chapter"), currentUser(req).getId());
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

        Question q = new Question();
        q.setId(id);
        q.setTitle(param(req, "title"));
        q.setQuestionType(intParam(req, "questionType", 1));
        q.setOptionA(param(req, "optionA"));
        q.setOptionB(param(req, "optionB"));
        q.setOptionC(param(req, "optionC"));
        q.setOptionD(param(req, "optionD"));
        q.setAnswer(param(req, "answer"));
        q.setScore(decimalParam(req, "score", new BigDecimal("5.00")));
        q.setDifficulty(intParam(req, "difficulty", 1));
        q.setChapter(param(req, "chapter"));
        q.setTeacherId(teacher.getId());

        if (q.getTitle() == null || q.getTitle().isEmpty()) { fail(resp, "题干不能为空"); return; }
        if (q.getQuestionType() < 1 || q.getQuestionType() > 4) { fail(resp, "题型不合法"); return; }
        if (q.getQuestionType() != 4 && (q.getAnswer() == null || q.getAnswer().isEmpty())) {
            fail(resp, "客观题必须填写参考答案"); return;
        }
        if (!validAnswer(q.getQuestionType(), q.getAnswer())) {
            fail(resp, "客观题答案格式不合法：单选填 A-D，多选填 A-D 组合（如 ACD），判断填 A 或 B"); return;
        }
        if (q.getScore().compareTo(BigDecimal.ZERO) <= 0) { fail(resp, "分值必须大于 0"); return; }

        boolean success = "update".equals(action) ? questionDao.update(q) : questionDao.add(q);
        if (success) {
            LogUtil.record(req, teacher, "试题管理", action + "试题：" + q.getTitle());
            ok(resp, "保存成功", null);
        } else {
            fail(resp, "保存失败，请确认试题为本人创建");
        }
    }

    /** 校验客观题参考答案格式，避免录入永远无法判分的答案 */
    private boolean validAnswer(int questionType, String answer) {
        if (questionType == 4) return true;
        if (answer == null) return false;
        String a = answer.trim().toUpperCase().replaceAll("[\\s，,、]+", "");
        if (questionType == 1 || questionType == 3) {
            if (a.length() != 1) return false;
            return questionType == 1 ? "ABCD".contains(a) : "AB".contains(a);
        }
        if (questionType == 2) {
            if (a.length() < 2 || a.length() > 4) return false;
            for (int i = 0; i < a.length(); i++) {
                if ("ABCD".indexOf(a.charAt(i)) < 0) return false;
            }
            return true;
        }
        return false;
    }
}
