package com.quang.common.aspect;

import com.quang.common.annontation.PreventDuplicate;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

@Aspect
@Component
@RequiredArgsConstructor
@Slf4j
public class PreventDuplicateAspect {
    private final StringRedisTemplate redisTemplate;
    private static final String PREFIX = "duplicate_lock:";
    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

    @Around("@annotation(preventDuplicate)")
    public Object checkDuplicate(ProceedingJoinPoint joinPoint, PreventDuplicate preventDuplicate) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        String methodName = method.getDeclaringClass().getSimpleName() + "." + method.getName();

        String resolvedKeyValue = resolveKey(preventDuplicate.key(), joinPoint, method);
        String lockName = preventDuplicate.prefix().isBlank() ? methodName : preventDuplicate.prefix();
        String lockKey = PREFIX + lockName;
        if (preventDuplicate.includeUsername()) {
            lockKey += ":" + getCurrentSubjectOrName();
        }
        lockKey += ":" + resolvedKeyValue;
        boolean acquired = Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(lockKey, "processing", preventDuplicate.ttlSeconds(), TimeUnit.SECONDS));
        if (!acquired) {
            log.warn("Duplicate request detected, lockKey={}", lockKey);
            throw new Appexception(ErrorCode.DUPLICATE_ACTION);
        }
        try {
            return joinPoint.proceed();
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    private String resolveKey(String spelExpression, ProceedingJoinPoint joinPoint, Method method) {
        Object[] args = joinPoint.getArgs();
        EvaluationContext context = new MethodBasedEvaluationContext(
                joinPoint.getTarget(), method, args, parameterNameDiscoverer);
        Expression expression = expressionParser.parseExpression(spelExpression);
        Object value = expression.getValue(context);
        return value != null ? value.toString() : "null";
    }

    private String getCurrentSubjectOrName() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken().getSubject() != null) {
            return jwtAuth.getToken().getSubject();
        }
        return authentication.getName();
    }
}
