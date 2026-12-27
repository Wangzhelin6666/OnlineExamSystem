package com.exam.entity;

import java.math.BigDecimal;
import java.util.Date;

/** 学生单题作答记录 */
public class StudentAnswer {
    private Integer id;
    private Integer examId;
    private Integer studentId;
    private Integer questionId;
    private String studentAnswer;
    private Integer isRight;
    private BigDecimal scoreGot;
    private Date submitTime;
    private Question question;
    private BigDecimal paperScore;
    private Long answerSeq;
    private String deviceId;

    public Long getAnswerSeq() { return answerSeq; }
    public void setAnswerSeq(Long answerSeq) { this.answerSeq = answerSeq; }
    public String getDeviceId() { return deviceId; }
    public void setDeviceId(String deviceId) { this.deviceId = deviceId; }

    public BigDecimal getPaperScore() { return paperScore; }
    public void setPaperScore(BigDecimal paperScore) { this.paperScore = paperScore; }

    public Question getQuestion() { return question; }
    public void setQuestion(Question question) { this.question = question; }

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getExamId() { return examId; }
    public void setExamId(Integer examId) { this.examId = examId; }
    public Integer getStudentId() { return studentId; }
    public void setStudentId(Integer studentId) { this.studentId = studentId; }
    public Integer getQuestionId() { return questionId; }
    public void setQuestionId(Integer questionId) { this.questionId = questionId; }
    public String getStudentAnswer() { return studentAnswer; }
    public void setStudentAnswer(String studentAnswer) { this.studentAnswer = studentAnswer; }
    public Integer getIsRight() { return isRight; }
    public void setIsRight(Integer isRight) { this.isRight = isRight; }
    public BigDecimal getScoreGot() { return scoreGot; }
    public void setScoreGot(BigDecimal scoreGot) { this.scoreGot = scoreGot; }
    public Date getSubmitTime() { return submitTime; }
    public void setSubmitTime(Date submitTime) { this.submitTime = submitTime; }
}
