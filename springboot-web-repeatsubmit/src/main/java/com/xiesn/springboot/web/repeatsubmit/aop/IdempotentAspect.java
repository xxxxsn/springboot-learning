package com.xiesn.springboot.web.repeatsubmit.aop;

import com.xiesn.springboot.web.repeatsubmit.annotation.Idempotent;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitErrorCode;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitException;
import com.xiesn.springboot.web.repeatsubmit.store.IdempotentHit;
import com.xiesn.springboot.web.repeatsubmit.store.IdempotencyStore;
import com.xiesn.springboot.web.repeatsubmit.support.Operators;
import com.xiesn.springboot.web.repeatsubmit.support.RepeatHeaders;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.annotation.AnnotationUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.regex.Pattern;

/**
 * 按用户收窄幂等键，避免两个调用方撞同一个键时互相看到对方的结果。
 */
@Aspect
@Component
public class IdempotentAspect {

    private static final Logger log = LoggerFactory.getLogger(IdempotentAspect.class);
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,64}");

    private final IdempotencyStore store;

    /**
     * 注入幂等存储。
     *
     * @param store 存储
     */
    public IdempotentAspect(IdempotencyStore store) {
        this.store = store;
    }

    /**
     * 环绕带 {@link Idempotent} 的方法。注解从方法上取，避免切面参数绑定失败。
     *
     * @param joinPoint 连接点
     * @return 第一次的返回值，或本次新执行的返回值
     * @throws Throwable 业务异常、缺键或键不合法
     */
    @Around("@annotation(com.xiesn.springboot.web.repeatsubmit.annotation.Idempotent)")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        Idempotent idempotent = annotation(joinPoint);
        ServletRequestAttributes attributes = currentAttributes();
        HttpServletRequest request = attributes.getRequest();
        String rawKey = request.getHeader(RepeatHeaders.IDEMPOTENCY_KEY);
        if (rawKey == null || rawKey.isBlank()) {
            throw new RepeatSubmitException(RepeatSubmitErrorCode.MISSING_KEY, HttpStatus.BAD_REQUEST);
        }
        if (!KEY.matcher(rawKey).matches()) {
            throw new RepeatSubmitException(RepeatSubmitErrorCode.INVALID_KEY, HttpStatus.BAD_REQUEST);
        }
        String user = Operators.resolve(request);
        long ttlMs = idempotent.unit().toMillis(idempotent.ttl());
        IdempotentHit hit = store.execute(user + ':' + rawKey, ttlMs, joinPoint::proceed);
        HttpServletResponse response = attributes.getResponse();
        if (response != null) {
            response.setHeader(RepeatHeaders.REPLAYED, Boolean.toString(hit.replayed()));
        }
        if (hit.replayed()) {
            log.info("[idempotent] replay user={} key={}", user, rawKey);
        }
        return hit.value();
    }

    /**
     * 读取方法上的幂等注解。
     *
     * @param joinPoint 连接点
     * @return 注解
     */
    private static Idempotent annotation(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Idempotent idempotent = AnnotationUtils.findAnnotation(signature.getMethod(), Idempotent.class);
        if (idempotent == null) {
            throw new IllegalStateException("未找到 @Idempotent");
        }
        return idempotent;
    }

    /**
     * 取出当前请求属性。
     *
     * @return 请求属性
     */
    private static ServletRequestAttributes currentAttributes() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            throw new IllegalStateException("幂等键只能用在 Web 请求里");
        }
        return attributes;
    }
}
