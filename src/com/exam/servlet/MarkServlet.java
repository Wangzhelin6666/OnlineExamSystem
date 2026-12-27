package com.exam.servlet;

import com.exam.dao.ScoreDao;
import com.exam.entity.User;
import com.exam.util.LogUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 教师主观题阅卷：查看待批阅答卷、保存得分并自动汇总总分 */
@WebServlet("/api/teacher/mark")
public class MarkServlet extends BaseServlet {
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User teacher = currentUser(req);
        List<Map<String, Object>> list = scoreDao.findPendingSubjective(teacher.getId());
        ok(resp, list);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        User teacher = currentUser(req);
        String action = param(req, "action", "save");
        String rawAction = req.getParameter("action");
        if (rawAction == null || rawAction.trim().isEmpty() || "list".equals(action)) { doGet(req, resp); return; }
        if ("save".equals(action)) {
            int answerId = intParam(req, "answerId", 0);
            BigDecimal score = decimalParam(req, "score", null);
            BigDecimal fullScore = decimalParam(req, "fullScore", null);
            if (answerId <= 0 || score == null) { fail(resp, "参数不完整"); return; }
            if (!scoreDao.isAnswerOwnedByTeacher(answerId, teacher.getId())) {
                fail(resp, "无权批阅该答卷", 403); return;
            }
            if (score.compareTo(BigDecimal.ZERO) < 0) { fail(resp, "分数不能为负数"); return; }
            if (fullScore != null && score.compareTo(fullScore) > 0) {
                fail(resp, "分数不能超过该题满分 " + fullScore); return;
            }
            if (scoreDao.updateSubjectiveScore(answerId, score)) {
                LogUtil.record(req, teacher, "批阅主观题", "答卷 " + answerId + " 得分：" + score);
                ok(resp, "批阅成功，总分已更新", null);
            } else {
                fail(resp, "批阅失败");
            }
        } else {
            fail(resp, "未知的操作类型：" + action + "（支持 save）");
        }
    }
}
