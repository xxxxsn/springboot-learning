package com.xiesn.springboot.mq.rocketmq.advanced.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.mq.rocketmq.advanced.service.AdvancedCaseService;
import com.xiesn.springboot.mq.rocketmq.advanced.support.Attempt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * #125 的观察接口。重试和死信的结论在尝试日志和 %DLQ% 里，不在发送回执里。
 */
@RestController
@RequestMapping("/api/rocketmq-advanced")
public class RocketmqAdvancedController {

    private final AdvancedCaseService caseService;

    public RocketmqAdvancedController(AdvancedCaseService caseService) {
        this.caseService = caseService;
    }

    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        return R.ok(caseService.overview());
    }

    /** 并发消费：失败重投，不挡住下一条。 */
    @PostMapping("/retry/concurrent")
    public R<Map<String, Object>> concurrent(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendConcurrentRetry(token));
    }

    /** 顺序消费：失败后暂停当前队列。 */
    @PostMapping("/retry/orderly")
    public R<Map<String, Object>> orderly(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendOrderlyRetry(token));
    }

    /** 一直失败，直到进死信。 */
    @PostMapping("/dlq/send")
    public R<Map<String, Object>> deadLetter(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendToDeadLetter(token));
    }

    /** 查看 %DLQ%rmq125-dlq-group。死信还没生成时列表为空。 */
    @GetMapping("/dlq")
    public R<List<Map<String, Object>>> inspect(@RequestParam(defaultValue = "8000") long waitMillis) {
        return R.ok(caseService.inspectDeadLetter(waitMillis));
    }

    /** 把匹配 token 的死信再发到重放 Topic。 */
    @PostMapping("/dlq/replay")
    public R<Map<String, Object>> replay(@RequestParam String token) {
        return R.ok(caseService.replay(token));
    }

    /** 发送一条打开了轨迹的消息。 */
    @PostMapping("/trace/send")
    public R<Map<String, Object>> trace(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendForTrace(token));
    }

    /**
     * 按 msgId 查轨迹。轨迹是异步的，接口内部最多等 10 秒。
     */
    @GetMapping("/trace")
    public R<List<Map<String, Object>>> queryTrace(@RequestParam String msgId,
                                                   @RequestParam(required = false) String offsetMsgId) {
        return R.ok(caseService.queryTrace(msgId, offsetMsgId));
    }

    /** 同一业务键发送两次。 */
    @PostMapping("/idempotent")
    public R<Map<String, Object>> idempotent(@RequestParam(required = false) String token) {
        return R.ok(caseService.sendDuplicate(token));
    }

    /** 尝试日志。caseId 如 retry-concurrent、dlq、trace、idempotent。 */
    @GetMapping("/attempts")
    public R<List<Attempt>> attempts(@RequestParam String caseId,
                                     @RequestParam(required = false) String token) {
        return R.ok(caseService.attempts(caseId, token));
    }
}
