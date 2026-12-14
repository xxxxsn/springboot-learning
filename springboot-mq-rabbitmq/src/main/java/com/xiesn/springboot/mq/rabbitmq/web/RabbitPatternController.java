package com.xiesn.springboot.mq.rabbitmq.web;

import com.xiesn.springboot.common.result.CommonErrorCode;
import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.rabbitmq.model.CaseResult;
import com.xiesn.springboot.mq.rabbitmq.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.model.PublishRequest;
import com.xiesn.springboot.mq.rabbitmq.support.MessageLedger;
import com.xiesn.springboot.mq.rabbitmq.support.RabbitNames;
import com.xiesn.springboot.mq.rabbitmq.service.PatternPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 五种模式和四类交换机的观察接口。一次 POST 会等到消费完成（或确认没有人消费）再返回。
 */
@RestController
@RequestMapping("/api/rabbitmq")
public class RabbitPatternController {

    private static final Logger log = LoggerFactory.getLogger(RabbitPatternController.class);

    private final PatternPublisher publisher;
    private final MessageLedger ledger;
    private final AmqpAdmin amqpAdmin;

    /**
     * @param publisher 发布服务
     * @param ledger    账本
     * @param amqpAdmin 用来清空队列里残留的消息。Boot 注册的是这个接口，不是具体的 RabbitAdmin
     */
    public RabbitPatternController(PatternPublisher publisher, MessageLedger ledger, AmqpAdmin amqpAdmin) {
        this.publisher = publisher;
        this.ledger = ledger;
        this.amqpAdmin = amqpAdmin;
    }

