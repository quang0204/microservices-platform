package com.quang.identity_service.mapper;

import com.quang.identity_service.dto.response.TemplateResponse;
import com.quang.identity_service.entity.TemplateFile;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface TemplateFileMapper {
    TemplateResponse toResponse(TemplateFile templateFile);
}
