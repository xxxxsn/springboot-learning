package com.xiesn.springboot.mq.rabbitmq.advanced.model;

/**
 * 案例请求。字段都可省略。
 */
public class PublishRequest {

    private String body;
    private String bizId;
    private Long delayMs;

    /**
     * @return 正文
     */
    public String getBody() {
        return body;
    }

    /**
     * @param body 正文
     */
    public void setBody(String body) {
        this.body = body;
    }

    /**
     * @return 业务幂等键
     */
    public String getBizId() {
        return bizId;
    }

    /**
     * @param bizId 业务幂等键
     */
    public void setBizId(String bizId) {
        this.bizId = bizId;
    }

    /**
     * @return 延迟毫秒
     */
    public Long getDelayMs() {
        return delayMs;
    }

    /**
     * @param delayMs 延迟毫秒
     */
    public void setDelayMs(Long delayMs) {
        this.delayMs = delayMs;
    }
}
