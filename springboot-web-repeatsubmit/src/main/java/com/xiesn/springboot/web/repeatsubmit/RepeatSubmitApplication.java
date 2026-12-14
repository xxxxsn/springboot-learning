package com.xiesn.springboot.web.repeatsubmit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 防重复提交与幂等键演示启动类。
 * <p>短间隔拦截连点；同一幂等键重复调用时返回第一次的结果，而不是再执行一遍业务。</p>
 */
@SpringBootApplication
public class RepeatSubmitApplication {

    /**
     * 应用入口。
     *
     * @param args 命令行参数
     */
    public static void main(String[] args) {
        SpringApplication.run(RepeatSubmitApplication.class, args);
    }
}
