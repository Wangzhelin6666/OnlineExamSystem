package com.exam.servlet;

import com.exam.dao.ScoreDao;
import com.exam.entity.User;
import com.exam.util.DBUtil;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.regex.Pattern;

/** 鉴权读取监考抓拍图片：管理员/本场考试教师/考生本人可见，防路径穿越与越权访问 */
@WebServlet("/api/common/captureImage")
public class CaptureImageServlet extends BaseServlet {
    private static final Pattern SAFE_PATH = Pattern.compile(
            "^uploads/captures/e\\d+/s\\d+/\\d{8}/[A-Za-z0-9_.-]+\\.jpg$");
    private final ScoreDao scoreDao = new ScoreDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        User user = currentUser(req);
        if (user == null) { fail(resp, "未登录", 401); return; }
        int id = intParam(req, "id", 0);
        if (id <= 0) { fail(resp, "缺少抓拍编号", 400); return; }
        int examId = 0, studentId = 0;
        String rel = null;
        try (Connection conn = DBUtil.getConn();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT exam_id,student_id,image_path FROM exam_monitor_capture WHERE id=?")) {
            ps.setInt(1, id);
            ResultSet rs = ps.executeQuery();
            if (!rs.next()) { fail(resp, "抓拍记录不存在", 404); return; }
            examId = rs.getInt("exam_id");
            studentId = rs.getInt("student_id");
            rel = rs.getString("image_path");
        } catch (Exception e) {
            fail(resp, "读取抓拍记录失败", 500); return;
        }
        int role = user.getRole() == null ? 0 : user.getRole();
        if (role == 3) {
            if (studentId != user.getId()) { fail(resp, "无权查看他人抓拍画面", 403); return; }
        } else if (role == 2) {
            if (!scoreDao.isExamOwnedByTeacher(examId, user.getId())) {
                fail(resp, "无权查看该考试抓拍画面", 403); return;
            }
        } else if (role != 1) {
            fail(resp, "无权访问", 403); return;
        }
        if (rel == null || !SAFE_PATH.matcher(rel).matches()) {
            fail(resp, "抓拍文件路径非法", 400); return;
        }
        File file = new File(req.getServletContext().getRealPath("/") + rel.replace('/', File.separatorChar));
        if (!file.exists() || !file.isFile()) { fail(resp, "抓拍图片已归档或不存在", 404); return; }
        resp.setContentType("image/jpeg");
        resp.setHeader("Cache-Control", "no-store, private");
        resp.setContentLengthLong(file.length());
        Files.copy(file.toPath(), resp.getOutputStream());
    }
}
