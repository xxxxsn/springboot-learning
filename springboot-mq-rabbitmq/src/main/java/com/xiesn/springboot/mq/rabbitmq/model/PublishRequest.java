package com.xiesn.springboot.mq.rabbitmq.model;

/**
 * 发布接口的请求体。字段都可以省略，缺省值在发布服务里补。
 */
public class PublishRequest {

    /** 消息正文 */
    private String body;

    /** 工作队列一次发几条，其它模式忽略 */
    private Integer count;

    /** 工作队列每条消息让消费者休眠多久，上限在服务里截断 */
    private Integer costMs;

    /** direct / topic 的 routing key */
    private String routingKey;

    /** headers 交换机的 format 头 */
    private String format;

    /** headers 交换机的 type 头 */
    private String type;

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
     * @return 条数
     */
    public Integer getCount() {
        return count;
    }

    /**
     * @param count 条数
     */
    public void setCount(Integer count) {
        this.count = count;
    }

    /**
     * @return 模拟耗时
     */
    public Integer getCostMs() {
        return costMs;
    }

    /**
     * @param costMs 模拟耗时
     */
    public void setCostMs(Integer costMs) {
        this.costMs = costMs;
    }

    /**
     * @return routing key
     */
    public String getRoutingKey() {
        return routingKey;
    }

    /**
     * @param routingKey routing key
     */
    public void setRoutingKey(String routingKey) {
        this.routingKey = routingKey;
    }

    /**
     * @return format 头
     */
    public String getFormat() {
        return format;
    }

    /**
     * @param format format 头
     */
    public void setFormat(String format) {
        this.format = format;
    }

    /**
     * @return type 头
     */
    public String getType() {
        return type;
    }

    /**
     * @param type type 头
     */
    public void setType(String type) {
        this.type = type;
    }
}
