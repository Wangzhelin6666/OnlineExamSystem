package com.exam.servlet;

import com.exam.dao.PaperDao;
import com.exam.dao.QuestionDao;
import com.exam.entity.Paper;
import com.exam.entity.PaperQuestion;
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

/** 试卷与组卷管理 */
@WebServlet("/api/teacher/papers")
public class PaperServlet extends BaseServlet {
    private final PaperDao paperDao = new PaperDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String action = param(req, "action", "list");
        User teacher = currentUser(req);
        if ("detail".equals(action)) {
            int paperId = intParam(req, "paperId", 0);
            Paper p = paperDao.findById(paperId);
            if (p == null) { fail(resp, "试卷不存在", 404); return; }
            if (!teacher.getId().equals(p.getTeacherId())) { fail(resp, "无权查看该试卷", 403); return; }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("paperName", p.getPaperName());
            m.put("totalScore", p.getTotalScore());
            m.put("timeLimit", p.getTimeLimit());
            m.put("remark", p.getRemark());
            m.put("teacherId", p.getTeacherId());
            List<Map<String, Object>> qs = new ArrayList<>();
            for (PaperQuestion pq : paperDao.findQuestionsByPaperId(paperId)) {
                Map<String, Object> qm = new LinkedHashMap<>();
                qm.put("questionId", pq.getQuestionId());
                qm.put("sort", pq.getSort());
                qm.put("score", pq.getScore());
                qm.put("title", pq.getQuestion() == null ? "" : pq.getQuestion().getTitle());
                qm.put("questionType", pq.getQuestion() == null ? 1 : pq.getQuestion().getQuestionType());
                qm.put("chapter", pq.getQuestion() == null ? "" : pq.getQuestion().getChapter());
                qs.add(qm);
            }
            m.put("questions", qs);
            ok(resp, m);
            return;
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Paper p : paperDao.findByTeacher(teacher.getId())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("paperName", p.getPaperName());
            m.put("totalScore", p.getTotalScore());
            m.put("timeLimit", p.getTimeLimit());
            m.put("remark", p.getRemark());
            m.put("teacherId", p.getTeacherId());
            m.put("questionCount", paperDao.findQuestionsByPaperId(p.getId()).size());
            m.put("createTime", p.getCreateTime());
            list.add(m);
        }
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String action = param(req, "action", "add");
        int paperId = intParam(req, "paperId", 0);
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty()
                || "list".equals(action) || "detail".equals(action)) { doGet(req, resp); return; }

        if ("addQuestion".equals(action) || "removeQuestion".equals(action)) {
            Paper own = paperDao.findById(paperId);
            if (own == null || !teacher.getId().equals(own.getTeacherId())) {
                fail(resp, "试卷不存在或不是本人创建", 403); return;
            }
        }

        if ("addQuestion".equals(action)) {
            int questionId = intParam(req, "questionId", 0);
            List<PaperQuestion> current = paperDao.findQuestionsByPaperId(paperId);
            Integer existingSort = null;
            for (PaperQuestion pq : current) {
                if (pq.getQuestionId() == questionId) { existingSort = pq.getSort(); break; }
            }
            int sort = integerParam(req, "sort") != null
                    ? integerParam(req, "sort")
                    : (existingSort != null ? existingSort : current.size() + 1);
            Question question = new QuestionDao().findById(questionId);
            BigDecimal score = decimalParam(req, "score",
                    question == null ? BigDecimal.valueOf(5) : question.getScore());
            if (paperId <= 0 || questionId <= 0) { fail(resp, "参数不完整"); return; }
            if (question == null || !teacher.getId().equals(question.getTeacherId())) {
                fail(resp, "试题不存在或不是本人创建", 403); return;
            }
            if (paperDao.addQuestion(paperId, questionId, sort, score)) {
                ok(resp, "已添加试题", null);
            } else {
                fail(resp, "添加失败");
            }
        } else if ("removeQuestion".equals(action)) {
            int questionId = intParam(req, "questionId", 0);
            if (paperDao.removeQuestion(paperId, questionId)) ok(resp, "已移除试题", null);
            else fail(resp, "移除失败");
        } else if ("delete".equals(action)) {
            if (paperDao.delete(paperId, teacher.getId())) {
                LogUtil.record(req, teacher, "删除试卷", "试卷编号：" + paperId);
                ok(resp, "删除成功", null);
            } else {
                fail(resp, "删除失败：试卷已被考试安排引用或不是本人创建");
            }
        } else if ("add".equals(action) || "update".equals(action)) {
            Paper p = new Paper();
            p.setId(paperId);
            p.setPaperName(param(req, "paperName"));
            p.setTimeLimit(intParam(req, "timeLimit", 30));
            p.setRemark(param(req, "remark"));
            p.setTeacherId(teacher.getId());
            if (p.getPaperName() == null || p.getPaperName().isEmpty()) { fail(resp, "试卷名称不能为空"); return; }
            if (p.getTimeLimit() <= 0) { fail(resp, "考试时长必须大于 0"); return; }
            boolean success = "update".equals(action) ? paperDao.update(p) : paperDao.add(p);
            if (success) {
                LogUtil.record(req, teacher, "试卷管理", action + "试卷：" + p.getPaperName());
                ok(resp, "保存成功", null);
            } else {
                fail(resp, "保存失败，请确认试卷为本人创建");
            }
        } else {
            fail(resp, "未知的操作类型：" + action + "（支持 add/addQuestion/removeQuestion/delete）");
        }
    }
}
