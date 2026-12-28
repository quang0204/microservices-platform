package com.quang.business_service.document.engine;

import java.util.Map;

// Ranh giới Domain Preparation: validate nghiệp vụ chuyên sâu & điền default động trước khi Generic Resolver chạy
public interface DomainInputPreparer {

    boolean supports(String documentTypeCode);

    Map<String, Object> prepare(Map<String, Object> rawInput);
}
