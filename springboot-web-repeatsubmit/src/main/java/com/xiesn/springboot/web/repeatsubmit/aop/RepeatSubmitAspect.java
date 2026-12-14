package com.xiesn.springboot.web.repeatsubmit.aop;

import com.xiesn.springboot.web.repeatsubmit.annotation.RepeatSubmit;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitErrorCode;
import com.xiesn.springboot.web.repeatsubmit.error.RepeatSubmitException;
import com.xiesn.springboot.web.repeatsubmit.store.SubmissionGuard;
import com.xiesn.springboot.web.repeatsubmit.support.Operators;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.annotation.AnnotationUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 在进业务方法前占住「用户 + 方法 + 路径」。占不到就 409，方法不会执行。
 * <p>只对 Spring 代理到的调用生效，同类里自己调自己不会拦。</p>
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RepeatSubmitAspect {

    private static final Logger log = LoggerFactory.getLogger(RepeatSubmitAspect.class);

    private final SubmissionGuard guard;

    /**
     * 注入防重表。
     *
     * @param guard 防重表
     */
    public RepeatSubmitAspect(SubmissionGuard guard) {
        this.guard = guard;
    }

    /**
     * 环绕带 {@link RepeatSubmit} 的方法。注解从方法上取，避免切面参数绑定失败。
     *
     * @param joinPoint 连接点
     * @return 业务返回值
     * @throws Throwable 业务异常或重复提交
     */
    @Around("@annotation(com.xiesn.springboot.web.repeatsubmit.annotation.RepeatSubmit)")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        RepeatSubmit repeatSubmit = annotation(joinPoint);
        HttpServletRequest request = currentRequest();
        long intervalMs = repeatSubmit.unit().toMillis(repeatSubmit.interval());
        String user = Operators.resolve(request);
        String key = user + ':' + request.getMethod() + ':' + request.getRequestURI();
        if (!guard.tryAcquire(key, intervalMs)) {
            log.info("[repeat] reject user={} {} {}", user, request.getMethod(), request.getRequestURI());
            throw new RepeatSubmitException(RepeatSubmitErrorCode.DUPLICATE, HttpStatus.CONFLICT);
        }
        return joinPoint.proceed();
    }

    /**
     * 读取方法上的防重注解。
     *
     * @param joinPoint 连接点
     * @return 注解
     */
    private static RepeatSubmit annotation(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        RepeatSubmit repeatSubmit = AnnotationUtils.findAnnotation(signature.getMethod(), RepeatSubmit.class);
        if (repeatSubmit == null) {
            throw new IllegalStateException("未找到 @RepeatSubmit");
        }
        return repeatSubmit;
    }

    /**
     * 取出当前 HTTP 请求。切面只该出现在 Web 调用里。
     *
     * @return 请求
     */
    private static HttpServletRequest currentRequest() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            throw new IllegalStateException("防重复提交只能用在 Web 请求里");
        }
        return attributes.getRequest();
    }
}
