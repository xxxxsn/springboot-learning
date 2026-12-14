package com.xiesn.springboot.zklock.web;

import com.xiesn.springboot.common.result.R;
import com.xiesn.springboot.zklock.model.ZkCriticalResult;
import com.xiesn.springboot.zklock.model.ZkLockCompareResult;
import com.xiesn.springboot.zklock.model.ZkLockOverview;
import com.xiesn.springboot.zklock.service.ZkLockService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * ZooKeeper 锁的观察口。业务成败看 {@code R.code}，HTTP 状态保持 200。
 */
@RestController
@RequestMapping("/api/zk-lock")
public class ZkLockController {

    private final ZkLockService zkLockService;

    /**
     * @param zkLockService 临界区与对照
     */
    public ZkLockController(ZkLockService zkLockService) {
        this.zkLockService = zkLockService;
    }

    /**
     * 连接串、端口和四种配方的差别。
     *
     * @return 总览
     */
    @GetMapping("/overview")
    public R<ZkLockOverview> overview() {
        return R.ok(zkLockService.overview());
    }

    /**
     * 进一次临界区。锁在这次请求内获取并释放，不会留给下一次 HTTP 调用。
     *
     * @param request 配方、资源、等待和是否重入
     * @return 是否拿到、是否重入
     */
    @PostMapping("/critical")
    public R<ZkCriticalResult> critical(@Valid @RequestBody CriticalRequest request) {
        return R.ok(zkLockService.critical(request.kind(), request.resource(), request.holder(),
                request.waitMs(), request.holdMs(), request.reenter()));
    }

    /**
     * 实测互斥重入、信号量不可重入、读共享、写锁降级和读锁不能升级。
     *
     * @param resource 资源名，内部会加后缀拆开各配方
     * @return 对照结果
     */
    @PostMapping("/compare")
    public R<ZkLockCompareResult> compare(@RequestParam(name = "resource", defaultValue = "order-1001") String resource) {
        return R.ok(zkLockService.compare(resource));
    }
}
