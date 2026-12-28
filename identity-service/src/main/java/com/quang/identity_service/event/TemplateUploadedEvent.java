package com.quang.identity_service.event;

public record TemplateUploadedEvent (Long id,String templateFile,String s3key){
}
