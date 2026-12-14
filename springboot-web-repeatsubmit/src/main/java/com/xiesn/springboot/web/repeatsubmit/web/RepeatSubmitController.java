package com.xiesn.springboot.web.repeatsubmit.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.web.repeatsubmit.annotation.Idempotent;
import com.xiesn.springboot.web.repeatsubmit.annotation.RepeatSubmit;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 下单看防重，支付看幂等键。计数器只在方法真正执行时增加。
 */
@RestController
@RequestMapping("/api/repeat")
public class RepeatSubmitController {

    private final AtomicInteger orders = new AtomicInteger();
    private final AtomicInteger comments = new AtomicInteger();
    private final AtomicInteger payments = new AtomicInteger();
    private final AtomicInteger plain = new AtomicInteger();

    /**
     * 说明两条规则。
     *
     * @return 说明
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("port", 8163);
        data.put("rules", List.of(
                "防重看用户 + 方法 + 路径，不看请求体，间隔内第二次直接 409",
                "幂等键看 Idempotency-Key，重复请求返回第一次的结果",
                "幂等键按用户隔开，失败不记，过期后同一键可以再执行",
                "这是单机内存。多实例要换成 Redis"
        ));
        return R.ok(data);
    }

    /**
     * 各接口真正执行过的次数。
     *
     * @return 计数
     */
    @GetMapping("/stats")
    public R<Map<String, Integer>> stats() {
        Map<String, Integer> data = new LinkedHashMap<>();
        data.put("orders", orders.get());
        data.put("comments", comments.get());
        data.put("payments", payments.get());
        data.put("plain", plain.get());
        return R.ok(data);
    }

    /**
     * 2 秒内同一用户不能连下两单。
     *
     * @param body 可选正文，不参与防重 key
     * @return 订单号
     */
    @RepeatSubmit(interval = 2, unit = TimeUnit.SECONDS)
    @PostMapping("/orders")
    public R<Map<String, Object>> order(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", "O-" + orders.incrementAndGet());
        data.put("sku", body == null ? "" : String.valueOf(body.getOrDefault("sku", "")));
        return R.ok(data);
    }

    /**
     * 和订单不是同一条路径，订单被拦住时评论仍可提交。
     *
     * @return 评论号
     */
    @RepeatSubmit(interval = 2, unit = TimeUnit.SECONDS)
    @PostMapping("/comments")
    public R<Map<String, Object>> comment() {
        return R.ok(Map.of("commentNo", "C-" + comments.incrementAndGet()));
    }

    /**
     * 同一用户的同一幂等键在 60 秒内只扣一次。
     *
     * @param body 金额。重放时不会改用后来的金额
     * @return 支付号
     */
    @Idempotent(ttl = 60, unit = TimeUnit.SECONDS)
    @PostMapping("/payments")
    public R<Map<String, Object>> pay(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", "P-" + payments.incrementAndGet());
        data.put("amount", body == null ? 0 : body.getOrDefault("amount", 0));
        return R.ok(data);
    }

    /**
     * 没有注解，连点每次都会加计数。用来对照。
     *
     * @return 次数
     */
    @PostMapping("/plain")
    public R<Map<String, Object>> plain() {
        return R.ok(Map.of("n", plain.incrementAndGet()));
    }
}
