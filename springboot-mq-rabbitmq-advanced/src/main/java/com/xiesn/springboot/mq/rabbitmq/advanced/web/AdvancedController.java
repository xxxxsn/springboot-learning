package com.xiesn.springboot.mq.rabbitmq.advanced.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.CaseResult;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.ConsumedRecord;
import com.xiesn.springboot.mq.rabbitmq.advanced.model.PublishRequest;
import com.xiesn.springboot.mq.rabbitmq.advanced.service.ReliabilityPublisher;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.DelayPluginStatus;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.DemoCleaner;
import com.xiesn.springboot.mq.rabbitmq.advanced.support.MessageLedger;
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
 * 确认、死信、延迟、幂等的观察接口。一次 POST 会等到案例终态（或超时）再返回。
 */
@RestController
@RequestMapping("/api/rabbitmq-advanced")
public class AdvancedController {

    private final ReliabilityPublisher publisher;
    private final MessageLedger ledger;
    private final DemoCleaner cleaner;
    private final DelayPluginStatus delayPluginStatus;

    /**
     * @param publisher         案例发布
     * @param ledger            账本查询
     * @param cleaner           清空队列和内存
     * @param delayPluginStatus 插件探测结果
     */
    public AdvancedController(ReliabilityPublisher publisher,
                              MessageLedger ledger,
                              DemoCleaner cleaner,
                              DelayPluginStatus delayPluginStatus) {
        this.publisher = publisher;
        this.ledger = ledger;
        this.cleaner = cleaner;
        this.delayPluginStatus = delayPluginStatus;
    }

