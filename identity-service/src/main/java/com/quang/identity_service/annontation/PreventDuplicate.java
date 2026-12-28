package com.quang.identity_service.annontation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface PreventDuplicate {
    String prefix() default "";
    String key();
    long ttlSeconds() default 5;
    boolean includeUsername() default true;
}
