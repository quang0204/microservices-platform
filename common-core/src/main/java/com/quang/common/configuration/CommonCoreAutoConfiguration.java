package com.quang.common.configuration;

import com.quang.common.aspect.PreventDuplicateAspect;
import com.quang.common.exception.GlobalExceptionHandler;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

// Tự động đăng ký GlobalExceptionHandler và PreventDuplicateAspect cho mọi microservice phụ thuộc common-core
@AutoConfiguration
@Import({GlobalExceptionHandler.class, PreventDuplicateAspect.class})
public class CommonCoreAutoConfiguration {
}