    /**
     * 案例清单、端口和观察方式。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-rabbitmq");
        data.put("port", 8119);
        data.put("broker", "localhost:5672 guest/guest");
        data.put("patterns", List.of(
                Map.of("caseId", "simple", "exchange", "(default)", "path", "POST /api/rabbitmq/simple"),
                Map.of("caseId", "work", "exchange", "(default)", "path", "POST /api/rabbitmq/work"),
                Map.of("caseId", "fanout", "exchange", RabbitNames.FANOUT_EXCHANGE, "path", "POST /api/rabbitmq/fanout"),
                Map.of("caseId", "direct", "exchange", RabbitNames.DIRECT_EXCHANGE, "path", "POST /api/rabbitmq/direct"),
                Map.of("caseId", "topic", "exchange", RabbitNames.TOPIC_EXCHANGE, "path", "POST /api/rabbitmq/topic"),
                Map.of("caseId", "headers", "exchange", RabbitNames.HEADERS_EXCHANGE, "path", "POST /api/rabbitmq/headers")
        ));
        data.put("exchanges", List.of("default(空字符串)", "direct", "fanout", "topic", "headers"));
        data.put("observe", Map.of(
                "mode", "混合",
                "api", "POST 响应里的 matched、expectedQueues、consumed",
                "logs", "控制台搜 [rabbitmq] publish / consumed"
        ));
        data.put("next", "#120 确认、死信、延迟、幂等");
        return R.ok(data);
    }

    /**
     * 简单模式。
     *
     * @param request 可空，缺省正文为 demo
     * @return 消费结果
     */
    @PostMapping("/simple")
    public R<CaseResult> simple(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.simple(bodyOf(request)));
    }

    /**
     * 工作队列。count 限制在 1～20，costMs 限制在 0～1500。
     *
     * @param request 条数和模拟耗时
     * @return 每个消费者拿到的条数
     */
    @PostMapping("/work")
    public R<CaseResult> work(@RequestBody(required = false) PublishRequest request) {
        int count = request == null || request.getCount() == null ? 6 : request.getCount();
        int costMs = request == null || request.getCostMs() == null ? 0 : request.getCostMs();
        count = Math.min(Math.max(count, 1), 20);
        costMs = Math.min(Math.max(costMs, 0), 1500);
        return R.ok(publisher.work(bodyOf(request), count, costMs));
    }

    /**
     * 发布订阅。
     *
     * @param request 正文
     * @return 两个订阅队列的消费记录
     */
    @PostMapping("/fanout")
    public R<CaseResult> fanout(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.fanout(bodyOf(request)));
    }

    /**
     * 路由模式。routing key 必填，可以故意传一个没有绑定的值。
     *
     * @param request 含 routingKey
     * @return 命中的队列；未命中时 matched 仍为 true（预期就是空）
     */
    @PostMapping("/direct")
    public R<CaseResult> direct(@RequestBody(required = false) PublishRequest request) {
        String routingKey = request == null ? null : request.getRoutingKey();
        if (routingKey == null || routingKey.isBlank()) {
            return R.fail(CommonErrorCode.BAD_REQUEST, "routingKey 不能为空，例如 order、pay，或一个未绑定的 key");
        }
        return R.ok(publisher.direct(bodyOf(request), routingKey));
    }

    /**
     * 主题模式。routing key 必填。
     *
     * @param request 含点分 routingKey
     * @return 命中的主题队列
     */
    @PostMapping("/topic")
    public R<CaseResult> topic(@RequestBody(required = false) PublishRequest request) {
        String routingKey = request == null ? null : request.getRoutingKey();
        if (routingKey == null || routingKey.isBlank()) {
            return R.fail(CommonErrorCode.BAD_REQUEST, "routingKey 不能为空，例如 order.created 或 order.pay.success");
        }
        return R.ok(publisher.topic(bodyOf(request), routingKey));
    }

    /**
     * 头交换机。format 和 type 必填，可以传对不上的值来观察「都不进队列」。
     *
     * @param request 两个消息头
     * @return all / any 的命中结果
     */
    @PostMapping("/headers")
    public R<CaseResult> headers(@RequestBody(required = false) PublishRequest request) {
        if (request == null || request.getFormat() == null || request.getType() == null) {
            return R.fail(CommonErrorCode.BAD_REQUEST, "format 和 type 都不能缺，例如 format=pdf、type=report");
        }
        return R.ok(publisher.headers(bodyOf(request), request.getFormat(), request.getType()));
    }

    /**
     * 按批次或消息 id 回看账本。两个参数都空则返回全部。
     *
     * @param id      消息 id
     * @param batchId 批次 id
     * @return 消费记录
     */
    @GetMapping("/inbox")
    public R<List<ConsumedRecord>> inbox(@RequestParam(required = false) String id,
                                         @RequestParam(required = false) String batchId) {
        if (batchId != null && !batchId.isBlank()) {
            return R.ok(ledger.findByBatch(batchId));
        }
        if (id != null && !id.isBlank()) {
            return R.ok(ledger.findById(id));
        }
        return R.ok(ledger.all());
    }

    /**
     * 清空内存账本，不动 broker。
     *
     * @return 清空前的条数
     */
    @DeleteMapping("/inbox")
    public R<Map<String, Object>> clearInbox() {
        int size = ledger.all().size();
        ledger.clear();
        return R.ok(Map.of("cleared", size));
    }

    /**
     * 丢掉各演示队列里还没被消费的消息，并清空账本。重复点击 api.http 之前可以先调一次。
     *
     * @return 各队列是否 purge 成功
     */
    @PostMapping("/admin/purge")
    public R<Map<String, Object>> purge() {
        ledger.clear();
        Map<String, Object> purged = new LinkedHashMap<>();
        for (String queue : RabbitNames.allQueues()) {
            try {
                amqpAdmin.purgeQueue(queue, false);
                purged.put(queue, "purged");
            } catch (RuntimeException ex) {
                log.warn("[rabbitmq] purge 失败 queue={} reason={}", queue, ex.getMessage());
                purged.put(queue, ex.getMessage());
            }
        }
        return R.ok(purged);
    }

    private static String bodyOf(PublishRequest request) {
        if (request == null || request.getBody() == null || request.getBody().isBlank()) {
            return "demo";
        }
        return request.getBody();
    }
}
