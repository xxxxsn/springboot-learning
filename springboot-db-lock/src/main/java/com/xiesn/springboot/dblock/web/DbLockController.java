package com.xiesn.springboot.dblock.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.dblock.domain.ConcurrentDeductReport;
import com.xiesn.springboot.dblock.domain.DeadlockReport;
import com.xiesn.springboot.dblock.domain.DeductMode;
import com.xiesn.springboot.dblock.domain.DeductOutcome;
import com.xiesn.springboot.dblock.domain.DeductResult;
import com.xiesn.springboot.dblock.domain.SkuStock;
import com.xiesn.springboot.dblock.error.DbLockErrorCode;
import com.xiesn.springboot.dblock.service.ConcurrentDeductService;
import com.xiesn.springboot.dblock.service.DeadlockDemoService;
import com.xiesn.springboot.dblock.service.OptimisticRetryService;
import com.xiesn.springboot.dblock.service.StockDeductService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存锁的 HTTP 入口。单次扣减失败时业务码非 0，同时把快照放进 data，方便对照 stock 和 version。
 * 并发和死锁接口的 code 固定为 0：它们返回的是一份观察报告，单次成败写在报告字段里。
 */
@RestController
@RequestMapping("/api/db-lock")
public class DbLockController {

    private final StockDeductService stockDeductService;
    private final OptimisticRetryService optimisticRetryService;
    private final ConcurrentDeductService concurrentDeductService;
    private final DeadlockDemoService deadlockDemoService;
    private final int port;

    /**
     * @param stockDeductService      单次扣减和查询
     * @param optimisticRetryService  乐观锁重试
     * @param concurrentDeductService 多线程对照
     * @param deadlockDemoService     交叉加锁
     * @param port                    当前端口，总览里直接给出，避免和别的模块搞混
     */
    public DbLockController(StockDeductService stockDeductService,
                            OptimisticRetryService optimisticRetryService,
                            ConcurrentDeductService concurrentDeductService,
                            DeadlockDemoService deadlockDemoService,
                            @Value("${server.port}") int port) {
        this.stockDeductService = stockDeductService;
        this.optimisticRetryService = optimisticRetryService;
        this.concurrentDeductService = concurrentDeductService;
        this.deadlockDemoService = deadlockDemoService;
        this.port = port;
    }

    /**
     * 模块总览：写法、端口、日志前缀。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("module", "springboot-db-lock");
        body.put("port", port);
        body.put("database", "H2 mem");
        body.put("modes", List.of("unsafe", "conditional", "optimistic", "optimistic-retry", "pessimistic"));
        body.put("logPrefix", "[db-lock]");
        body.put("watch", "并发看 oversold / conflictCount / maxOverlap；死锁看 leftOutcome 与 rightOutcome");
        return R.ok(body);
    }

    /**
     * 当前库存。
     *
     * @return 全部行
     */
    @GetMapping("/stocks")
    public R<List<SkuStock>> stocks() {
        return R.ok(stockDeductService.list());
    }

    /**
     * 读取一行。
     *
     * @param id 商品
     * @return 库存快照
     */
    @GetMapping("/stocks/{id}")
    public R<SkuStock> stock(@PathVariable long id) {
        return R.ok(stockDeductService.get(id));
    }

    /**
     * 把库存和版本拨回指定值。
     *
     * @param id    商品
     * @param stock 新库存
     * @return 重置后的行
     */
    @PostMapping("/stocks/{id}/reset")
    public R<SkuStock> reset(@PathVariable long id, @RequestParam(defaultValue = "10") int stock) {
        stockDeductService.reset(id, stock);
        return R.ok(stockDeductService.get(id));
    }

    /**
     * 单次扣减。
     *
     * @param id      商品
     * @param request mode 与 qty
     * @return 成功时 code=0；不足或冲突时 code 为业务码，data 仍是这次的快照
     */
    @PostMapping("/stocks/{id}/deduct")
    public R<DeductResult> deduct(@PathVariable long id, @RequestBody DeductRequest request) {
        DeductMode mode = DeductMode.parse(request.mode());
        int qty = request.qty() == null ? 1 : request.qty();
        DeductResult result = switch (mode) {
            case UNSAFE -> stockDeductService.unsafe(id, qty, null);
            case CONDITIONAL -> stockDeductService.conditional(id, qty);
            case OPTIMISTIC -> stockDeductService.optimisticOnce(id, qty, null);
            case OPTIMISTIC_RETRY -> optimisticRetryService.deduct(id, qty, 8);
            case PESSIMISTIC -> stockDeductService.pessimistic(id, qty, null);
        };
        return respond(result);
    }

    /**
     * 并发扣减。调用前会把该商品重置为 initialStock。
     *
     * @param id      商品
     * @param request 线程数、数量、模式
     * @return 汇总报告
     */
    @PostMapping("/stocks/{id}/concurrent")
    public R<ConcurrentDeductReport> concurrent(@PathVariable long id, @RequestBody ConcurrentDeductRequest request) {
        DeductMode mode = DeductMode.parse(request.mode());
        int threads = request.threads() == null ? 8 : request.threads();
        int qty = request.qty() == null ? 1 : request.qty();
        int initial = request.initialStock() == null ? 10 : request.initialStock();
        int hold = request.holdMillis() == null ? 0 : request.holdMillis();
        return R.ok(concurrentDeductService.run(id, mode, threads, qty, initial, hold));
    }

    /**
     * 触发一次两行交叉加锁。可能要几秒，接口会等到两侧都结束。
     *
     * @return 死锁报告
     */
    @PostMapping("/deadlock")
    public R<DeadlockReport> deadlock() {
        return R.ok(deadlockDemoService.demonstrate());
    }

    /**
     * 把结局映射成业务码。成功走统一的 {@link R#ok}；失败仍带上 data，否则调用方只能看到一句文案，看不到版本号。
     *
     * @param result 扣减结果
     * @return 统一响应
     */
    private static R<DeductResult> respond(DeductResult result) {
        if (result.outcome() == DeductOutcome.SUCCESS) {
            return R.ok(result);
        }
        DbLockErrorCode code = result.outcome() == DeductOutcome.CONFLICT
                ? DbLockErrorCode.CONFLICT
                : DbLockErrorCode.INSUFFICIENT;
        return new R<>(code.getCode(), result.reason(), result);
    }

    /**
     * 单次扣减请求。
     *
     * @param mode unsafe / conditional / optimistic / optimistic-retry / pessimistic
     * @param qty  扣减数量，缺省 1
     */
    public record DeductRequest(String mode, Integer qty) {
    }

    /**
     * 并发扣减请求。
     *
     * @param mode         写法
     * @param threads      线程数，缺省 8
     * @param qty          每个线程的数量，缺省 1
     * @param initialStock 开跑前重置的库存，缺省 10
     * @param holdMillis   仅悲观锁：持锁后停留的毫秒，缺省 0，最大 500
     */
    public record ConcurrentDeductRequest(String mode, Integer threads, Integer qty, Integer initialStock,
                                          Integer holdMillis) {
    }
}
