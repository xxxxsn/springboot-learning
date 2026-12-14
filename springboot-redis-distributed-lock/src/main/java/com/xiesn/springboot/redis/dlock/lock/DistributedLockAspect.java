package com.xiesn.springboot.redis.dlock.lock;

import com.xiesn.springboot.common.exception.BusinessException;
import com.xiesn.springboot.redis.dlock.annotation.DistributedLock;
import com.xiesn.springboot.redis.dlock.error.LockErrorCode;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

/**
 * 在方法前后加锁和释放。释放放在 finally 里，业务异常也要还锁。
 * <p>finally 里如果再抛出释放失败，会盖住原来的业务异常，调用方就看不到真正的失败原因。
 * 释放失败只记错误日志，剩下的交给租约过期。</p>
 */
@Aspect
@Component
public class DistributedLockAspect {

    private static final Logger log = LoggerFactory.getLogger(DistributedLockAspect.class);

    private final RedisLockClient lockClient;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNames = new DefaultParameterNameDiscoverer();

    /**
     * @param lockClient 锁客户端
     */
    public DistributedLockAspect(RedisLockClient lockClient) {
        this.lockClient = lockClient;
    }

    /**
     * 解析 SpEL，拿到锁再执行方法。超时抛 9601，不进入业务。
     *
     * @param joinPoint 方法调用
     * @param lock      注解
     * @return 业务返回值
     * @throws Throwable 业务方法自己的异常
     */
    @Around("@annotation(lock)")
    public Object around(ProceedingJoinPoint joinPoint, DistributedLock lock) throws Throwable {
        String key = evaluateKey(joinPoint, lock.key());
        String token = lockClient.tryLock(key, lock.waitMillis(), lock.leaseMillis(), lock.watchdog());
        if (token == null) {
            throw new BusinessException(LockErrorCode.TIMEOUT, "获取分布式锁超时: " + key);
        }
        try {
            return joinPoint.proceed();
        } finally {
            try {
                lockClient.unlock(key);
            } catch (RuntimeException ex) {
                log.error("[dlock] 注解释放锁失败，业务异常仍会向外抛 key={}", key, ex);
            }
        }
    }

    /**
     * 用方法参数名计算 key。空 key 会让所有请求挤在同一把无名锁上，直接拒绝。
     *
     * @param joinPoint 调用
     * @param expression SpEL
     * @return 业务 key
     */
    private String evaluateKey(ProceedingJoinPoint joinPoint, String expression) {
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        StandardEvaluationContext context = new StandardEvaluationContext();
        String[] names = parameterNames.getParameterNames(method);
        Object[] args = joinPoint.getArgs();
        if (names != null) {
            for (int i = 0; i < names.length && i < args.length; i++) {
                context.setVariable(names[i], args[i]);
            }
        }
        Expression parsed;
        try {
            parsed = parser.parseExpression(expression);
        } catch (RuntimeException ex) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "锁 key 表达式无法解析: " + expression);
        }
        String key = parsed.getValue(context, String.class);
        if (key == null || key.isBlank()) {
            throw new BusinessException(LockErrorCode.BAD_REQUEST, "锁 key 解析结果为空");
        }
        return key;
    }
}
