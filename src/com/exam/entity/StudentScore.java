package com.exam.entity;

import java.math.BigDecimal;
import java.util.Date;

/** 学生考试总成绩 */
public class StudentScore {
    private Integer id;
    private Integer examId;
    private Integer studentId;
    private BigDecimal totalScore;
    private Integer submitStatus;
    private Date submitTime;
    private Date startAnswerTime;
    private Integer violationCount;
    private Integer autoSubmitted;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getExamId() { return examId; }
    public void setExamId(Integer examId) { this.examId = examId; }
    public Integer getStudentId() { return studentId; }
    public void setStudentId(Integer studentId) { this.studentId = studentId; }
    public BigDecimal getTotalScore() { return totalScore; }
    public void setTotalScore(BigDecimal totalScore) { this.totalScore = totalScore; }
    public Integer getSubmitStatus() { return submitStatus; }
    public void setSubmitStatus(Integer submitStatus) { this.submitStatus = submitStatus; }
    public Date getSubmitTime() { return submitTime; }
    public void setSubmitTime(Date submitTime) { this.submitTime = submitTime; }
    public Date getStartAnswerTime() { return startAnswerTime; }
    public void setStartAnswerTime(Date startAnswerTime) { this.startAnswerTime = startAnswerTime; }
    public Integer getViolationCount() { return violationCount; }
    public void setViolationCount(Integer violationCount) { this.violationCount = violationCount; }
    public Integer getAutoSubmitted() { return autoSubmitted; }
    public void setAutoSubmitted(Integer autoSubmitted) { this.autoSubmitted = autoSubmitted; }
}
