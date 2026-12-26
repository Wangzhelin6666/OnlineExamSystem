package com.exam.entity;

import java.util.Date;

/** 考试安排实体 */
public class Exam {
    private Integer id;
    private Integer paperId;
    private String examName;
    private Date startTime;
    private Date endTime;
    private Integer allowRetry;
    private Integer teacherId;
    private Integer status;
    private Date createTime;
    private Paper paper;
    private Integer subjectId;
    private Integer antiCheat;
    private Integer maxViolations;
    private Integer shuffleQuestions;
    private Integer showAnswer;
    private String examDesc;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getPaperId() { return paperId; }
    public void setPaperId(Integer paperId) { this.paperId = paperId; }
    public String getExamName() { return examName; }
    public void setExamName(String examName) { this.examName = examName; }
    public Date getStartTime() { return startTime; }
    public void setStartTime(Date startTime) { this.startTime = startTime; }
    public Date getEndTime() { return endTime; }
    public void setEndTime(Date endTime) { this.endTime = endTime; }
    public Integer getAllowRetry() { return allowRetry; }
    public void setAllowRetry(Integer allowRetry) { this.allowRetry = allowRetry; }
    public Integer getTeacherId() { return teacherId; }
    public void setTeacherId(Integer teacherId) { this.teacherId = teacherId; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Date getCreateTime() { return createTime; }
    public void setCreateTime(Date createTime) { this.createTime = createTime; }
    public Paper getPaper() { return paper; }
    public void setPaper(Paper paper) { this.paper = paper; }
    public Integer getSubjectId() { return subjectId; }
    public void setSubjectId(Integer subjectId) { this.subjectId = subjectId; }
    public Integer getAntiCheat() { return antiCheat; }
    public void setAntiCheat(Integer antiCheat) { this.antiCheat = antiCheat; }
    public Integer getMaxViolations() { return maxViolations; }
    public void setMaxViolations(Integer maxViolations) { this.maxViolations = maxViolations; }
    public Integer getShuffleQuestions() { return shuffleQuestions; }
    public void setShuffleQuestions(Integer shuffleQuestions) { this.shuffleQuestions = shuffleQuestions; }
    public Integer getShowAnswer() { return showAnswer; }
    public void setShowAnswer(Integer showAnswer) { this.showAnswer = showAnswer; }
    public String getExamDesc() { return examDesc; }
    public void setExamDesc(String examDesc) { this.examDesc = examDesc; }
}