    /**
     * 案例清单和插件状态。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("module", "springboot-mq-rabbitmq-advanced");
        data.put("port", 8120);
        data.put("broker", "localhost:5672 guest/guest");
        data.put("pluginEnabled", delayPluginStatus.enabled());
        data.put("pluginReason", delayPluginStatus.reason());
        data.put("cases", List.of(
                "POST /confirm/ack",
                "POST /confirm/unroutable",
                "POST /confirm/missing-exchange",
                "POST /ack",
                "POST /nack-requeue",
                "POST /reject",
                "POST /dlq/ttl",
                "POST /dlq/maxlen",
                "POST /delay/ttl",
                "POST /delay/ttl-head",
                "POST /delay/plugin",
                "POST /delay/plugin-contrast",
                "POST /idempotent",
                "POST /idempotent/crash",
                "POST /retry",
                "POST /retry/drop"
        ));
        data.put("observe", Map.of(
                "mode", "混合",
                "api", "响应里的 confirm、deathReason、elapsedMs、sideEffect、matched",
                "logs", "控制台搜 [rabbitmq-advanced]"
        ));
        data.put("previous", "#119 五种模式与交换机");
        return R.ok(data);
    }

    /**
     * @param request 正文
     * @return 路由成功的 confirm
     */
    @PostMapping("/confirm/ack")
    public R<CaseResult> confirmAck(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.confirmAck(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 无法路由时的 return。confirm 仍可能是 ack
     */
    @PostMapping("/confirm/unroutable")
    public R<CaseResult> confirmUnroutable(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.confirmUnroutable(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 交换机不存在时的 nack 或 channel 错误
     */
    @PostMapping("/confirm/missing-exchange")
    public R<CaseResult> confirmMissingExchange(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.confirmMissingExchange(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 消费者 basicAck
     */
    @PostMapping("/ack")
    public R<CaseResult> ack(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.manualAck(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 先 nack 重新入队，再 ack
     */
    @PostMapping("/nack-requeue")
    public R<CaseResult> nackRequeue(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.nackRequeue(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 拒绝后进入死信
     */
    @PostMapping("/reject")
    public R<CaseResult> reject(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.rejectToDlq(bodyOf(request)));
    }

    /**
     * @param request 可带 delayMs，默认 800，限制在 200～5000
     * @return 过期死信
     */
    @PostMapping("/dlq/ttl")
    public R<CaseResult> ttl(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.ttlExpire(bodyOf(request), delayOf(request)));
    }

    /**
     * @param request 正文
     * @return 超长后队头进入死信
     */
    @PostMapping("/dlq/maxlen")
    public R<CaseResult> maxlen(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.maxLength(bodyOf(request)));
    }

    /**
     * @param request 可带 delayMs
     * @return TTL 延迟到达业务队列
     */
    @PostMapping("/delay/ttl")
    public R<CaseResult> delayTtl(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.delayByTtl(bodyOf(request), delayOf(request)));
    }

    /**
     * 固定先 1800ms 再 300ms，用来看队头阻塞。
     *
     * @param request 正文
     * @return 两条消息的实际耗时
     */
    @PostMapping("/delay/ttl-head")
    public R<CaseResult> delayHead(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.delayHeadOfLine(bodyOf(request)));
    }

    /**
     * @param request 可带 delayMs。插件不可用时 matched=false，并给出原因
     * @return 插件延迟
     */
    @PostMapping("/delay/plugin")
    public R<CaseResult> delayPlugin(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.delayByPlugin(bodyOf(request), delayOf(request)));
    }

    /**
     * @param request 正文
     * @return 短延迟是否先到
     */
    @PostMapping("/delay/plugin-contrast")
    public R<CaseResult> delayPluginContrast(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.delayPluginContrast(bodyOf(request)));
    }

    /**
     * @param request 可带 bizId
     * @return 重复消息被跳过
     */
    @PostMapping("/idempotent")
    public R<CaseResult> idempotent(@RequestBody(required = false) PublishRequest request) {
        String bizId = request == null ? null : request.getBizId();
        return R.ok(publisher.idempotent(bodyOf(request), bizId));
    }

    /**
     * @param request 可带 bizId
     * @return 未落键就重投时副作用发生两次
     */
    @PostMapping("/idempotent/crash")
    public R<CaseResult> idempotentCrash(@RequestBody(required = false) PublishRequest request) {
        String bizId = request == null ? null : request.getBizId();
        return R.ok(publisher.idempotentCrash(bodyOf(request), bizId));
    }

    /**
     * @param request 正文
     * @return 重试 3 次后的死信
     */
    @PostMapping("/retry")
    public R<CaseResult> retry(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.retryThenDlq(bodyOf(request)));
    }

    /**
     * @param request 正文
     * @return 重试耗尽后被 ack 丢掉，队列里和死信里都没有
     */
    @PostMapping("/retry/drop")
    public R<CaseResult> retryDrop(@RequestBody(required = false) PublishRequest request) {
        return R.ok(publisher.retryThenDrop(bodyOf(request)));
    }

    /**
     * @param id    消息 id
     * @param bizId 业务键
     * @return 账本。两个参数都空则返回全部
     */
    @GetMapping("/inbox")
    public R<List<ConsumedRecord>> inbox(@RequestParam(required = false) String id,
                                         @RequestParam(required = false) String bizId) {
        if (bizId != null && !bizId.isBlank()) {
            return R.ok(ledger.findByBizId(bizId));
        }
        if (id != null && !id.isBlank()) {
            return R.ok(ledger.findById(id));
        }
        return R.ok(ledger.all());
    }

    /**
     * @return 清空前的条数。不清 broker
     */
    @DeleteMapping("/inbox")
    public R<Map<String, Object>> clearInbox() {
        int size = ledger.all().size();
        ledger.clear();
        return R.ok(Map.of("cleared", size));
    }

    /**
     * @return 各队列清理结果
     */
    @PostMapping("/admin/purge")
    public R<Map<String, Object>> purge() {
        return R.ok(cleaner.purge());
    }

    private static String bodyOf(PublishRequest request) {
        if (request == null || request.getBody() == null || request.getBody().isBlank()) {
            return "demo";
        }
        return request.getBody();
    }

    private static long delayOf(PublishRequest request) {
        long delay = request == null || request.getDelayMs() == null ? 800 : request.getDelayMs();
        return Math.min(Math.max(delay, 200), 5000);
    }
}
