package com.exam.entity;

import java.math.BigDecimal;

/** 试卷与试题关联实体 */
public class PaperQuestion {
    private Integer id;
    private Integer paperId;
    private Integer questionId;
    private Integer sort;
    private BigDecimal score;
    private Question question;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getPaperId() { return paperId; }
    public void setPaperId(Integer paperId) { this.paperId = paperId; }
    public Integer getQuestionId() { return questionId; }
    public void setQuestionId(Integer questionId) { this.questionId = questionId; }
    public Integer getSort() { return sort; }
    public void setSort(Integer sort) { this.sort = sort; }
    public BigDecimal getScore() { return score; }
    public void setScore(BigDecimal score) { this.score = score; }
    public Question getQuestion() { return question; }
    public void setQuestion(Question question) { this.question = question; }
}
