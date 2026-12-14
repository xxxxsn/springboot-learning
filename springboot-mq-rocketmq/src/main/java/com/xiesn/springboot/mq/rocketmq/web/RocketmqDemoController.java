package com.xiesn.springboot.mq.rocketmq.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.rocketmq.lab.ConsumeModelLab;
import com.xiesn.springboot.mq.rocketmq.producer.RocketmqCaseService;
import com.xiesn.springboot.mq.rocketmq.support.Delivery;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * #124 的观察接口。发送接口返回 Broker 回执；消费是否发生要再查收件箱。
 */
@RestController
@RequestMapping("/api/rocketmq")
public class RocketmqDemoController {

    private final RocketmqCaseService caseService;
    private final ConsumeModelLab consumeModelLab;

    public RocketmqDemoController(RocketmqCaseService caseService, ConsumeModelLab consumeModelLab) {
        this.caseService = caseService;
        this.consumeModelLab = consumeModelLab;
    }

    /**
     * 案例清单和边界。不连接发送路径以外的逻辑，但消费者启动仍依赖 NameServer。
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        return R.ok(caseService.overview());
    }

    /** 同步普通消息。 */
    @PostMapping("/send/sync")
    public R<Map<String, Object>> sync(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendSync(token));
    }

    /** 异步发送，接口会等到发送回调，不等消费。 */
    @PostMapping("/send/async")
    public R<Map<String, Object>> async(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendAsync(token));
    }

    /** 单向发送，没有 SendResult。 */
    @PostMapping("/send/oneway")
    public R<Map<String, Object>> oneWay(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendOneWay(token));
    }

    /** Tag 过滤：PAID、CANCEL、OTHER。 */
    @PostMapping("/send/tag")
    public R<Map<String, Object>> tag(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendTags(token));
    }

    /** SQL92：amount=180 和 amount=50。 */
    @PostMapping("/send/sql92")
    public R<Map<String, Object>> sql(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendSql(token));
    }

    /** 同一 hashKey 的顺序消费和并发消费对照。 */
    @PostMapping("/send/order")
    public R<Map<String, Object>> order(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendOrderProbe(token));
    }

    /** 延迟级别 1，默认约 1 秒。 */
    @PostMapping("/send/delay-level")
    public R<Map<String, Object>> delayLevel(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendDelayLevel(token));
    }

    /** RocketMQ 5 任意延迟 2 秒。 */
    @PostMapping("/send/delay-seconds")
    public R<Map<String, Object>> delaySeconds(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendDelaySeconds(token));
    }

    /** 批量三条。 */
    @PostMapping("/send/batch")
    public R<Map<String, Object>> batch(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendBatch(token));
    }

    /**
     * 广播和集群对照。内部会等待订阅和投递，接口可能要十几秒。
     */
    @PostMapping("/send/broadcast-vs-cluster")
    public R<Map<String, Object>> broadcast(@RequestParam(required = false) String token) throws Exception {
        return R.ok(consumeModelLab.compare(token));
    }

    /** 请求-响应。reply 是消费者返回值。 */
    @PostMapping("/send/rpc")
    public R<Map<String, Object>> rpc(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendRpc(token));
    }

    /**
     * 事务消息。decision=COMMIT、ROLLBACK 或 UNKNOWN。
     */
    @PostMapping("/send/transaction")
    public R<Map<String, Object>> transaction(@RequestParam(required = false) String token,
                                              @RequestParam String decision) {
        return R.ok(caseService.sendTransaction(token, decision));
    }

    /**
     * 收件箱。caseId 例如 sync、tag-paid、sql-high、orderly、delay-level。
     */
    @GetMapping("/inbox")
    public R<List<Delivery>> inbox(@RequestParam String caseId,
                                   @RequestParam(required = false) String token) {
        return R.ok(caseService.inbox(caseId, token));
    }
}
