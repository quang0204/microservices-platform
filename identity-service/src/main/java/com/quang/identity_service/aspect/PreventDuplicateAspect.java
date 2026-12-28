package com.quang.identity_service.aspect;

import com.quang.identity_service.annontation.PreventDuplicate;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;

@Aspect
@Component
@RequiredArgsConstructor
@Slf4j
public class PreventDuplicateAspect {
    private final RedisTemplate<String, String> redisTemplate;
    private static final String PREFIX = "duplicate_lock:";
    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();
    @Around("@annotation(preventDuplicate)")
    public Object checkDuplicate(ProceedingJoinPoint joinPoint, PreventDuplicate preventDuplicate) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        String methodName = method.getDeclaringClass().getSimpleName() + "." + method.getName();

        String resolvedKeyValue = resolvekey(preventDuplicate.key(),joinPoint,method);
        String lockName = preventDuplicate.prefix().isBlank() ? methodName : preventDuplicate.prefix();
        String lockey = PREFIX + lockName;
        if (preventDuplicate.includeUsername()) {
            lockey += ":" + getCurrentName();
        }
        lockey += ":" + resolvedKeyValue;
        // thử khoóa
        boolean acquirelock = redisTemplate.opsForValue().setIfAbsent(lockey,"processing",preventDuplicate.ttlSeconds(), TimeUnit.SECONDS);
        if(!Boolean.TRUE.equals(acquirelock)){
            log.warn("Duplicate request detected, lockKey={}", lockey);
            throw new Appexception(ErrorCode.DUPLICATE_ACTION);
        }
        try{
            return joinPoint.proceed();
        }finally {
            redisTemplate.delete(lockey);
        }
    }
    private String resolvekey(String spelExpression,ProceedingJoinPoint joinPoint,Method method) {
        Object[] args = joinPoint.getArgs();
        EvaluationContext context = new MethodBasedEvaluationContext(joinPoint.getTarget(), method, args, parameterNameDiscoverer);
        Expression expression = expressionParser.parseExpression(spelExpression);
        Object value = expression.getValue(context);
        return value != null ? value.toString() : "null";
    }
    private String getCurrentName(){
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        return authentication.getName();
    }
}
